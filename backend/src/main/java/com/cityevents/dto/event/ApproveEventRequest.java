package com.cityevents.dto.event;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

public record ApproveEventRequest(@NotNull @PositiveOrZero Long expectedVersion) {
}
