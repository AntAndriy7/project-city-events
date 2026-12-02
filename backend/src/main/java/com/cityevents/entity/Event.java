package com.cityevents.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "events")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Event {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "organizer_id", nullable = false, updatable = false)
    private User organizer;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(nullable = false, length = 5000)
    private String description;

    @Column(name = "starts_at", nullable = false)
    private Instant startsAt;

    @Column(name = "ends_at", nullable = false)
    private Instant endsAt;

    @Column(name = "venue_name", nullable = false, length = 160)
    private String venueName;

    @Column(nullable = false, length = 255)
    private String address;

    @Column(nullable = false, precision = 10, scale = 7)
    private BigDecimal latitude;

    @Column(nullable = false, precision = 10, scale = 7)
    private BigDecimal longitude;

    @Column(name = "price_uah", nullable = false, precision = 10, scale = 2)
    private BigDecimal priceUah;

    @Column(name = "participant_limit")
    private Integer participantLimit;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private EventStatus status = EventStatus.PENDING;

    @Column(name = "rejection_reason", length = 1000)
    private String rejectionReason;

    @Version
    @Column(nullable = false)
    private long version;

    @Column(name = "city_code", nullable = false, length = 16, updatable = false)
    private String cityCode = "KYIV";

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(
            name = "event_categories",
            joinColumns = @JoinColumn(name = "event_id"),
            inverseJoinColumns = @JoinColumn(name = "category_id")
    )
    private Set<Category> categories = new HashSet<>();

    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(
            name = "event_tags",
            joinColumns = @JoinColumn(name = "event_id"),
            inverseJoinColumns = @JoinColumn(name = "tag_id")
    )
    private Set<Tag> tags = new HashSet<>();

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public Event(User organizer, String title, String description, Instant startsAt, Instant endsAt,
                 String venueName, String address, BigDecimal latitude, BigDecimal longitude,
                 BigDecimal priceUah, Integer participantLimit,
                 Collection<Category> categories, Collection<Tag> tags, Instant now) {
        this.organizer = Objects.requireNonNull(organizer, "organizer");
        replaceDetails(title, description, startsAt, endsAt, venueName, address, latitude, longitude,
                priceUah, participantLimit, categories, tags);
        this.createdAt = Objects.requireNonNull(now, "now").truncatedTo(ChronoUnit.MICROS);
        this.updatedAt = this.createdAt;
    }

    public void updateDetails(String title, String description, Instant startsAt, Instant endsAt,
                              String venueName, String address, BigDecimal latitude, BigDecimal longitude,
                              BigDecimal priceUah, Integer participantLimit,
                              Collection<Category> categories, Collection<Tag> tags, Instant now) {
        replaceDetails(title, description, startsAt, endsAt, venueName, address, latitude, longitude,
                priceUah, participantLimit, categories, tags);
        if (status == EventStatus.APPROVED) {
            status = EventStatus.PENDING;
        }
        // Touch the root even when only category/tag links change.
        updatedAt = Objects.requireNonNull(now, "now").truncatedTo(ChronoUnit.MICROS);
    }

    public void resubmit(Instant now) {
        status = EventStatus.PENDING;
        rejectionReason = null;
        updatedAt = Objects.requireNonNull(now, "now").truncatedTo(ChronoUnit.MICROS);
    }

    public void approve(Instant now) {
        status = EventStatus.APPROVED;
        updatedAt = Objects.requireNonNull(now, "now").truncatedTo(ChronoUnit.MICROS);
    }

    public void reject(String reason, Instant now) {
        rejectionReason = Objects.requireNonNull(reason, "reason");
        status = EventStatus.REJECTED;
        updatedAt = Objects.requireNonNull(now, "now").truncatedTo(ChronoUnit.MICROS);
    }

    public void cancel(Instant now) {
        cancelledAt = Objects.requireNonNull(now, "now").truncatedTo(ChronoUnit.MICROS);
        updatedAt = cancelledAt;
    }

    private void replaceDetails(String title, String description, Instant startsAt, Instant endsAt,
                                String venueName, String address, BigDecimal latitude, BigDecimal longitude,
                                BigDecimal priceUah, Integer participantLimit,
                                Collection<Category> categories, Collection<Tag> tags) {
        Set<Category> replacementCategories = new HashSet<>(Objects.requireNonNull(categories, "categories"));
        Set<Tag> replacementTags = new HashSet<>(Objects.requireNonNull(tags, "tags"));
        this.title = Objects.requireNonNull(title, "title").strip();
        this.description = Objects.requireNonNull(description, "description").strip();
        this.startsAt = Objects.requireNonNull(startsAt, "startsAt");
        this.endsAt = Objects.requireNonNull(endsAt, "endsAt");
        this.venueName = Objects.requireNonNull(venueName, "venueName").strip();
        this.address = Objects.requireNonNull(address, "address").strip();
        this.latitude = Objects.requireNonNull(latitude, "latitude").setScale(7, RoundingMode.HALF_UP);
        this.longitude = Objects.requireNonNull(longitude, "longitude").setScale(7, RoundingMode.HALF_UP);
        this.priceUah = Objects.requireNonNull(priceUah, "priceUah").setScale(2, RoundingMode.UNNECESSARY);
        this.participantLimit = participantLimit;
        this.categories.clear();
        this.categories.addAll(replacementCategories);
        this.tags.clear();
        this.tags.addAll(replacementTags);
    }
}
