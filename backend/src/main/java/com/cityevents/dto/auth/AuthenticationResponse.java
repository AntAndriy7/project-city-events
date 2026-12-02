package com.cityevents.dto.auth;

import com.cityevents.dto.user.UserResponse;
import java.time.Instant;

public record AuthenticationResponse(UserResponse user, String accessToken, String refreshToken,
                                     String tokenType, long expiresIn, Instant refreshExpiresAt) {

    @Override
    public String toString() {
        return "AuthenticationResponse[redacted]";
    }
}
