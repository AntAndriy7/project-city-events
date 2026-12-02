package com.cityevents.dto.event;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

public record RejectEventRequest(
        @NotNull @PositiveOrZero Long expectedVersion,
        @NotBlank @Size(max = 1000)
        @Pattern(regexp = "(?sU)(?=.*\\S)[^\\x00]+", message = "Reason must not be blank or contain null characters")
        String reason
) {
    public RejectEventRequest {
        reason = reason == null ? null : reason.strip();
    }
}
