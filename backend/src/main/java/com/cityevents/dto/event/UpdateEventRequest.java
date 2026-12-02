package com.cityevents.dto.event;

import com.cityevents.dto.event.deserializer.IsoOffsetDateTimeDeserializer;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import tools.jackson.databind.annotation.JsonDeserialize;

public record UpdateEventRequest(
        @NotBlank @Size(max = 200)
        @Pattern(regexp = "(?sU)(?=.*\\S)[^\\x00]+", message = "Title must not be blank or contain null characters")
        String title,

        @NotBlank @Size(max = 5000)
        @Pattern(regexp = "(?sU)(?=.*\\S)[^\\x00]+", message = "Description must not be blank or contain null characters")
        String description,

        @NotNull @JsonDeserialize(using = IsoOffsetDateTimeDeserializer.class)
        OffsetDateTime startsAt,
        @NotNull @JsonDeserialize(using = IsoOffsetDateTimeDeserializer.class)
        OffsetDateTime endsAt,

        @NotBlank @Size(max = 160)
        @Pattern(regexp = "(?sU)(?=.*\\S)[^\\x00]+", message = "Venue name must not be blank or contain null characters")
        String venueName,

        @NotBlank @Size(max = 255)
        @Pattern(regexp = "(?sU)(?=.*\\S)[^\\x00]+", message = "Address must not be blank or contain null characters")
        String address,

        @NotNull @DecimalMin("-90") @DecimalMax("90") BigDecimal latitude,
        @NotNull @DecimalMin("-180") @DecimalMax("180") BigDecimal longitude,
        @NotNull @DecimalMin("0") @Digits(integer = 8, fraction = 2) BigDecimal priceUah,
        @Positive Integer participantLimit,
        @NotEmpty List<@NotNull @Positive Long> categoryIds,
        @NotEmpty List<@NotNull @Positive Long> tagIds
) {

    public UpdateEventRequest {
        title = strip(title);
        description = strip(description);
        venueName = strip(venueName);
        address = strip(address);
    }

    private static String strip(String value) {
        return value == null ? null : value.strip();
    }
}
