package com.cityevents.dto.user;

import com.cityevents.entity.UserRole;
import java.time.Instant;

public record UserResponse(Long id, String email, String displayName, UserRole role,
                           Instant createdAt, Instant updatedAt) {
}
