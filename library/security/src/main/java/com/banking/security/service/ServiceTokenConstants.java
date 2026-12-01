package com.banking.security.service;

/**
 * Shared constants for internal service-to-service JWT issuance, propagation, and verification.
 */
public final class ServiceTokenConstants {

    public static final String AUTHORIZATION_HEADER = "Authorization";
    public static final String SERVICE_TOKEN_HEADER = "X-Service-Token";
    public static final String API_VERSION_HEADER = "X-API-Version";
    public static final String DEFAULT_API_VERSION = "v1";
    public static final String BEARER_PREFIX = "Bearer ";

    public static final String KEY_ID = "internal-service";
    public static final String ISSUER = "internal-service";
    public static final String TOKEN_TYPE_CLAIM = "type";
    public static final String SERVICE_TOKEN_TYPE = "service";
    public static final String SERVICE_NAME_CLAIM = "service";
    public static final String ROLES_CLAIM = "roles";
    public static final String INTERNAL_SERVICE_ROLE = "ROLE_INTERNAL_SERVICE";

    private ServiceTokenConstants() {
        throw new UnsupportedOperationException("Constants class cannot be instantiated");
    }
}
