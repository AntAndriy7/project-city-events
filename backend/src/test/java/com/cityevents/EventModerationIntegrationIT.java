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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@ActiveProfiles("test")
@AutoConfigureMockMvc
@SpringBootTest(useMainMethod = SpringBootTest.UseMainMethod.ALWAYS, properties =
        "spring.jpa.properties.hibernate.query.fail_on_pagination_over_collection_fetch=true")
class EventModerationIntegrationIT {

    private static final String ADMIN_EVENTS = "/api/admin/events";
    private static final String REJECTION_REASON = "Уточніть місце проведення.";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7")
            .withDatabaseName("city_events_moderation_test")
            .withUsername("city_events_moderation_test")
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
    void clearEventsAndAccounts() {
        jdbcTemplate.update("DELETE FROM events");
        jdbcTemplate.update("DELETE FROM refresh_tokens");
        jdbcTemplate.update("DELETE FROM refresh_sessions");
        jdbcTemplate.update("DELETE FROM users");
    }

    @Test
    void paginatesFutureUncancelledPendingEventsByUpdateTimeAndId() throws Exception {
        Account admin = registerAdmin("queue-admin@example.com");
        Account owner = register("queue-owner@example.com");
        Account other = register("queue-other@example.com");
        Map<String, Object> details = eventDetails("Event under review");
        long tiedLower = create(owner, details).path("id").asLong();
        long tiedHigher = create(other, details).path("id").asLong();
        long oldestUpdate = create(owner, details).path("id").asLong();
        long approved = create(owner, details).path("id").asLong();
        long rejected = create(owner, details).path("id").asLong();
        long cancelled = create(owner, details).path("id").asLong();
        long started = create(owner, details).path("id").asLong();
        jdbcTemplate.update("UPDATE events SET updated_at = TIMESTAMPTZ '2025-01-01 00:00:00Z' WHERE id = ?",
                oldestUpdate);
        jdbcTemplate.update("UPDATE events SET updated_at = TIMESTAMPTZ '2025-01-02 00:00:00Z' WHERE id IN (?, ?)",
                tiedLower, tiedHigher);
        jdbcTemplate.update("UPDATE events SET status = 'APPROVED' WHERE id = ?", approved);
        jdbcTemplate.update("UPDATE events SET status = 'REJECTED', rejection_reason = ? WHERE id = ?",
                REJECTION_REASON, rejected);
        jdbcTemplate.update("UPDATE events SET cancelled_at = CURRENT_TIMESTAMP WHERE id = ?", cancelled);
        jdbcTemplate.update("""
                UPDATE events
                SET starts_at = CURRENT_TIMESTAMP - INTERVAL '1 hour',
                    ends_at = CURRENT_TIMESTAMP + INTERVAL '1 hour'
                WHERE id = ?
                """, started);

        MvcResult firstResult = perform(admin, get(ADMIN_EVENTS).param("page", "0").param("size", "2"), 200);
        JsonNode first = response(firstResult);
        JsonNode second = response(perform(admin, get(ADMIN_EVENTS).param("page", "1").param("size", "2"), 200));
        JsonNode beyondLast = response(perform(admin, get(ADMIN_EVENTS).param("page", "2").param("size", "2"), 200));

        assertThat(firstResult.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        assertThat(firstResult.getResponse().getContentAsString()).doesNotContain("@example.com", "passwordHash");
        assertThat(eventIds(first)).containsExactly(oldestUpdate, tiedLower);
        assertThat(first.path("totalElements").asLong()).isEqualTo(3);
        assertThat(first.path("totalPages").asInt()).isEqualTo(2);
        JsonNode oldest = first.path("content").get(0);
        assertThat(oldest.path("version").isIntegralNumber()).isTrue();
        assertThat(oldest.path("version").asLong()).isZero();
        assertThat(oldest.path("categoryIds").size()).isEqualTo(2);
        assertThat(oldest.path("tagIds").size()).isEqualTo(2);
        assertThat(eventIds(second)).containsExactly(tiedHigher);
        assertThat(second.path("page").asInt()).isEqualTo(1);
        assertThat(eventIds(beyondLast)).isEmpty();
        assertThat(beyondLast.path("totalElements").asLong()).isEqualTo(3);

        perform(admin, get(ADMIN_EVENTS).param("page", "-1"), 400);
        perform(admin, get(ADMIN_EVENTS).param("size", "101"), 400);
        perform(admin, decision(cancelled, "reject", Map.of("expectedVersion", 0, "reason", REJECTION_REASON)), 409);
        perform(admin, decision(started, "approve", Map.of("expectedVersion", 0)), 409);
        perform(admin, decision(approved, "reject", Map.of("expectedVersion", 0, "reason", REJECTION_REASON)), 409);
        perform(admin, decision(rejected, "approve", Map.of("expectedVersion", 0)), 409);
        perform(admin, decision(Long.MAX_VALUE, "approve", Map.of("expectedVersion", 0)), 404);
    }

    @Test
    void requiresBothAnAdminTokenAndTheCurrentAdminRole() throws Exception {
        Account owner = register("protected-moderation-owner@example.com");
        Account admin = registerAdmin("protected-moderation-admin@example.com");
        long eventId = create(owner, eventDetails("Protected moderation")).path("id").asLong();
        Map<String, Object> approval = Map.of("expectedVersion", 0);
        Map<String, Object> rejection = Map.of("expectedVersion", 0, "reason", REJECTION_REASON);

        mockMvc.perform(get(ADMIN_EVENTS)).andExpect(status().isUnauthorized());
        mockMvc.perform(decision(eventId, "approve", approval)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer invalid-token"))
                .andExpect(status().isUnauthorized());
        perform(owner, get(ADMIN_EVENTS), 403);
        perform(owner, decision(eventId, "approve", approval), 403);
        perform(owner, decision(eventId, "reject", rejection), 403);
        perform(admin, get("/api/events/" + eventId), 404);
        mockMvc.perform(get("/api/categories")).andExpect(status().isOk());

        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", owner.id());
        perform(owner, get(ADMIN_EVENTS), 403);
        jdbcTemplate.update("UPDATE users SET role = 'USER' WHERE id = ?", admin.id());
        perform(admin, get(ADMIN_EVENTS), 403);
        perform(admin, decision(eventId, "approve", approval), 403);
        perform(admin, decision(eventId, "reject", rejection), 403);

        jdbcTemplate.update("DELETE FROM users WHERE id = ?", admin.id());
        perform(admin, get(ADMIN_EVENTS), 401);
        perform(admin, decision(eventId, "reject", rejection), 401);
        assertThat(readOwn(owner, eventId).path("status").asText()).isEqualTo("PENDING");
    }

    @Test
    void preservesTheReasonOnOwnerEditsAndClearsItWhenTheOwnerResubmits() throws Exception {
        Account admin = registerAdmin("moderation-admin@example.com");
        Account owner = register("moderated-owner@example.com");
        Map<String, Object> details = eventDetails("Review these details");
        JsonNode created = create(owner, details);
        long eventId = created.path("id").asLong();
        long initialVersion = created.path("version").asLong();
        assertThat(initialVersion).isZero();
        assertThat(created.path("rejectionReason").isNull()).isTrue();

        JsonNode rejected = response(perform(admin, decision(eventId, "reject", Map.of(
                "expectedVersion", initialVersion, "reason", "  " + REJECTION_REASON + "\n")), 200));
        assertThat(rejected.path("status").asText()).isEqualTo("REJECTED");
        assertThat(rejected.path("rejectionReason").asText()).isEqualTo(REJECTION_REASON);
        assertThat(rejected.path("version").asLong()).isGreaterThan(initialVersion);
        assertThat(readOwn(owner, eventId)).isEqualTo(rejected);
        assertThat(eventIds(response(perform(admin, get(ADMIN_EVENTS), 200)))).isEmpty();

        details.put("title", "Updated event");
        details.put("status", "APPROVED");
        details.put("rejectionReason", "Replaced by organizer");
        JsonNode edited = response(perform(owner, json(put("/api/events/" + eventId), details), 200));
        assertThat(edited.path("status").asText()).isEqualTo("REJECTED");
        assertThat(edited.path("rejectionReason").asText()).isEqualTo(REJECTION_REASON);
        assertThat(edited.path("title").asText()).isEqualTo("Updated event");

        JsonNode resubmitted = response(perform(owner, post("/api/events/" + eventId + "/resubmit"), 200));
        assertThat(resubmitted.path("status").asText()).isEqualTo("PENDING");
        assertThat(resubmitted.path("rejectionReason").isNull()).isTrue();
        assertThat(resubmitted.path("version").asLong()).isGreaterThan(edited.path("version").asLong());
        assertThat(eventIds(response(perform(admin, get(ADMIN_EVENTS), 200)))).containsExactly(eventId);

        JsonNode approved = response(perform(admin, decision(eventId, "approve",
                Map.of("expectedVersion", resubmitted.path("version").asLong())), 200));
        assertThat(approved.path("status").asText()).isEqualTo("APPROVED");
        assertThat(approved.path("organizerId").asLong()).isEqualTo(owner.id());
        assertThat(approved.path("rejectionReason").isNull()).isTrue();
        assertThat(approved.path("version").asLong()).isGreaterThan(resubmitted.path("version").asLong());
        assertThat(readOwn(owner, eventId)).isEqualTo(approved);
        assertThat(eventIds(response(perform(admin, get(ADMIN_EVENTS), 200)))).isEmpty();

        JsonNode reopened = response(perform(owner, json(put("/api/events/" + eventId), details), 200));
        assertThat(reopened.path("status").asText()).isEqualTo("PENDING");
        assertThat(reopened.path("rejectionReason").isNull()).isTrue();
        assertThat(eventIds(response(perform(admin, get(ADMIN_EVENTS), 200)))).containsExactly(eventId);
    }

    @Test
    void refusesToDecideOnAVersionThatPredatesACatalogOnlyEdit() throws Exception {
        Account owner = register("stale-review-owner@example.com");
        Account admin = registerAdmin("stale-review-admin@example.com");
        Map<String, Object> details = eventDetails("Original catalogue");
        long eventId = create(owner, details).path("id").asLong();
        JsonNode viewed = response(perform(admin, get(ADMIN_EVENTS), 200)).path("content").get(0);
        details.put("tagIds", List.of(tagId("flutter")));
        JsonNode edited = response(perform(owner, json(put("/api/events/" + eventId), details), 200));
        long oldVersion = viewed.path("version").asLong();
        long updatedVersion = edited.path("version").asLong();
        assertThat(updatedVersion).isGreaterThan(oldVersion);

        perform(admin, decision(eventId, "approve", Map.of("expectedVersion", oldVersion)), 409);
        perform(admin, decision(eventId, "reject", Map.of(
                "expectedVersion", oldVersion, "reason", REJECTION_REASON)), 409);
        assertThat(readOwn(owner, eventId)).isEqualTo(edited);

        perform(admin, decision(eventId, "approve", Map.of("expectedVersion", updatedVersion)), 200);
        assertThat(readOwn(owner, eventId).path("status").asText()).isEqualTo("APPROVED");
    }

    @Test
    void validatesDecisionPayloadsBeforeChangingTheEvent() throws Exception {
        Account owner = register("validate-moderation-owner@example.com");
        Account admin = registerAdmin("validate-moderation-admin@example.com");
        JsonNode created = create(owner, eventDetails("Unchanged on errors"));
        long eventId = created.path("id").asLong();
        long version = created.path("version").asLong();

        perform(admin, decision(eventId, "approve", Map.of()), 400);
        perform(admin, decision(eventId, "approve", Map.of("expectedVersion", -1)), 400);
        perform(admin, decision(eventId, "approve", Map.of("expectedVersion", new BigDecimal("0.5"))), 400);
        perform(admin, decision(eventId, "reject", Map.of("reason", REJECTION_REASON)), 400);
        perform(admin, decision(eventId, "reject", Map.of("expectedVersion", version)), 400);
        for (String reason : List.of("", "\u2003\u00A0", "Invalid\0reason", "a".repeat(1001))) {
            perform(admin, decision(eventId, "reject", Map.of("expectedVersion", version, "reason", reason)), 400);
        }

        assertThat(readOwn(owner, eventId)).isEqualTo(created);
    }

    @Test
    void preventsStatusAndRejectionReasonFromDisagreeingInTheDatabase() throws Exception {
        Account owner = register("moderation-constraint-owner@example.com");
        long eventId = create(owner, eventDetails("Checked by the database")).path("id").asLong();

        assertThatThrownBy(() -> jdbcTemplate.update("UPDATE events SET status = 'REJECTED' WHERE id = ?", eventId))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbcTemplate.update("UPDATE events SET rejection_reason = ? WHERE id = ?",
                REJECTION_REASON, eventId)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void commitsOnlyOneOfTwoConcurrentDecisionsOnTheSameVersion() throws Exception {
        Account owner = register("competing-decisions-owner@example.com");
        Account firstAdmin = registerAdmin("first-admin@example.com");
        Account secondAdmin = registerAdmin("second-admin@example.com");
        JsonNode created = create(owner, eventDetails("One moderation decision"));
        long eventId = created.path("id").asLong();
        long version = created.path("version").asLong();
        MockHttpServletRequestBuilder approve = decision(eventId, "approve", Map.of("expectedVersion", version));
        MockHttpServletRequestBuilder reject = decision(eventId, "reject",
                Map.of("expectedVersion", version, "reason", REJECTION_REASON));
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        MvcResult first;
        MvcResult second;
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<MvcResult> approval = executor.submit(() -> concurrentDecision(firstAdmin, approve, ready, start));
            Future<MvcResult> rejection = executor.submit(() -> concurrentDecision(secondAdmin, reject, ready, start));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            first = approval.get(20, TimeUnit.SECONDS);
            second = rejection.get(20, TimeUnit.SECONDS);
        }

        int firstStatus = first.getResponse().getStatus();
        int secondStatus = second.getResponse().getStatus();
        assertThat(List.of(firstStatus, secondStatus)).containsExactlyInAnyOrder(200, 409);
        JsonNode winner = response(firstStatus == 200 ? first : second);
        assertThat(winner.path("status").asText()).isEqualTo(firstStatus == 200 ? "APPROVED" : "REJECTED");
        assertThat(readOwn(owner, eventId)).isEqualTo(winner);
    }

    private MvcResult concurrentDecision(Account account, MockHttpServletRequestBuilder request,
                                         CountDownLatch ready, CountDownLatch start) throws Exception {
        ready.countDown();
        if (!start.await(10, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Concurrent moderation did not start in time");
        }
        return mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, account.authorization())).andReturn();
    }

    private Account register(String email) throws Exception {
        String password = UUID.randomUUID().toString();
        Map<String, Object> credentials = Map.of("email", email, "password", password, "displayName", "Event user");
        MvcResult result = mockMvc.perform(json(post("/api/auth/register"), credentials))
                .andExpect(status().isCreated()).andReturn();
        JsonNode body = response(result);
        return new Account(body.path("user").path("id").asLong(), email, password,
                "Bearer " + body.path("accessToken").asText());
    }

    private Account registerAdmin(String email) throws Exception {
        Account user = register(email);
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", user.id());
        MvcResult result = mockMvc.perform(json(post("/api/auth/login"),
                        Map.of("email", user.email(), "password", user.password())))
                .andExpect(status().isOk()).andReturn();
        JsonNode body = response(result);
        assertThat(body.path("user").path("role").asText()).isEqualTo("ADMIN");
        return new Account(user.id(), user.email(), user.password(), "Bearer " + body.path("accessToken").asText());
    }

    private Map<String, Object> eventDetails(String title) {
        Instant startsAt = clock.instant().plus(Duration.ofDays(1)).truncatedTo(ChronoUnit.MICROS);
        return new HashMap<>(Map.ofEntries(
                Map.entry("title", title),
                Map.entry("description", "Description for moderation."),
                Map.entry("startsAt", startsAt.toString()),
                Map.entry("endsAt", startsAt.plusSeconds(3600).toString()),
                Map.entry("venueName", "Kyiv coworking space"),
                Map.entry("address", "Khreshchatyk Street, 1"),
                Map.entry("latitude", new BigDecimal("50.4501")),
                Map.entry("longitude", new BigDecimal("30.5234")),
                Map.entry("priceUah", new BigDecimal("100.00")),
                Map.entry("categoryIds", List.of(categoryId("it"), categoryId("education"))),
                Map.entry("tagIds", List.of(tagId("java"), tagId("artificial-intelligence")))));
    }

    private long categoryId(String code) {
        return jdbcTemplate.queryForObject("SELECT id FROM categories WHERE code = ?", Long.class, code);
    }

    private long tagId(String code) {
        return jdbcTemplate.queryForObject("SELECT id FROM tags WHERE code = ?", Long.class, code);
    }

    private List<Long> eventIds(JsonNode page) {
        List<Long> ids = new ArrayList<>();
        for (JsonNode event : page.path("content")) {
            ids.add(event.path("id").asLong());
        }
        return ids;
    }

    private JsonNode create(Account account, Map<String, Object> details) throws Exception {
        return response(perform(account, json(post("/api/events"), details), 201));
    }

    private JsonNode readOwn(Account account, long eventId) throws Exception {
        return response(perform(account, get("/api/events/" + eventId), 200));
    }

    private MockHttpServletRequestBuilder decision(long eventId, String action, Map<String, Object> body)
            throws Exception {
        return json(post(ADMIN_EVENTS + "/" + eventId + "/" + action), body);
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, Map<String, Object> body)
            throws Exception {
        return request.contentType(MediaType.APPLICATION_JSON).content(jsonMapper.writeValueAsString(body));
    }

    private MvcResult perform(Account account, MockHttpServletRequestBuilder request, int expectedStatus)
            throws Exception {
        return mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, account.authorization()))
                .andExpect(status().is(expectedStatus)).andReturn();
    }

    private JsonNode response(MvcResult result) throws Exception {
        return jsonMapper.readTree(result.getResponse().getContentAsByteArray());
    }

    private record Account(long id, String email, String password, String authorization) {
    }
}
