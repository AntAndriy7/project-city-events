package com.cityevents.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;

@Entity
@Table(name = "refresh_tokens")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@RequiredArgsConstructor
public class RefreshToken {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "session_id", nullable = false, updatable = false)
    @NonNull
    private RefreshSession session;

    @Column(name = "token_hash", nullable = false, unique = true, updatable = false, length = 64)
    @NonNull
    private String tokenHash;

    @Column(name = "created_at", nullable = false, updatable = false)
    @NonNull
    private Instant createdAt;

    @Column(name = "consumed_at")
    private Instant consumedAt;

    public void consume(Instant now) {
        if (consumedAt != null) {
            throw new IllegalStateException("Refresh token has already been consumed");
        }
        consumedAt = Objects.requireNonNull(now, "now");
    }
}
