package com.cityevents.dto.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record RefreshTokenRequest(
        @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{43}", message = "Invalid refresh token format")
        String refreshToken
) {

    @Override
    public String toString() {
        return "RefreshTokenRequest[redacted]";
    }
}
