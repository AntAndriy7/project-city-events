package com.cityevents.dto.user;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record UpdateProfileRequest(
        @NotBlank
        @Size(max = 120)
        @Pattern(regexp = "(?sU)(?=.*\\S)[^\\x00]+",
                message = "Display name must not be blank or contain null characters")
        String displayName
) {

    public UpdateProfileRequest {
        displayName = displayName == null ? null : displayName.strip();
    }
}
