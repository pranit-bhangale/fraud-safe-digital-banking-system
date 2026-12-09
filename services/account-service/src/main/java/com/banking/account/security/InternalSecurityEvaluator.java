package com.banking.account.security;

import com.banking.security.helper.SecurityContext;
import com.banking.security.service.ServiceTokenConstants;
import com.banking.security.service.ServiceTokenVerifier;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Evaluates internal service trust using {@code ROLE_INTERNAL_SERVICE},
 * verified {@code X-Internal-Secret}, or signed {@code X-Service-Token}.
 */
@Component("internalSecurityEvaluator")
@RequiredArgsConstructor
public class InternalSecurityEvaluator {

    private final HttpServletRequest request;
    private final ServiceTokenVerifier serviceTokenVerifier;

    @Value("${banking.security.internal-secret:${INTERNAL_SERVICE_SECRET:}}")
    private String internalSecret = "";

    public boolean isInternalRequest() {
        return SecurityContext.hasRole(ServiceTokenConstants.INTERNAL_SERVICE_ROLE)
                || ServiceTokenVerifier.isValidInternalSecret(
                        request.getHeader(ServiceTokenConstants.INTERNAL_SECRET_HEADER), internalSecret)
                || serviceTokenVerifier.isValidServiceHeader(
                        request.getHeader(ServiceTokenConstants.SERVICE_TOKEN_HEADER));
    }

    public boolean isInternalReadAllowed() {
        // When an end-user customer JWT is present (e.g. forwarded through bank-mcp),
        // do not bypass customer ownership / IDOR validation.
        if (SecurityContext.getUserIdFromSecurityContext() != null) {
            return false;
        }
        return isInternalRequest();
    }
}
