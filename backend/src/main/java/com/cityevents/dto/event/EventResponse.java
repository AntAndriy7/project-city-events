package com.cityevents.dto.event;

import com.cityevents.entity.EventStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record EventResponse(Long id, Long organizerId, String organizerName,
                            String title, String description, Instant startsAt, Instant endsAt,
                            String venueName, String address, BigDecimal latitude, BigDecimal longitude,
                            BigDecimal priceUah, Integer participantLimit, EventStatus status, String cityCode,
                            Instant cancelledAt, List<Long> categoryIds, List<Long> tagIds,
                            Instant createdAt, Instant updatedAt, long version, String rejectionReason) {
}
