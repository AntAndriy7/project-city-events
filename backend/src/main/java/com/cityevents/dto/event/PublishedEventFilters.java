package com.cityevents.dto.event;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;

public record PublishedEventFilters(
        @Size(max = 200) @Pattern(regexp = "[^\\x00]*", message = "Search text must not contain null characters") String q,
        @Positive Long categoryId,
        @Positive Long tagId,
        @DateTimeFormat(pattern = "uuuu-MM-dd") LocalDate dateFrom,
        @DateTimeFormat(pattern = "uuuu-MM-dd") LocalDate dateTo,
        @DecimalMin("0") @Digits(integer = 8, fraction = 2) BigDecimal maxPriceUah
) {
    public PublishedEventFilters {
        q = q == null ? "" : q.strip();
    }
}
