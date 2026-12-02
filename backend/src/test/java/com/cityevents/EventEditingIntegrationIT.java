package com.cityevents;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@ActiveProfiles("test")
@AutoConfigureMockMvc
@SpringBootTest(useMainMethod = SpringBootTest.UseMainMethod.ALWAYS)
class EventEditingIntegrationIT {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7")
            .withDatabaseName("city_events_edit_events_test")
            .withUsername("city_events_edit_events_test")
            .withPassword(UUID.randomUUID().toString());

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper jsonMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private Clock clock;

    @BeforeEach
    void clearCreatedEventsAndAccounts() {
        jdbcTemplate.update("DELETE FROM events");
        jdbcTemplate.update("DELETE FROM refresh_tokens");
        jdbcTemplate.update("DELETE FROM refresh_sessions");
        jdbcTemplate.update("DELETE FROM users");
    }

    @Test
    void replacesEditableDetailsWithCanonicalValuesAndPreservesServerControlledFields() throws Exception {
        Account owner = register("edit-owner@example.com");
        Account other = register("edit-other@example.com");
        JsonNode created = create(owner, validRequest());
        long eventId = created.path("id").asLong();
        Map<String, Object> request = validRequest();
        Instant start = clock.instant().plus(Duration.ofDays(2)).truncatedTo(ChronoUnit.SECONDS).plusNanos(123456789);
        request.put("title", "  Updated meetup  ");
        request.put("description", "  Updated description\nSecond line  ");
        request.put("startsAt", start.toString());
        request.put("endsAt", start.plusSeconds(3600).toString());
        request.put("venueName", "  New venue  ");
        request.put("address", "  New Kyiv address  ");
        request.put("latitude", new BigDecimal("50.460123456"));
        request.put("longitude", new BigDecimal("30.530123456"));
        request.put("priceUah", new BigDecimal("250.5"));
        request.put("participantLimit", 12);
        request.put("categoryIds", List.of(categoryId("it"), categoryId("education"), categoryId("it")));
        request.put("tagIds", List.of(tagId("java"), tagId("artificial-intelligence"), tagId("java")));
        request.put("id", Long.MAX_VALUE);
        request.put("organizerId", other.id());
        request.put("status", "APPROVED");
        request.put("cityCode", "LVIV");
        request.put("cancelledAt", clock.instant().toString());
        request.put("createdAt", "2000-01-01T00:00:00Z");
        request.put("updatedAt", "2000-01-01T00:00:00Z");

        MvcResult result = edit(owner, eventId, request, 200);
        JsonNode updated = response(result);

        assertThat(updated.path("id")).isEqualTo(created.path("id"));
        assertThat(updated.path("organizerId")).isEqualTo(created.path("organizerId"));
        assertThat(updated.path("createdAt")).isEqualTo(created.path("createdAt"));
        assertThat(updated.path("status").asText()).isEqualTo("PENDING");
        assertThat(updated.path("cityCode").asText()).isEqualTo("KYIV");
        assertThat(updated.path("cancelledAt").isNull()).isTrue();
        assertThat(updated.path("title").asText()).isEqualTo("Updated meetup");
        assertThat(updated.path("description").asText()).isEqualTo("Updated description\nSecond line");
        assertThat(updated.path("venueName").asText()).isEqualTo("New venue");
        assertThat(updated.path("address").asText()).isEqualTo("New Kyiv address");
        assertThat(Instant.parse(updated.path("startsAt").asText())).isEqualTo(start.truncatedTo(ChronoUnit.MICROS));
        assertThat(Instant.parse(updated.path("endsAt").asText()))
                .isEqualTo(start.plusSeconds(3600).truncatedTo(ChronoUnit.MICROS));
        assertThat(updated.path("latitude").decimalValue()).isEqualByComparingTo("50.4601235");
        assertThat(updated.path("longitude").decimalValue()).isEqualByComparingTo("30.5301235");
        assertThat(updated.path("priceUah").decimalValue()).isEqualByComparingTo("250.50");
        assertThat(updated.path("participantLimit").asInt()).isEqualTo(12);
        assertThat(ids(updated.path("categoryIds")))
                .containsExactlyInAnyOrder(categoryId("it"), categoryId("education")).isSorted();
        assertThat(ids(updated.path("tagIds")))
                .containsExactlyInAnyOrder(tagId("java"), tagId("artificial-intelligence")).isSorted();
        assertThat(read(owner, eventId)).isEqualTo(updated);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM events", Integer.class)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM event_tags WHERE event_id = ?",
                Integer.class, eventId)).isEqualTo(2);
        assertPrivateResponse(result);
    }

    @ParameterizedTest
    @MethodSource("editTransitions")
    void appliesModerationRulesEvenWhenTheSubmittedDetailsAreUnchanged(String initialStatus,
                                                                     String expectedStatus) throws Exception {
        Account owner = register("edit-transition@example.com");
        Map<String, Object> request = validRequest();
        JsonNode created = create(owner, request);
        long eventId = created.path("id").asLong();
        setStatus(eventId, initialStatus);
        ageUpdateTimestamp(eventId);

        JsonNode updated = response(edit(owner, eventId, request, 200));

        assertThat(updated.path("status").asText()).isEqualTo(expectedStatus);
        assertThat(updated.path("createdAt")).isEqualTo(created.path("createdAt"));
        assertThat(Instant.parse(updated.path("updatedAt").asText())).isAfter(Instant.parse("2000-01-01T00:00:00Z"));
        assertThat(read(owner, eventId)).isEqualTo(updated);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "REJECTED"})
    void updatesTheTimestampWhenOnlyCatalogLinksChange(String initialStatus) throws Exception {
        Account owner = register("catalog-only-edit@example.com");
        Map<String, Object> request = validRequest();
        JsonNode created = create(owner, request);
        long eventId = created.path("id").asLong();
        setStatus(eventId, initialStatus);
        ageUpdateTimestamp(eventId);
        request.put("categoryIds", List.of(categoryId("music")));
        request.put("tagIds", List.of(tagId("jazz")));

        JsonNode updated = response(edit(owner, eventId, request, 200));

        assertThat(updated.path("status").asText()).isEqualTo(initialStatus);
        assertThat(updated.path("createdAt")).isEqualTo(created.path("createdAt"));
        assertThat(Instant.parse(updated.path("updatedAt").asText())).isAfter(Instant.parse("2000-01-01T00:00:00Z"));
        assertThat(ids(updated.path("categoryIds"))).containsExactly(categoryId("music"));
        assertThat(ids(updated.path("tagIds"))).containsExactly(tagId("jazz"));
        assertThat(read(owner, eventId)).isEqualTo(updated);
    }

    @Test
    void removesTheParticipantLimitWhenOmittedInTheReplacement() throws Exception {
        Account owner = register("remove-event-limit@example.com");
        Map<String, Object> original = validRequest();
        original.put("participantLimit", 10);
        long eventId = create(owner, original).path("id").asLong();
        Map<String, Object> replacement = new HashMap<>(original);
        replacement.remove("participantLimit");

        JsonNode updated = response(edit(owner, eventId, replacement, 200));

        assertThat(updated.path("participantLimit").isNull()).isTrue();
        assertThat(read(owner, eventId).path("participantLimit").isNull()).isTrue();
    }

    @Test
    void resubmitsARejectedEventExplicitlyWithoutRequiringAnEditAndRejectsTheSecondSubmission() throws Exception {
        Account owner = register("resubmit-event@example.com");
        long eventId = create(owner, validRequest()).path("id").asLong();
        setStatus(eventId, "REJECTED");
        ageUpdateTimestamp(eventId);
        JsonNode before = read(owner, eventId);

        MvcResult result = resubmit(owner, eventId, 200);
        JsonNode submitted = response(result);

        assertThat(submitted.path("status").asText()).isEqualTo("PENDING");
        for (String field : List.of("id", "organizerId", "title", "createdAt", "categoryIds", "tagIds", "startsAt")) {
            assertThat(submitted.path(field)).isEqualTo(before.path(field));
        }
        assertThat(Instant.parse(submitted.path("updatedAt").asText())).isAfter(Instant.parse("2000-01-01T00:00:00Z"));
        assertPrivateResponse(result);
        resubmit(owner, eventId, 409);
        assertThat(read(owner, eventId)).isEqualTo(submitted);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "APPROVED"})
    void rejectsResubmittingAnEventThatIsNotRejected(String initialStatus) throws Exception {
        Account owner = register("invalid-resubmit-state@example.com");
        long eventId = create(owner, validRequest()).path("id").asLong();
        setStatus(eventId, initialStatus);
        JsonNode before = read(owner, eventId);

        resubmit(owner, eventId, 409);

        assertThat(read(owner, eventId)).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"cancelled", "ongoing", "past"})
    void rejectsEditingOrResubmittingCancelledOrStartedEventsEvenWhenMovedIntoTheFuture(String lifecycle)
            throws Exception {
        Account owner = register("immutable-history@example.com");
        long eventId = create(owner, validRequest()).path("id").asLong();
        setStatus(eventId, "REJECTED");
        if (lifecycle.equals("cancelled")) {
            jdbcTemplate.update("UPDATE events SET cancelled_at = CURRENT_TIMESTAMP WHERE id = ?", eventId);
        } else if (lifecycle.equals("ongoing")) {
            jdbcTemplate.update("""
                    UPDATE events SET starts_at = CURRENT_TIMESTAMP - INTERVAL '1 hour',
                        ends_at = CURRENT_TIMESTAMP + INTERVAL '1 hour' WHERE id = ?
                    """, eventId);
        } else {
            jdbcTemplate.update("""
                    UPDATE events SET starts_at = CURRENT_TIMESTAMP - INTERVAL '2 days',
                        ends_at = CURRENT_TIMESTAMP - INTERVAL '1 day' WHERE id = ?
                    """, eventId);
        }
        JsonNode before = read(owner, eventId);

        edit(owner, eventId, validRequest(), 409);
        resubmit(owner, eventId, 409);

        assertThat(read(owner, eventId)).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "APPROVED", "REJECTED"})
    void cancelsAnOwnEventWithoutChangingItsModerationOrOtherDetails(String moderationStatus) throws Exception {
        Account owner = register("cancel-event-owner@example.com");
        long eventId = create(owner, validRequest()).path("id").asLong();
        setStatus(eventId, moderationStatus);
        JsonNode before = read(owner, eventId);
        if (moderationStatus.equals("APPROVED")) {
            mockMvc.perform(get("/api/events/" + eventId + "/public")).andExpect(status().isOk());
        }

        Instant requestedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
        MvcResult result = cancel(owner, eventId, 200);
        JsonNode cancelled = response(result);

        assertPrivateResponse(result);
        Instant cancelledAt = Instant.parse(cancelled.path("cancelledAt").asText());
        assertThat(cancelledAt).isBetween(requestedAt, clock.instant());
        assertThat(cancelledAt).isEqualTo(cancelledAt.truncatedTo(ChronoUnit.MICROS));
        assertThat(cancelled.path("updatedAt")).isEqualTo(cancelled.path("cancelledAt"));
        assertThat(cancelled.path("version").asLong()).isEqualTo(before.path("version").asLong() + 1);
        for (String field : List.of("id", "organizerId", "organizerName", "title", "description", "startsAt", "endsAt",
                "venueName", "address", "latitude", "longitude", "priceUah", "participantLimit", "status",
                "rejectionReason", "cityCode", "categoryIds", "tagIds", "createdAt")) {
            assertThat(cancelled.path(field)).as(field).isEqualTo(before.path(field));
        }
        assertThat(response(cancel(owner, eventId, 200))).isEqualTo(cancelled);
        assertThat(read(owner, eventId)).isEqualTo(cancelled);
        JsonNode ownEvents = response(mockMvc.perform(get("/api/events/my")
                        .header(HttpHeaders.AUTHORIZATION, owner.authorization()))
                .andExpect(status().isOk()).andReturn()).path("content");
        assertThat(ownEvents.get(0)).isEqualTo(cancelled);
        JsonNode publicEvents = response(mockMvc.perform(get("/api/events")).andExpect(status().isOk()).andReturn());
        assertThat(publicEvents.path("totalElements").asLong()).isZero();
        mockMvc.perform(get("/api/events/" + eventId + "/public")).andExpect(status().isNotFound());
        edit(owner, eventId, validRequest(), 409);
        if (moderationStatus.equals("REJECTED")) {
            resubmit(owner, eventId, 409);
        }
    }

    @Test
    void allowsAnOngoingEventToBeCancelledAndKeepsCancellationIdempotentAfterItEnds() throws Exception {
        Account owner = register("lifecycle-cancel-owner@example.com");
        long ongoingId = create(owner, validRequest()).path("id").asLong();
        long endedId = create(owner, validRequest()).path("id").asLong();
        jdbcTemplate.update("""
                UPDATE events SET starts_at = CURRENT_TIMESTAMP - INTERVAL '1 hour',
                    ends_at = CURRENT_TIMESTAMP + INTERVAL '1 hour' WHERE id = ?
                """, ongoingId);
        setEnded(endedId);
        JsonNode ended = read(owner, endedId);

        cancel(owner, endedId, 409);
        assertThat(read(owner, endedId)).isEqualTo(ended);
        JsonNode cancelled = response(cancel(owner, ongoingId, 200));
        setEnded(ongoingId);

        JsonNode afterEnd = read(owner, ongoingId);
        assertThat(response(cancel(owner, ongoingId, 200))).isEqualTo(afterEnd);
        assertThat(afterEnd.path("cancelledAt")).isEqualTo(cancelled.path("cancelledAt"));
        assertThat(afterEnd.path("updatedAt")).isEqualTo(cancelled.path("updatedAt"));
        assertThat(afterEnd.path("version")).isEqualTo(cancelled.path("version"));
    }

    @Test
    void removesCancelledPendingEventsFromTheModerationQueue() throws Exception {
        Account owner = register("pending-cancel-owner@example.com");
        Account admin = register("pending-cancel-admin@example.com");
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", admin.id());
        Account administrator = login(admin);
        long eventId = create(owner, validRequest()).path("id").asLong();
        assertThat(moderationQueue(administrator).path("totalElements").asLong()).isEqualTo(1);

        JsonNode cancelled = response(cancel(owner, eventId, 200));

        assertThat(moderationQueue(administrator).path("totalElements").asLong()).isZero();
        mockMvc.perform(post("/api/admin/events/" + eventId + "/approve")
                        .header(HttpHeaders.AUTHORIZATION, administrator.authorization())
                        .contentType(MediaType.APPLICATION_JSON).content(jsonMapper.writeValueAsString(
                                Map.of("expectedVersion", cancelled.path("version").asLong()))))
                .andExpect(status().isConflict());
        assertThat(read(owner, eventId)).isEqualTo(cancelled);
    }

    @Test
    void appliesConcurrentCancellationRequestsOnlyOnce() throws Exception {
        Account owner = register("concurrent-cancel-owner@example.com");
        JsonNode created = create(owner, validRequest());
        long eventId = created.path("id").asLong();
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<JsonNode> first = executor.submit(() -> concurrentCancel(owner, eventId, ready, start));
            Future<JsonNode> second = executor.submit(() -> concurrentCancel(owner, eventId, ready, start));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            JsonNode cancelled = first.get(20, TimeUnit.SECONDS);
            assertThat(second.get(20, TimeUnit.SECONDS)).isEqualTo(cancelled);
            assertThat(cancelled.path("version").asLong()).isEqualTo(created.path("version").asLong() + 1);
            assertThat(read(owner, eventId)).isEqualTo(cancelled);
        }
    }

    @Test
    void hidesMissingAndForeignEventsFromOwnerMutationsIncludingForAdministrators() throws Exception {
        Account owner = register("protected-edit-owner@example.com");
        Account other = register("protected-edit-other@example.com");
        long eventId = create(owner, validRequest()).path("id").asLong();
        setStatus(eventId, "REJECTED");
        JsonNode before = read(owner, eventId);
        Map<String, Object> request = validRequest();
        request.put("organizerId", other.id());
        JsonNode missingEdit = response(edit(other, Long.MAX_VALUE, request, 404));
        JsonNode foreignEdit = response(edit(other, eventId, request, 404));
        JsonNode missingResubmit = response(resubmit(other, Long.MAX_VALUE, 404));
        JsonNode foreignResubmit = response(resubmit(other, eventId, 404));
        JsonNode missingCancel = response(cancel(other, Long.MAX_VALUE, 404));
        JsonNode foreignCancel = response(cancel(other, eventId, 404));
        assertThat(foreignEdit.path("detail").asText()).isEqualTo("Event not found.");
        assertThat(foreignEdit.path("detail")).isEqualTo(missingEdit.path("detail"));
        assertThat(foreignResubmit.path("detail")).isEqualTo(missingResubmit.path("detail"));
        assertThat(foreignResubmit.path("detail")).isEqualTo(foreignEdit.path("detail"));
        assertThat(foreignCancel.path("detail")).isEqualTo(missingCancel.path("detail"));
        assertThat(foreignCancel.path("detail")).isEqualTo(foreignEdit.path("detail"));

        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", other.id());
        Account administrator = login(other);
        edit(administrator, eventId, request, 404);
        resubmit(administrator, eventId, 404);
        cancel(administrator, eventId, 404);
        assertThat(read(owner, eventId)).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"edit", "resubmit", "cancel"})
    void requiresAValidAccessToken(String operation) throws Exception {
        MockHttpServletRequestBuilder request = mutation(operation, 1L, validRequest());
        mockMvc.perform(request).andExpect(status().isUnauthorized());
        mockMvc.perform(mutation(operation, 1L, validRequest())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer invalid-access-token"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsDeletedAccountsBeforeAttemptingAnOwnerMutation() throws Exception {
        Account deleted = register("deleted-event-editor@example.com");
        jdbcTemplate.update("DELETE FROM users WHERE id = ?", deleted.id());

        edit(deleted, Long.MAX_VALUE, validRequest(), 401);
        resubmit(deleted, Long.MAX_VALUE, 401);
        cancel(deleted, Long.MAX_VALUE, 401);
    }

    @Test
    void rejectsInvalidCancellationIds() throws Exception {
        Account owner = register("cancel-invalid-id@example.com");
        for (String eventId : List.of("0", "-1", "not-an-id", "9223372036854775808")) {
            mockMvc.perform(post("/api/events/{eventId}/cancel", eventId)
                            .header(HttpHeaders.AUTHORIZATION, owner.authorization()))
                    .andExpect(status().isBadRequest());
        }
    }

    @ParameterizedTest
    @MethodSource("invalidEdits")
    void rejectsInvalidReplacementDataWithoutChangingAnApprovedEvent(String field, Object value) throws Exception {
        Account owner = register("invalid-event-edit@example.com");
        long eventId = create(owner, validRequest()).path("id").asLong();
        setStatus(eventId, "APPROVED");
        JsonNode before = read(owner, eventId);
        Map<String, Object> request = validRequest();
        request.put(field, value);

        edit(owner, eventId, request, 400);

        assertThat(read(owner, eventId)).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing-category", "missing-tag", "incompatible-tag"})
    void validatesCatalogReferencesBeforeChangingDetailsStatusOrLinks(String invalidCatalog) throws Exception {
        Account owner = register("invalid-edit-catalog@example.com");
        long eventId = create(owner, validRequest()).path("id").asLong();
        setStatus(eventId, "APPROVED");
        JsonNode before = read(owner, eventId);
        Map<String, Object> request = validRequest();
        request.put("title", "Must not be persisted");
        int expectedStatus = 404;
        if (invalidCatalog.equals("missing-category")) {
            request.put("categoryIds", List.of(Long.MAX_VALUE));
        } else if (invalidCatalog.equals("missing-tag")) {
            request.put("tagIds", List.of(Long.MAX_VALUE));
        } else {
            request.put("tagIds", List.of(tagId("jazz")));
            expectedStatus = 400;
        }

        edit(owner, eventId, request, expectedStatus);

        assertThat(read(owner, eventId)).isEqualTo(before);
    }

    @Test
    void revalidatesTheCurrentCatalogBeforeResubmittingARejectedEvent() throws Exception {
        Account owner = register("revalidate-resubmit@example.com");
        long eventId = create(owner, validRequest()).path("id").asLong();
        setStatus(eventId, "REJECTED");
        jdbcTemplate.update("DELETE FROM event_categories WHERE event_id = ?", eventId);
        jdbcTemplate.update("INSERT INTO event_categories (event_id, category_id) VALUES (?, ?)",
                eventId, categoryId("music"));
        JsonNode before = read(owner, eventId);

        resubmit(owner, eventId, 400);

        assertThat(read(owner, eventId)).isEqualTo(before);
    }

    @Test
    void serializesConcurrentEditsAndKeepsACompleteConsistentReplacement() throws Exception {
        Account owner = register("concurrent-event-editor@example.com");
        long eventId = create(owner, validRequest()).path("id").asLong();
        setStatus(eventId, "APPROVED");
        Map<String, Object> first = validRequest();
        first.put("title", "Jazz replacement");
        first.put("categoryIds", List.of(categoryId("music")));
        first.put("tagIds", List.of(tagId("jazz")));
        Map<String, Object> second = validRequest();
        second.put("title", "Flutter replacement");
        second.put("tagIds", List.of(tagId("flutter")));
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<MvcResult> firstResult = executor.submit(() -> concurrentEdit(owner, eventId, first, ready, start));
            Future<MvcResult> secondResult = executor.submit(() -> concurrentEdit(owner, eventId, second, ready, start));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(firstResult.get(20, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(200);
            assertThat(secondResult.get(20, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(200);
        }

        JsonNode updated = read(owner, eventId);
        assertThat(updated.path("status").asText()).isEqualTo("PENDING");
        assertThat(updated.path("title").asText()).isIn("Jazz replacement", "Flutter replacement");
        if (updated.path("title").asText().equals("Jazz replacement")) {
            assertThat(ids(updated.path("categoryIds"))).containsExactly(categoryId("music"));
            assertThat(ids(updated.path("tagIds"))).containsExactly(tagId("jazz"));
        } else {
            assertThat(ids(updated.path("categoryIds"))).containsExactly(categoryId("it"));
            assertThat(ids(updated.path("tagIds"))).containsExactly(tagId("flutter"));
        }
    }

    private Account register(String email) throws Exception {
        String password = UUID.randomUUID().toString();
        MvcResult result = mockMvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(Map.of(
                                "email", email, "password", password, "displayName", "Event organizer"))))
                .andExpect(status().isCreated()).andReturn();
        JsonNode body = response(result);
        return new Account(body.path("user").path("id").asLong(), email, password,
                "Bearer " + body.path("accessToken").asText());
    }

    private Account login(Account account) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(Map.of(
                                "email", account.email(), "password", account.password()))))
                .andExpect(status().isOk()).andReturn();
        return new Account(account.id(), account.email(), account.password(),
                "Bearer " + response(result).path("accessToken").asText());
    }

    private Map<String, Object> validRequest() {
        Instant start = clock.instant().plus(Duration.ofDays(1)).truncatedTo(ChronoUnit.MICROS);
        return new HashMap<>(Map.ofEntries(
                Map.entry("title", "Original meetup"),
                Map.entry("description", "Original event description."),
                Map.entry("startsAt", start.toString()),
                Map.entry("endsAt", start.plusSeconds(7200).toString()),
                Map.entry("venueName", "Kyiv coworking space"),
                Map.entry("address", "Khreshchatyk Street, 1"),
                Map.entry("latitude", new BigDecimal("50.4501")),
                Map.entry("longitude", new BigDecimal("30.5234")),
                Map.entry("priceUah", new BigDecimal("100.00")),
                Map.entry("categoryIds", List.of(categoryId("it"))),
                Map.entry("tagIds", List.of(tagId("java")))));
    }

    private JsonNode create(Account account, Map<String, Object> request) throws Exception {
        return response(mockMvc.perform(post("/api/events").header(HttpHeaders.AUTHORIZATION, account.authorization())
                        .contentType(MediaType.APPLICATION_JSON).content(jsonMapper.writeValueAsString(request)))
                .andExpect(status().isCreated()).andReturn());
    }

    private MvcResult edit(Account account, long eventId, Map<String, Object> request, int expectedStatus) throws Exception {
        return performMutation(account, mutation("edit", eventId, request), expectedStatus);
    }

    private MvcResult resubmit(Account account, long eventId, int expectedStatus) throws Exception {
        return performMutation(account, mutation("resubmit", eventId, Map.of()), expectedStatus);
    }

    private MvcResult cancel(Account account, long eventId, int expectedStatus) throws Exception {
        return performMutation(account, mutation("cancel", eventId, Map.of()), expectedStatus);
    }

    private MvcResult performMutation(Account account, MockHttpServletRequestBuilder request, int expectedStatus)
            throws Exception {
        MvcResult result = mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, account.authorization()))
                .andExpect(status().is(expectedStatus)).andReturn();
        if (expectedStatus >= 400) {
            assertThat(result.getResponse().getContentType()).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        }
        return result;
    }

    private MockHttpServletRequestBuilder mutation(String operation, long eventId, Map<String, Object> request)
            throws Exception {
        if (operation.equals("resubmit") || operation.equals("cancel")) {
            return post("/api/events/" + eventId + "/" + operation);
        }
        return put("/api/events/" + eventId).contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(request));
    }

    private MvcResult concurrentEdit(Account account, long eventId, Map<String, Object> request,
                                     CountDownLatch ready, CountDownLatch start) throws Exception {
        ready.countDown();
        if (!start.await(10, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Concurrent event replacement did not start in time");
        }
        return mockMvc.perform(mutation("edit", eventId, request)
                .header(HttpHeaders.AUTHORIZATION, account.authorization())).andReturn();
    }

    private JsonNode concurrentCancel(Account account, long eventId, CountDownLatch ready, CountDownLatch start)
            throws Exception {
        ready.countDown();
        if (!start.await(10, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Concurrent event cancellation did not start in time");
        }
        return response(cancel(account, eventId, 200));
    }

    private JsonNode moderationQueue(Account administrator) throws Exception {
        return response(mockMvc.perform(get("/api/admin/events")
                        .header(HttpHeaders.AUTHORIZATION, administrator.authorization()))
                .andExpect(status().isOk()).andReturn());
    }

    private JsonNode read(Account account, long eventId) throws Exception {
        return response(mockMvc.perform(get("/api/events/" + eventId)
                        .header(HttpHeaders.AUTHORIZATION, account.authorization()))
                .andExpect(status().isOk()).andReturn());
    }

    private void setStatus(long eventId, String status) {
        String rejectionReason = status.equals("REJECTED") ? "The venue details need clarification." : null;
        jdbcTemplate.update("UPDATE events SET status = ?, rejection_reason = ? WHERE id = ?",
                status, rejectionReason, eventId);
    }

    private void setEnded(long eventId) {
        jdbcTemplate.update("""
                UPDATE events SET starts_at = CURRENT_TIMESTAMP - INTERVAL '2 days',
                    ends_at = CURRENT_TIMESTAMP - INTERVAL '1 day' WHERE id = ?
                """, eventId);
    }

    private void ageUpdateTimestamp(long eventId) {
        jdbcTemplate.update("UPDATE events SET updated_at = TIMESTAMPTZ '2000-01-01 00:00:00+00' WHERE id = ?", eventId);
    }

    private void assertPrivateResponse(MvcResult result) throws Exception {
        assertThat(result.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        assertThat(result.getResponse().getHeader(HttpHeaders.PRAGMA)).isEqualTo("no-cache");
        assertThat(result.getResponse().getContentAsString()).doesNotContain(
                "@example.com", "passwordHash", "password_hash", "accessToken", "refreshToken");
    }

    private List<Long> ids(JsonNode values) {
        List<Long> result = new ArrayList<>();
        for (JsonNode value : values) {
            result.add(value.asLong());
        }
        return result;
    }

    private long categoryId(String code) {
        return jdbcTemplate.queryForObject("SELECT id FROM categories WHERE code = ?", Long.class, code);
    }

    private long tagId(String code) {
        return jdbcTemplate.queryForObject("SELECT id FROM tags WHERE code = ?", Long.class, code);
    }

    private JsonNode response(MvcResult result) throws Exception {
        return jsonMapper.readTree(result.getResponse().getContentAsByteArray());
    }

    private static Stream<Arguments> editTransitions() {
        return Stream.of(Arguments.of("PENDING", "PENDING"), Arguments.of("APPROVED", "PENDING"),
                Arguments.of("REJECTED", "REJECTED"));
    }

    private static Stream<Arguments> invalidEdits() {
        return Stream.of(
                Arguments.of("title", "  \t\n "),
                Arguments.of("tagIds", List.of()),
                Arguments.of("priceUah", new BigDecimal("10.001")),
                Arguments.of("startsAt", "2026-12-15T18:00:00"),
                Arguments.of("startsAt", "2000-01-01T00:00:00Z"),
                Arguments.of("endsAt", "2000-01-01T01:00:00Z"),
                Arguments.of("latitude", new BigDecimal("49.0")));
    }

    private record Account(long id, String email, String password, String authorization) {
    }
}
