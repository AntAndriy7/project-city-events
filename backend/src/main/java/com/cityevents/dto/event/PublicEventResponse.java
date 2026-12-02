package com.cityevents.dto.event;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record PublicEventResponse(Long id, String organizerName, String title, String description,
                                  Instant startsAt, Instant endsAt, String venueName, String address,
                                  BigDecimal latitude, BigDecimal longitude, BigDecimal priceUah,
                                  Integer participantLimit, String cityCode, List<Long> categoryIds, List<Long> tagIds) {
}
