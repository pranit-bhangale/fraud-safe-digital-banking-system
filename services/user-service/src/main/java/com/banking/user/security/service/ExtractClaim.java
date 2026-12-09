package com.banking.user.security.service;

import io.jsonwebtoken.Claims;

import java.util.UUID;

public interface ExtractClaim {

    UUID getUserIdFromAccessToken(Claims claims);

    String getUsernameFromAccessToken(Claims claims);

    Claims validateAndParseToken(String token);

    boolean isAccessToken(Claims claims);
}
