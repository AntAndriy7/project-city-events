package com.cityevents.service;

import com.cityevents.config.AuthProperties;
import com.cityevents.entity.RefreshSession;
import com.cityevents.entity.RefreshToken;
import com.cityevents.entity.User;
import com.cityevents.repository.RefreshSessionRepository;
import com.cityevents.repository.RefreshTokenRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.hibernate.Hibernate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
@RequiredArgsConstructor
public class RefreshTokenService {

    private static final Pattern TOKEN_FORMAT = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final RefreshSessionRepository sessionRepository;
    private final RefreshTokenRepository tokenRepository;
    private final AuthProperties properties;
    private final Clock clock;

    public RefreshGrant issue(User user) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        RefreshSession session = sessionRepository.save(new RefreshSession(user, now, now.plus(properties.refreshTokenTtl())));
        return createToken(session, now);
    }

    public Optional<RefreshGrant> rotate(String rawToken) {
        if (!hasValidFormat(rawToken)) {
            return Optional.empty();
        }
        String tokenHash = hash(rawToken);
        Optional<RefreshSession> session = lockSession(tokenHash);
        if (session.isEmpty() || session.get().getRevokedAt() != null) {
            return Optional.empty();
        }

        Instant now = clock.instant();
        RefreshSession currentSession = session.get();
        if (!currentSession.getExpiresAt().isAfter(now)) {
            currentSession.revoke(now);
            return Optional.empty();
        }

        // Read token state only after acquiring the session lock.
        Optional<RefreshToken> token = tokenRepository.findByTokenHash(tokenHash);
        if (token.isEmpty()) {
            return Optional.empty();
        }
        if (token.get().getConsumedAt() != null) {
            currentSession.revoke(now);
            // Return a failure outcome so the revocation commits before the API returns 401.
            return Optional.empty();
        }

        token.get().consume(now);
        return Optional.of(createToken(currentSession, now));
    }

    public void revoke(String rawToken) {
        if (hasValidFormat(rawToken)) {
            lockSession(hash(rawToken)).ifPresent(session -> session.revoke(clock.instant()));
        }
    }

    private RefreshGrant createToken(RefreshSession session, Instant now) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        tokenRepository.saveAndFlush(new RefreshToken(session, hash(rawToken), now));
        User user = session.getUser();
        Hibernate.initialize(user);
        return new RefreshGrant(user, rawToken, session.getExpiresAt());
    }

    private Optional<RefreshSession> lockSession(String tokenHash) {
        return tokenRepository.findSessionIdByTokenHash(tokenHash)
                .flatMap(sessionRepository::findByIdForUpdate);
    }

    private boolean hasValidFormat(String rawToken) {
        return rawToken != null && TOKEN_FORMAT.matcher(rawToken).matches();
    }

    private String hash(String rawToken) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(rawToken.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    public record RefreshGrant(User user, String token, Instant expiresAt) {

        @Override
        public String toString() {
            return "RefreshGrant[redacted]";
        }
    }
}
