package com.banking.user.controller;

import com.banking.security.service.ServiceTokenConstants;
import com.banking.user.dto.UserInformation;
import com.banking.user.model.UserDetail;
import com.banking.user.repository.UserRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;

@Slf4j
@RestController
@RequestMapping("/internal/users")
@RequiredArgsConstructor
@Tag(name = "Internal User Verification", description = "Inter-service APIs for Account and Transaction services to verify user existence and details")
public class InternalUserController {

    private final UserRepository userRepository;

    @Value("${banking.security.internal-secret:${INTERNAL_SERVICE_SECRET:}}")
    private String internalSecret;

    @GetMapping(value = "/{userId}/exists")
    @SecurityRequirements
    @Operation(summary = "Verify User Exists", description = "Checks whether a user exists by UUID for downstream account creation.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Verification result returned", content = @Content(schema = @Schema(implementation = Boolean.class)))
    })
    public ResponseEntity<Boolean> existsByUserId(
            @Parameter(description = "User unique UUID identifier", required = true)
            @PathVariable UUID userId,
            HttpServletRequest request) {
        enforceInternalAccess(userId, request);
        log.debug("[InternalUserController:Exists] userId={}", userId);
        return ResponseEntity.ok(userRepository.existsById(userId));
    }

    private void enforceInternalAccess(final UUID targetUserId, final HttpServletRequest request) {
        if (hasValidInternalSecret(request.getHeader(ServiceTokenConstants.INTERNAL_SECRET_HEADER))) {
            return;
        }
        final Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()) {
            if (authentication.getPrincipal() instanceof
                    UserDetail userDetail && targetUserId.equals(userDetail.id())) return;
            final boolean privileged = authentication.getAuthorities()
                    .stream()
                    .anyMatch(a ->
                            ServiceTokenConstants.INTERNAL_SERVICE_ROLE.equals(a.getAuthority())
                                    || "ROLE_ADMIN".equals(a.getAuthority())
                                    || "ROLE_MANAGER".equals(a.getAuthority()));
            if (privileged) return;
        }
        log.warn("[InternalUserController:Denied] path={}, principal={}",
                request.getRequestURI(), authentication != null ? authentication.getName() : "anonymous");
        throw new AccessDeniedException("Access denied: valid user JWT ownership or internal credentials required");
    }

    private boolean hasValidInternalSecret(final String providedSecret) {
        if (internalSecret == null || internalSecret.isBlank() || providedSecret == null || providedSecret.isBlank()) {
            return false;
        }
        return MessageDigest.isEqual(
                internalSecret.strip().getBytes(StandardCharsets.UTF_8),
                providedSecret.strip().getBytes(StandardCharsets.UTF_8)
        );
    }

    @GetMapping(value = "/{userId}")
    @SecurityRequirements
    @Operation(summary = "Get User Details by ID", description = "Fetches user demographic and contact information by UUID.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "User details found", content = @Content(schema = @Schema(implementation = UserInformation.class))),
            @ApiResponse(responseCode = "404", description = "User not found", content = @Content)
    })
    public ResponseEntity<UserInformation> getUserById(
            @Parameter(description = "User unique UUID identifier", required = true)
            @PathVariable UUID userId,
            HttpServletRequest request) {
        enforceInternalAccess(userId, request);
        log.debug("[InternalUserController:GetUser] userId={}", userId);
        return userRepository.findById(userId)
                .map(u -> new UserInformation(u.getId(), u.getFirstName(), u.getLastName(), u.getEmail()))
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }
}
