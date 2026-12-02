package com.cityevents.config;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AuthProperties.class)
public class JwtConfig {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    public SecretKey jwtSigningKey(AuthProperties properties) {
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(properties.jwtSecretBase64());
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("app.auth.jwt-secret-base64 must contain a valid Base64 key");
        }
        if (bytes.length < 32) {
            throw new IllegalArgumentException("app.auth.jwt-secret-base64 must decode to at least 32 bytes");
        }
        return new SecretKeySpec(bytes, "HmacSHA256");
    }

    @Bean
    public JwtEncoder jwtEncoder(SecretKey jwtSigningKey) {
        return new NimbusJwtEncoder(new ImmutableSecret<>(jwtSigningKey));
    }

    @Bean
    public JwtDecoder jwtDecoder(SecretKey jwtSigningKey, AuthProperties properties, Clock clock) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(jwtSigningKey).macAlgorithm(MacAlgorithm.HS256).build();
        JwtTimestampValidator timestamps = new JwtTimestampValidator(Duration.ZERO);
        timestamps.setClock(clock);
        OAuth2TokenValidator<Jwt> accessClaims = jwt -> validAccessClaims(jwt, properties, clock)
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "Invalid access token.", null));
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                timestamps, new JwtIssuerValidator(properties.issuer()), accessClaims));
        return decoder;
    }

    private boolean validAccessClaims(Jwt jwt, AuthProperties properties, Clock clock) {
        if (!"access".equals(jwt.getClaims().get("token_use"))
                || !(jwt.getClaims().get("role") instanceof String role)
                || !(role.equals("USER") || role.equals("ADMIN"))
                || jwt.getAudience() == null || !jwt.getAudience().contains(properties.audience())
                || jwt.getExpiresAt() == null || jwt.getIssuedAt() == null
                || !jwt.getExpiresAt().isAfter(clock.instant())
                || jwt.getIssuedAt().isAfter(clock.instant())
                || !jwt.getExpiresAt().isAfter(jwt.getIssuedAt())) {
            return false;
        }
        try {
            return Long.parseLong(jwt.getSubject()) > 0;
        } catch (NumberFormatException exception) {
            return false;
        }
    }
}
