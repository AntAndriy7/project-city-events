package com.cityevents;

import com.cityevents.config.AuthProperties;
import com.cityevents.config.JwtConfig;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.function.Consumer;
import java.util.List;
import java.util.stream.Stream;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtConfigTest {

    private static final Instant NOW = Instant.parse("2026-11-16T12:00:00Z");

    private final JwtConfig config = new JwtConfig();
    private final AuthProperties properties = properties(randomKey(32));
    private final JwtEncoder encoder = config.jwtEncoder(config.jwtSigningKey(properties));
    private final JwtDecoder decoder = config.jwtDecoder(config.jwtSigningKey(properties), properties,
            Clock.fixed(NOW, ZoneOffset.UTC));

    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    void acceptsTheAccessTokenOnlyBeforeItsExpirationInstant(int secondsUntilExpiry) {
        String token = signedToken(claims -> claims.expiresAt(NOW.plusSeconds(secondsUntilExpiry)));

        if (secondsUntilExpiry == 0) {
            assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
        } else {
            assertThat(decoder.decode(token).getSubject()).isEqualTo("1");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"exp", "iat", "aud", "iss"})
    void rejectsMissingRequiredClaimsAsJwtErrors(String claim) {
        String token = signedToken(claims -> claims.claims(values -> values.remove(claim)));

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidKeys")
    void rejectsInvalidSigningKeysWithoutReflectingTheirValues(String description, String suppliedKey) {
        assertThatThrownBy(() -> config.jwtSigningKey(properties(suppliedKey)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("app.auth.jwt-secret-base64")
                .hasMessageNotContaining(suppliedKey)
                .hasNoCause();
    }

    private String signedToken(Consumer<JwtClaimsSet.Builder> customizer) {
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer(properties.issuer())
                .audience(List.of(properties.audience()))
                .subject("1")
                .issuedAt(NOW.minusSeconds(30))
                .expiresAt(NOW.plusSeconds(900))
                .id(UUID.randomUUID().toString())
                .claim("role", "USER")
                .claim("token_use", "access");
        customizer.accept(claims);
        return encoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).type("JWT").build(), claims.build())).getTokenValue();
    }

    private static AuthProperties properties(String signingKey) {
        return new AuthProperties(signingKey, "city-events-platform", "city-events-mobile",
                Duration.ofMinutes(15), Duration.ofDays(30));
    }

    private static Stream<Arguments> invalidKeys() {
        return Stream.of(
                Arguments.of("invalid Base64", "invalid-base64-" + UUID.randomUUID()),
                Arguments.of("fewer than 32 decoded bytes", randomKey(16))
        );
    }

    private static String randomKey(int length) {
        byte[] bytes = new byte[length];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }
}
