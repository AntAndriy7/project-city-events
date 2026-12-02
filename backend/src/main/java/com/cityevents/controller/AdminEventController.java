package com.cityevents.controller;

import com.cityevents.dto.event.ApproveEventRequest;
import com.cityevents.dto.event.EventPageResponse;
import com.cityevents.dto.event.EventResponse;
import com.cityevents.dto.event.RejectEventRequest;
import com.cityevents.service.EventModerationService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/events")
@RequiredArgsConstructor
public class AdminEventController {

    private final EventModerationService eventModerationService;

    @GetMapping
    public ResponseEntity<EventPageResponse> getQueue(@AuthenticationPrincipal Jwt jwt,
                                                     @RequestParam(defaultValue = "0") @PositiveOrZero int page,
                                                     @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(eventModerationService.getQueue(Long.parseLong(jwt.getSubject()), page, size));
    }

    @PostMapping("/{eventId}/approve")
    public ResponseEntity<EventResponse> approve(@AuthenticationPrincipal Jwt jwt,
                                                @PathVariable @Positive Long eventId,
                                                @Valid @RequestBody ApproveEventRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(eventModerationService.approve(Long.parseLong(jwt.getSubject()), eventId, request.expectedVersion()));
    }

    @PostMapping("/{eventId}/reject")
    public ResponseEntity<EventResponse> reject(@AuthenticationPrincipal Jwt jwt,
                                               @PathVariable @Positive Long eventId,
                                               @Valid @RequestBody RejectEventRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(eventModerationService.reject(Long.parseLong(jwt.getSubject()), eventId,
                        request.expectedVersion(), request.reason()));
    }
}
