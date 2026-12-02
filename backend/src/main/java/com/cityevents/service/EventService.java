package com.cityevents.service;

import com.cityevents.config.KyivBoundsProperties;
import com.cityevents.dto.event.CreateEventRequest;
import com.cityevents.dto.event.EventPageResponse;
import com.cityevents.dto.event.EventResponse;
import com.cityevents.dto.event.PublicEventPageResponse;
import com.cityevents.dto.event.PublicEventResponse;
import com.cityevents.dto.event.PublishedEventFilters;
import com.cityevents.dto.event.UpdateEventRequest;
import com.cityevents.entity.Category;
import com.cityevents.entity.Event;
import com.cityevents.entity.EventStatus;
import com.cityevents.entity.Tag;
import com.cityevents.entity.User;
import com.cityevents.exception.CategoriesNotFoundException;
import com.cityevents.exception.EventNotFoundException;
import com.cityevents.exception.EventStateConflictException;
import com.cityevents.exception.InvalidAccessTokenException;
import com.cityevents.exception.InvalidEventException;
import com.cityevents.exception.TagsNotFoundException;
import com.cityevents.mapper.EventMapper;
import com.cityevents.repository.CategoryRepository;
import com.cityevents.repository.EventRepository;
import com.cityevents.repository.TagRepository;
import com.cityevents.repository.UserRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class EventService {

    private static final Instant MAX_EVENT_TIME = Instant.parse("9999-12-31T23:59:59.999999Z");
    private static final ZoneId KYIV_ZONE = ZoneId.of("Europe/Kyiv");

    private final EventRepository eventRepository;
    private final UserRepository userRepository;
    private final CategoryRepository categoryRepository;
    private final TagRepository tagRepository;
    private final EventMapper eventMapper;
    private final KyivBoundsProperties kyivBounds;
    private final Clock clock;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PublicEventPageResponse getPublishedEvents(PublishedEventFilters filters, int page, int size) {
        validatePageOffset(page, size);
        LocalDate dateFrom = filters.dateFrom();
        LocalDate dateTo = filters.dateTo();
        validateFilterDate(dateFrom, "dateFrom");
        validateFilterDate(dateTo, "dateTo");
        if (dateFrom != null && dateTo != null && dateFrom.isAfter(dateTo)) {
            throw new InvalidEventException("dateTo", "End date must be on or after the start date.");
        }

        Instant startsAtFrom = dateFrom == null ? null : dateFrom.atStartOfDay(KYIV_ZONE).toInstant();
        // Event times are stored with microsecond precision. Include the last instant of dateTo.
        Instant startsAtThrough = dateTo == null ? null
                : dateTo.plusDays(1).atStartOfDay(KYIV_ZONE).toInstant().minus(1, ChronoUnit.MICROS);

        // Page the event IDs before fetching collections from the same snapshot.
        Page<Long> eventIds = eventRepository.findPublishedIds(filters.q(), filters.categoryId(), filters.tagId(),
                startsAtFrom, startsAtThrough, filters.maxPriceUah(), PageRequest.of(page, size));
        List<PublicEventResponse> content = eventIds.isEmpty() ? List.of()
                : eventRepository.findPublishedWithDetails(eventIds.getContent()).stream()
                        .map(eventMapper::toPublicResponse).toList();
        return new PublicEventPageResponse(content, eventIds.getNumber(), eventIds.getSize(),
                eventIds.getTotalElements(), eventIds.getTotalPages());
    }

    @Transactional(readOnly = true)
    public PublicEventResponse getPublishedEvent(long eventId) {
        Event event = eventRepository.findPublishedById(eventId).orElseThrow(EventNotFoundException::new);
        return eventMapper.toPublicResponse(event);
    }

    @Transactional
    public EventResponse create(long organizerId, CreateEventRequest request) {
        User organizer = userRepository.findById(organizerId).orElseThrow(InvalidAccessTokenException::new);
        Instant now = clock.instant();
        Instant startsAt = request.startsAt().toInstant().truncatedTo(ChronoUnit.MICROS);
        Instant endsAt = request.endsAt().toInstant().truncatedTo(ChronoUnit.MICROS);
        validateTime(startsAt, endsAt, now);
        validateLocation(request.latitude(), request.longitude());

        CatalogSelection catalog = loadCatalog(request.categoryIds(), request.tagIds());

        Event event = new Event(organizer, request.title(), request.description(), startsAt, endsAt,
                request.venueName(), request.address(), request.latitude(), request.longitude(),
                request.priceUah(), request.participantLimit(), catalog.categories(), catalog.tags(), now);
        return eventMapper.toResponse(eventRepository.saveAndFlush(event));
    }

    @Transactional(readOnly = true)
    public EventPageResponse getOwnEvents(long organizerId, int page, int size) {
        ensureOrganizerExists(organizerId);
        validatePageOffset(page, size);

        PageRequest pageRequest = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt", "id"));
        // Paginate IDs first: fetching collections in a paginated query would paginate in memory.
        Page<Long> eventIds = eventRepository.findIdsByOrganizerId(organizerId, pageRequest);
        // The details query repeats the page ordering because IN does not preserve the ID order.
        List<EventResponse> content = eventIds.isEmpty() ? List.of()
                : eventRepository.findOwnedWithDetails(organizerId, eventIds.getContent()).stream()
                        .map(eventMapper::toResponse).toList();
        return new EventPageResponse(content, eventIds.getNumber(), eventIds.getSize(),
                eventIds.getTotalElements(), eventIds.getTotalPages());
    }

    @Transactional(readOnly = true)
    public EventResponse getOwnEvent(long organizerId, long eventId) {
        ensureOrganizerExists(organizerId);
        Event event = eventRepository.findByIdAndOrganizerId(eventId, organizerId)
                .orElseThrow(EventNotFoundException::new);
        return eventMapper.toResponse(event);
    }

    @Transactional
    public EventResponse update(long organizerId, long eventId, UpdateEventRequest request) {
        Event event = lockOwnEvent(organizerId, eventId);
        Instant now = clock.instant();
        validateEditable(event, now);

        Instant startsAt = request.startsAt().toInstant().truncatedTo(ChronoUnit.MICROS);
        Instant endsAt = request.endsAt().toInstant().truncatedTo(ChronoUnit.MICROS);
        validateTime(startsAt, endsAt, now);
        validateLocation(request.latitude(), request.longitude());
        CatalogSelection catalog = loadCatalog(request.categoryIds(), request.tagIds());

        event.updateDetails(request.title(), request.description(), startsAt, endsAt,
                request.venueName(), request.address(), request.latitude(), request.longitude(),
                request.priceUah(), request.participantLimit(), catalog.categories(), catalog.tags(), now);
        eventRepository.flush();
        return eventMapper.toResponse(event);
    }

    @Transactional
    public EventResponse resubmit(long organizerId, long eventId) {
        Event event = lockOwnEvent(organizerId, eventId);
        Instant now = clock.instant();
        validateEditable(event, now);
        if (event.getStatus() != EventStatus.REJECTED) {
            throw new EventStateConflictException("Only rejected events can be resubmitted.");
        }
        validateTime(event.getStartsAt(), event.getEndsAt(), now);
        validateLocation(event.getLatitude(), event.getLongitude());
        loadCatalog(event.getCategories().stream().map(Category::getId).toList(),
                event.getTags().stream().map(Tag::getId).toList());

        event.resubmit(now);
        eventRepository.flush();
        return eventMapper.toResponse(event);
    }

    @Transactional
    public EventResponse cancel(long organizerId, long eventId) {
        Event event = lockOwnEvent(organizerId, eventId);
        if (event.getCancelledAt() == null) {
            Instant now = clock.instant();
            if (!event.getEndsAt().isAfter(now)) {
                throw new EventStateConflictException("Finished events cannot be cancelled.");
            }
            event.cancel(now);
            eventRepository.flush();
        }
        return eventMapper.toResponse(event);
    }

    private Event lockOwnEvent(long organizerId, long eventId) {
        ensureOrganizerExists(organizerId);
        // Lock only the event row; collection fetch joins can produce unsupported outer-join locks in PostgreSQL.
        return eventRepository.findOwnedByIdForUpdate(eventId, organizerId).orElseThrow(EventNotFoundException::new);
    }

    private void validateEditable(Event event, Instant now) {
        if (event.getCancelledAt() != null) {
            throw new EventStateConflictException("Cancelled events cannot be edited or resubmitted.");
        }
        if (!event.getStartsAt().isAfter(now)) {
            throw new EventStateConflictException("Events that have already started cannot be edited or resubmitted.");
        }
    }

    private void ensureOrganizerExists(long organizerId) {
        if (!userRepository.existsById(organizerId)) {
            throw new InvalidAccessTokenException();
        }
    }

    private void validatePageOffset(int page, int size) {
        if ((long) page * size > Integer.MAX_VALUE) {
            throw new InvalidEventException("page", "Requested page offset is too large.");
        }
    }

    private void validateFilterDate(LocalDate date, String field) {
        if (date != null && (date.getYear() < 1 || date.getYear() > 9999)) {
            throw new InvalidEventException(field, "Date must be within years 0001 to 9999.");
        }
    }

    private void validateTime(Instant startsAt, Instant endsAt, Instant now) {
        if (startsAt.isAfter(MAX_EVENT_TIME)) {
            throw new InvalidEventException("startsAt", "Event start must be within UTC years 0001 to 9999.");
        }
        if (endsAt.isAfter(MAX_EVENT_TIME)) {
            throw new InvalidEventException("endsAt", "Event end must be within UTC years 0001 to 9999.");
        }
        if (!startsAt.isAfter(now)) {
            throw new InvalidEventException("startsAt", "Event start must be in the future.");
        }
        if (!endsAt.isAfter(startsAt)) {
            throw new InvalidEventException("endsAt", "Event end must be after its start.");
        }
    }

    private CatalogSelection loadCatalog(Collection<Long> requestedCategoryIds, Collection<Long> requestedTagIds) {
        Set<Long> categoryIds = new TreeSet<>(requestedCategoryIds);
        Set<Long> tagIds = new TreeSet<>(requestedTagIds);
        if (categoryIds.isEmpty()) {
            throw new InvalidEventException("categoryIds", "At least one category is required.");
        }
        if (tagIds.isEmpty()) {
            throw new InvalidEventException("tagIds", "At least one tag is required.");
        }
        List<Category> categories = categoryRepository.findAllById(categoryIds);
        List<Tag> tags = tagRepository.findDistinctByIdIn(tagIds);
        validateCatalog(categoryIds, tagIds, categories, tags);
        return new CatalogSelection(categories, tags);
    }

    private void validateLocation(BigDecimal latitude, BigDecimal longitude) {
        if (latitude.compareTo(kyivBounds.minLatitude()) < 0 || latitude.compareTo(kyivBounds.maxLatitude()) > 0) {
            throw new InvalidEventException("latitude", "Event location must be inside the configured Kyiv area.");
        }
        if (longitude.compareTo(kyivBounds.minLongitude()) < 0 || longitude.compareTo(kyivBounds.maxLongitude()) > 0) {
            throw new InvalidEventException("longitude", "Event location must be inside the configured Kyiv area.");
        }
    }

    private void validateCatalog(Set<Long> categoryIds, Set<Long> tagIds,
                                 List<Category> categories, List<Tag> tags) {
        Set<Long> foundCategoryIds = categories.stream().map(Category::getId).collect(Collectors.toSet());
        List<Long> missingCategoryIds = categoryIds.stream().filter(id -> !foundCategoryIds.contains(id)).toList();
        if (!missingCategoryIds.isEmpty()) {
            throw new CategoriesNotFoundException(missingCategoryIds);
        }
        Set<Long> foundTagIds = tags.stream().map(Tag::getId).collect(Collectors.toSet());
        List<Long> missingTagIds = tagIds.stream().filter(id -> !foundTagIds.contains(id)).toList();
        if (!missingTagIds.isEmpty()) {
            throw new TagsNotFoundException(missingTagIds);
        }
        List<Long> incompatibleTagIds = tags.stream()
                .filter(tag -> tag.getCategories().stream().noneMatch(category -> categoryIds.contains(category.getId())))
                .map(Tag::getId).sorted().toList();
        if (!incompatibleTagIds.isEmpty()) {
            throw new InvalidEventException("tagIds",
                    "Tags must belong to a selected category. Incompatible tag IDs: " + incompatibleTagIds);
        }
    }

    private record CatalogSelection(List<Category> categories, List<Tag> tags) {
    }
}
