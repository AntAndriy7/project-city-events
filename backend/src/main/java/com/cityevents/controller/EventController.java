package com.cityevents.controller;

import com.cityevents.dto.event.CreateEventRequest;
import com.cityevents.dto.event.EventPageResponse;
import com.cityevents.dto.event.EventResponse;
import com.cityevents.dto.event.PublicEventPageResponse;
import com.cityevents.dto.event.PublicEventResponse;
import com.cityevents.dto.event.PublishedEventFilters;
import com.cityevents.dto.event.UpdateEventRequest;
import com.cityevents.service.EventService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.net.URI;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/events")
@RequiredArgsConstructor
public class EventController {

    private final EventService eventService;

    @GetMapping
    public ResponseEntity<PublicEventPageResponse> getPublishedEvents(
            @Valid @ModelAttribute PublishedEventFilters filters,
            @RequestParam(defaultValue = "0") @PositiveOrZero int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(eventService.getPublishedEvents(filters, page, size));
    }

    @GetMapping("/{eventId}/public")
    public ResponseEntity<PublicEventResponse> getPublishedEvent(@PathVariable @Positive Long eventId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(eventService.getPublishedEvent(eventId));
    }

    @PostMapping
    public ResponseEntity<EventResponse> create(@AuthenticationPrincipal Jwt jwt,
                                               @Valid @RequestBody CreateEventRequest request) {
        EventResponse event = eventService.create(Long.parseLong(jwt.getSubject()), request);
        return ResponseEntity.created(URI.create("/api/events/" + event.id())).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(event);
    }

    @GetMapping("/my")
    public ResponseEntity<EventPageResponse> getOwnEvents(@AuthenticationPrincipal Jwt jwt,
                                                        @RequestParam(defaultValue = "0") @PositiveOrZero int page,
                                                        @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(eventService.getOwnEvents(Long.parseLong(jwt.getSubject()), page, size));
    }

    @GetMapping("/{eventId}")
    public ResponseEntity<EventResponse> getOwnEvent(@AuthenticationPrincipal Jwt jwt,
                                                   @PathVariable @Positive Long eventId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(eventService.getOwnEvent(Long.parseLong(jwt.getSubject()), eventId));
    }

    @PutMapping("/{eventId}")
    public ResponseEntity<EventResponse> update(@AuthenticationPrincipal Jwt jwt,
                                              @PathVariable @Positive Long eventId,
                                              @Valid @RequestBody UpdateEventRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(eventService.update(Long.parseLong(jwt.getSubject()), eventId, request));
    }

    @PostMapping("/{eventId}/resubmit")
    public ResponseEntity<EventResponse> resubmit(@AuthenticationPrincipal Jwt jwt,
                                                @PathVariable @Positive Long eventId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(eventService.resubmit(Long.parseLong(jwt.getSubject()), eventId));
    }

    @PostMapping("/{eventId}/cancel")
    public ResponseEntity<EventResponse> cancel(@AuthenticationPrincipal Jwt jwt,
                                                @PathVariable @Positive Long eventId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(eventService.cancel(Long.parseLong(jwt.getSubject()), eventId));
    }
}
