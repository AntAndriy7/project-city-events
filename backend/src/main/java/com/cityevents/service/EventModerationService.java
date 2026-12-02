package com.cityevents.service;

import com.cityevents.dto.event.EventPageResponse;
import com.cityevents.dto.event.EventResponse;
import com.cityevents.entity.Event;
import com.cityevents.entity.EventStatus;
import com.cityevents.entity.User;
import com.cityevents.entity.UserRole;
import com.cityevents.exception.EventNotFoundException;
import com.cityevents.exception.EventStateConflictException;
import com.cityevents.exception.InvalidAccessTokenException;
import com.cityevents.exception.InvalidEventException;
import com.cityevents.mapper.EventMapper;
import com.cityevents.repository.EventRepository;
import com.cityevents.repository.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class EventModerationService {

    private final EventRepository eventRepository;
    private final UserRepository userRepository;
    private final EventMapper eventMapper;
    private final Clock clock;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public EventPageResponse getQueue(long administratorId, int page, int size) {
        requireAdministrator(userRepository.findById(administratorId).orElseThrow(InvalidAccessTokenException::new));
        if ((long) page * size > Integer.MAX_VALUE) {
            throw new InvalidEventException("page", "Requested page offset is too large.");
        }

        PageRequest pageRequest = PageRequest.of(page, size, Sort.by(Sort.Direction.ASC, "updatedAt", "id"));
        // Page the IDs first and fetch collections from the same database snapshot.
        Page<Long> eventIds = eventRepository.findModerationIds(EventStatus.PENDING, clock.instant(), pageRequest);
        List<EventResponse> content = eventIds.isEmpty() ? List.of()
                : eventRepository.findModerationEventsWithDetails(eventIds.getContent()).stream()
                        .map(eventMapper::toResponse).toList();
        return new EventPageResponse(content, eventIds.getNumber(), eventIds.getSize(),
                eventIds.getTotalElements(), eventIds.getTotalPages());
    }

    @Transactional
    public EventResponse approve(long administratorId, long eventId, long expectedVersion) {
        Event event = lockEventForModeration(administratorId, eventId);
        Instant now = clock.instant();
        validateDecision(event, expectedVersion, now);

        event.approve(now);
        eventRepository.flush();
        return eventMapper.toResponse(event);
    }

    @Transactional
    public EventResponse reject(long administratorId, long eventId, long expectedVersion, String reason) {
        Event event = lockEventForModeration(administratorId, eventId);
        Instant now = clock.instant();
        validateDecision(event, expectedVersion, now);

        event.reject(reason, now);
        eventRepository.flush();
        return eventMapper.toResponse(event);
    }

    private Event lockEventForModeration(long administratorId, long eventId) {
        // Keep the administrator's role stable until the decision commits.
        requireAdministrator(userRepository.findByIdForReadLock(administratorId)
                .orElseThrow(InvalidAccessTokenException::new));
        return eventRepository.findByIdForUpdate(eventId).orElseThrow(EventNotFoundException::new);
    }

    private void requireAdministrator(User user) {
        if (user.getRole() != UserRole.ADMIN) {
            throw new AccessDeniedException("Administrator access is required.");
        }
    }

    private void validateDecision(Event event, long expectedVersion, Instant now) {
        if (event.getStatus() != EventStatus.PENDING || event.getCancelledAt() != null
                || !event.getStartsAt().isAfter(now)) {
            throw new EventStateConflictException("Only pending events that have not started or been cancelled can be moderated.");
        }
        if (event.getVersion() != expectedVersion) {
            throw new EventStateConflictException("The event has changed. Reload it before making a moderation decision.");
        }
    }
}
