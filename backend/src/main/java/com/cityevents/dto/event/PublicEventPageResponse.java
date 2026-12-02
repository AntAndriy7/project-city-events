package com.cityevents.dto.event;

import java.util.List;

public record PublicEventPageResponse(List<PublicEventResponse> content, int page, int size,
                                      long totalElements, int totalPages) {
}
