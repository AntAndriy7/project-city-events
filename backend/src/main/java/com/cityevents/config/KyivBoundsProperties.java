package com.cityevents.config;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "app.events.kyiv")
public record KyivBoundsProperties(
        @NotNull @DecimalMin("-90") @DecimalMax("90") BigDecimal minLatitude,
        @NotNull @DecimalMin("-90") @DecimalMax("90") BigDecimal maxLatitude,
        @NotNull @DecimalMin("-180") @DecimalMax("180") BigDecimal minLongitude,
        @NotNull @DecimalMin("-180") @DecimalMax("180") BigDecimal maxLongitude
) {

    public KyivBoundsProperties {
        if (minLatitude != null && maxLatitude != null && minLatitude.compareTo(maxLatitude) >= 0) {
            throw new IllegalArgumentException("Kyiv minimum latitude must be below maximum latitude");
        }
        if (minLongitude != null && maxLongitude != null && minLongitude.compareTo(maxLongitude) >= 0) {
            throw new IllegalArgumentException("Kyiv minimum longitude must be below maximum longitude");
        }
    }
}
