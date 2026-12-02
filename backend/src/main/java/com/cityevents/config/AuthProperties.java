package com.cityevents.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "app.auth")
public record AuthProperties(@NotBlank String jwtSecretBase64,
                             @NotBlank String issuer,
                             @NotBlank String audience,
                             @NotNull Duration accessTokenTtl,
                             @NotNull Duration refreshTokenTtl) {

    public AuthProperties {
        requirePositiveSeconds(accessTokenTtl, "access-token-ttl");
        requirePositiveSeconds(refreshTokenTtl, "refresh-token-ttl");
    }

    private static void requirePositiveSeconds(Duration duration, String property) {
        if (duration != null && (duration.compareTo(Duration.ofSeconds(1)) < 0 || duration.getNano() != 0)) {
            throw new IllegalArgumentException("app.auth." + property + " must be a positive whole number of seconds");
        }
    }

    @Override
    public String toString() {
        return "AuthProperties[redacted]";
    }
}
