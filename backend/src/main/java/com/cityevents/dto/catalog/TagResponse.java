package com.cityevents.dto.catalog;

import java.util.List;

public record TagResponse(Long id, String code, String name, List<Long> categoryIds) {
}
