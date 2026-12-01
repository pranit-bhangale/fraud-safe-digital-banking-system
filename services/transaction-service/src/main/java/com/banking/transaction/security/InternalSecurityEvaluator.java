package com.banking.transaction.security;

import com.banking.security.helper.SecurityContext;
import com.banking.security.service.ServiceTokenConstants;
import com.banking.security.service.ServiceTokenVerifier;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Evaluates cryptographic internal service trust via verified {@code X-Service-Token}
 * or an authenticated {@code ROLE_INTERNAL_SERVICE} principal.
 */
@Component("internalSecurityEvaluator")
@RequiredArgsConstructor
public class InternalSecurityEvaluator {

    private final HttpServletRequest request;
    private final ServiceTokenVerifier serviceTokenVerifier;

    public boolean isInternalReadAllowed() {
        // When an end-user customer JWT is present (e.g. forwarded through bank-mcp),
        // enforce customer ownership checks on transaction queries.
        if (SecurityContext.getUserIdFromSecurityContext() != null) {
            return false;
        }
        return SecurityContext.hasRole(ServiceTokenConstants.INTERNAL_SERVICE_ROLE)
                || serviceTokenVerifier.isValidServiceHeader(
                        request.getHeader(ServiceTokenConstants.SERVICE_TOKEN_HEADER));
    }
}
