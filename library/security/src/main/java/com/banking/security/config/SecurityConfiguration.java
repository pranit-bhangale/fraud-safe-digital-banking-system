package com.banking.security.config;

import com.banking.security.endpoints.PublicEndpointProvider;
import com.banking.security.filter.CorrelationIdFilter;
import com.banking.security.service.ServiceTokenConstants;
import com.banking.security.service.ServiceTokenVerifier;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Slf4j
@Configuration(proxyBeanMethods = false)
@ConditionalOnClass({SecurityFilterChain.class, JwtDecoder.class})
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfiguration {

    private static final String[] DEFAULT_PUBLIC_ENDPOINTS = {
            "/actuator/health",
            "/actuator/health/**",
            "/actuator/info",
            "/v3/api-docs/**",
            "/v3/api-docs.yaml",
            "/swagger-ui/**",
            "/swagger-ui.html",
            "/error"
    };

    /**
     * Stateless fallback UserDetailsService to prevent UserDetailsServiceAutoConfiguration
     * from auto-generating random in-memory user passwords.
     */
    @Bean
    @ConditionalOnMissingBean(UserDetailsService.class)
    public UserDetailsService userDetailsService() {
        return _ -> {
            throw new UsernameNotFoundException("Stateless OAuth2 Resource Server: User lookup not supported on client.");
        };
    }

    @Bean
    @ConditionalOnMissingBean(PublicEndpointProvider.class)
    public PublicEndpointProvider defaultPublicEndpointProvider() {
        return () -> new String[0];
    }

    /**
     * CORS configuration for browser clients.
     * Allows configurable origins, methods, headers, and credentials.
     */
    @Bean
    @ConditionalOnMissingBean(CorsConfigurationSource.class)
    public CorsConfigurationSource corsConfigurationSource(
            @Value("${banking.security.cors.allowed-origin-patterns:http://localhost:*,http://127.0.0.1:*}") final List<String> allowedOriginPatterns) {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOriginPatterns(allowedOriginPatterns);
        config.setAllowedMethods(Arrays.asList("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS", "HEAD"));
        config.setAllowedHeaders(Arrays.asList(
                "Authorization", "Content-Type", "X-Request-ID", "X-Correlation-ID",
                "X-API-Version", "Accept", "Origin", "Cache-Control", "X-Requested-With"));
        config.setExposedHeaders(Arrays.asList("X-Request-ID", "X-Correlation-ID"));
        config.setAllowCredentials(true);
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    /**
     * BearerTokenResolver that cleanly extracts bearer tokens using standard RFC 6750 resolution,
     * while safely returning null for public endpoints to skip unnecessary token validation.
     */
    @Bean
    @ConditionalOnMissingBean(BearerTokenResolver.class)
    public BearerTokenResolver bearerTokenResolver(
            final List<PublicEndpointProvider> publicEndpointProviders) {
        final DefaultBearerTokenResolver defaultResolver = new DefaultBearerTokenResolver();
        defaultResolver.setAllowFormEncodedBodyParameter(false);
        defaultResolver.setAllowUriQueryParameter(false);

        final Set<String> allEndpoints = new LinkedHashSet<>(Arrays.asList(DEFAULT_PUBLIC_ENDPOINTS));
        if (publicEndpointProviders != null) {
            for (final PublicEndpointProvider provider : publicEndpointProviders) {
                if (provider != null) {
                    final String[] endpoints = provider.publicEndpoints();
                    if (endpoints != null && endpoints.length > 0) {
                        allEndpoints.addAll(Arrays.asList(endpoints));
                    }
                }
            }
        }
        final String[] endpointsArray = allEndpoints.toArray(String[]::new);
        final RequestMatcher publicEndpointsMatcher = buildPublicEndpointsMatcher(endpointsArray);

        return request -> {
            if (publicEndpointsMatcher.matches(request)) return null;
            String token = defaultResolver.resolve(request);
            if (token != null) return token.strip();
            String authHeader = request.getHeader("Authorization");
            if (authHeader != null && authHeader.regionMatches(true, 0, "Bearer", 0, 6)) {
                String potentialToken = authHeader.substring(6).strip();
                if (!potentialToken.isBlank()) return potentialToken;
            }
            return null;
        };
    }

    /**
     * Builds a RequestMatcher that matches all public endpoint patterns.
     * Supports both exact paths and PathPattern-style patterns (/**).
     */
    private RequestMatcher buildPublicEndpointsMatcher(String[] endpoints) {
        if (endpoints == null || endpoints.length == 0) return _ -> false;
        PathPatternRequestMatcher.Builder builder = PathPatternRequestMatcher.withDefaults();
        RequestMatcher[] matchers = Arrays.stream(endpoints)
                .<RequestMatcher>map(builder::matcher)
                .toArray(RequestMatcher[]::new);
        return new OrRequestMatcher(matchers);
    }

    @Bean
    @ConditionalOnMissingBean(SecurityFilterChain.class)
    public SecurityFilterChain filterChain(
            final HttpSecurity http,
            final List<PublicEndpointProvider> publicEndpointProviders,
            final CorrelationIdFilter correlationIdFilter,
            final JwtAuthenticationConverter jwtAuthenticationConverter,
            final JwtDecoder jwtDecoder,
            final BearerTokenResolver bearerTokenResolver,
            final CorsConfigurationSource corsConfigurationSource,
            @Value("${banking.security.internal-secret:${INTERNAL_SERVICE_SECRET:}}") final String internalSecret) throws Exception {
        log.info("Security: initializing stateless JWT resource server filter chain with RBAC");
        final Set<String> allEndpoints = new LinkedHashSet<>(Arrays.asList(DEFAULT_PUBLIC_ENDPOINTS));
        if (publicEndpointProviders != null) {
            for (final PublicEndpointProvider provider : publicEndpointProviders) {
                if (provider != null) {
                    final String[] endpoints = provider.publicEndpoints();
                    if (endpoints != null && endpoints.length > 0) {
                        allEndpoints.addAll(Arrays.asList(endpoints));
                    }
                }
            }
        }
        final String[] endpointsArray = allEndpoints.toArray(String[]::new);
        http
                .csrf(AbstractHttpConfigurer::disable)
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .rememberMe(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(request -> request
                        .requestMatchers(endpointsArray).permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2
                        .bearerTokenResolver(bearerTokenResolver)
                        .jwt(jwt -> jwt
                                .decoder(jwtDecoder)
                                .jwtAuthenticationConverter(jwtAuthenticationConverter))
                        .authenticationEntryPoint((request, response, authException) -> {
                            String causeMsg = authException.getCause() != null ? authException.getCause().getMessage() : "none";
                            log.warn("Security: 401 Unauthorized for {} {} - type: {}, message: {}, cause: {}",
                                    request.getMethod(), request.getRequestURI(),
                                    authException.getClass().getSimpleName(),
                                    authException.getMessage(), causeMsg);
                            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                            response.getWriter().write("""
                                    {"status":401,"error":"Unauthorized","message":"Full authentication is required to access this banking resource"}
                                    """);
                        })
                        .accessDeniedHandler((request, response, accessDeniedException) -> {
                            log.warn("Security: 403 Forbidden for {} {} - {}",
                                    request.getMethod(), request.getRequestURI(), accessDeniedException.getMessage());
                            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                            response.getWriter().write("""
                                    {"status":403,"error":"Forbidden","message":"Access denied: Insufficient role permissions"}
                                    """);
                        }))
                .addFilterBefore(correlationIdFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(internalSecretAuthFilter(internalSecret), UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    private OncePerRequestFilter internalSecretAuthFilter(final String internalSecret) {
        return new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(
                    final HttpServletRequest request,
                    final HttpServletResponse response,
                    final FilterChain filterChain) throws ServletException, IOException {
                if (SecurityContextHolder.getContext().getAuthentication() == null) {
                    final String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
                    final boolean hasBearer = authHeader != null && authHeader.regionMatches(true, 0, "Bearer ", 0, 7)
                            && !authHeader.substring(7).isBlank();
                    final String providedSecret = request.getHeader(ServiceTokenConstants.INTERNAL_SECRET_HEADER);
                    if (!hasBearer && ServiceTokenVerifier.isValidInternalSecret(providedSecret, internalSecret)) {
                        final var auth = UsernamePasswordAuthenticationToken.authenticated(
                                "internal-service",
                                null,
                                List.of(new SimpleGrantedAuthority(ServiceTokenConstants.INTERNAL_SERVICE_ROLE))
                        );
                        SecurityContextHolder.getContext().setAuthentication(auth);
                    }
                }
                filterChain.doFilter(request, response);
            }
        };
    }
}