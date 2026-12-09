package com.banking.security.service;

import lombok.experimental.UtilityClass;

/**
 * Shared constants for internal service-to-service JWT issuance, propagation, and verification.
 */
@UtilityClass
public class ServiceTokenConstants {

    public static final String AUTHORIZATION_HEADER = "Authorization";
    public static final String SERVICE_TOKEN_HEADER = "X-Service-Token";
    public static final String INTERNAL_SECRET_HEADER = "X-Internal-Secret";
    public static final String SERVICE_SECRET_HEADER = INTERNAL_SECRET_HEADER;
    public static final String API_VERSION_HEADER = "X-API-Version";
    public static final String DEFAULT_API_VERSION = "v1";
    public static final String BEARER_PREFIX = "Bearer ";

    public static final String TOKEN_TYPE_CLAIM = "type";
    public static final String ACCESS_TOKEN_TYPE = "access";
    public static final String SERVICE_TOKEN_TYPE = "service";
    public static final String SERVICE_NAME_CLAIM = "service";
    public static final String ROLES_CLAIM = "roles";
    public static final String INTERNAL_SERVICE_ROLE = "ROLE_INTERNAL_SERVICE";
}
