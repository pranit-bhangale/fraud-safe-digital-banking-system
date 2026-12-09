package com.banking.gateway.filter;

import com.banking.gateway.config.GatewayPublicEndpointProvider;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TokenRevocationFilterTest {

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private FilterChain filterChain;

    private final GatewayPublicEndpointProvider publicEndpoints = new GatewayPublicEndpointProvider();
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @Test
    void rejectsRevokedTokenWith401() throws Exception {
        TokenRevocationFilter filter = new TokenRevocationFilter(redisTemplate, publicEndpoints, objectMapper);
        String token = "sample.jwt.token";
        String key = TokenRevocationFilter.REVOKED_KEY_PREFIX + TokenRevocationFilter.sha256Hex(token);
        when(redisTemplate.hasKey(key)).thenReturn(true);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/accounts/ACC-1");
        request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        assertEquals(401, response.getStatus());
        verify(filterChain, never()).doFilter(request, response);
    }

    @Test
    void failsClosedWith503WhenRedisIsUnavailable() throws Exception {
        TokenRevocationFilter filter = new TokenRevocationFilter(redisTemplate, publicEndpoints, objectMapper);
        String token = "sample.jwt.token";
        String key = TokenRevocationFilter.REVOKED_KEY_PREFIX + TokenRevocationFilter.sha256Hex(token);
        when(redisTemplate.hasKey(key)).thenThrow(new RuntimeException("Redis down"));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/accounts/ACC-1");
        request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        assertEquals(503, response.getStatus());
        verify(filterChain, never()).doFilter(request, response);
    }

    @Test
    void allowsActiveNonRevokedToken() throws Exception {
        TokenRevocationFilter filter = new TokenRevocationFilter(redisTemplate, publicEndpoints, objectMapper);
        String token = "sample.jwt.token";
        String key = TokenRevocationFilter.REVOKED_KEY_PREFIX + TokenRevocationFilter.sha256Hex(token);
        when(redisTemplate.hasKey(key)).thenReturn(false);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/accounts/ACC-1");
        request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        assertEquals(200, response.getStatus());
        verify(filterChain).doFilter(request, response);
    }
}
