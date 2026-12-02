package com.cityevents.dto.user;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.util.List;

public record UpdateInterestsRequest(@NotNull List<@NotNull @Positive Long> tagIds) {
}
