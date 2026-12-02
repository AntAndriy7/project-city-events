package com.cityevents.dto.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Locale;

public record RegistrationRequest(
        @NotBlank
        @Email
        @Size(max = 254)
        @Pattern(regexp = "(?U)\\S+", message = "Email must not contain whitespace")
        String email,

        @NotBlank
        @Pattern(regexp = "(?sU)(?=.*\\S).{8,64}",
                message = "Password must contain 8 to 64 characters and must not be blank")
        String password,

        @NotBlank
        @Size(max = 120)
        @Pattern(regexp = "(?sU)(?=.*\\S)[^\\x00]+",
                message = "Display name must not be blank or contain null characters")
        String displayName
) {

    public RegistrationRequest {
        email = email == null ? null : email.strip().toLowerCase(Locale.ROOT);
        displayName = displayName == null ? null : displayName.strip();
    }

    @Override
    public String toString() {
        return "RegistrationRequest[redacted]";
    }
}
