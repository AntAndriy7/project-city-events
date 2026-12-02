package com.cityevents;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@ActiveProfiles("test")
@AutoConfigureMockMvc
@SpringBootTest(useMainMethod = SpringBootTest.UseMainMethod.ALWAYS, properties =
        "spring.jpa.properties.hibernate.query.fail_on_pagination_over_collection_fetch=true")
class OwnEventsIntegrationIT {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7")
            .withDatabaseName("city_events_own_events_test")
            .withUsername("city_events_own_events_test")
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
    void returnsOwnEventThroughTheCreationLocationAndListsOnlyTheJwtOwnersEvents() throws Exception {
        Account owner = register("own-events@example.com");
        Account other = register("foreign-events@example.com");
        MvcResult creation = create(owner, "Own meetup");
        JsonNode created = response(creation);
        long eventId = created.path("id").asLong();
        create(other, "Foreign meetup");

        String location = creation.getResponse().getHeader(HttpHeaders.LOCATION);
        assertThat(location).isEqualTo("/api/events/" + eventId);
        MvcResult detail = read(owner, location, 200);
        assertThat(response(detail)).isEqualTo(created);
        assertPrivateResponse(detail);

        MvcResult listing = read(owner, "/api/events/my?organizerId=" + other.id(), 200);
        JsonNode page = response(listing);
        assertThat(eventIds(page)).containsExactly(eventId);
        assertThat(page.path("content").get(0)).isEqualTo(created);
        assertThat(page.path("page").asInt()).isZero();
        assertThat(page.path("size").asInt()).isEqualTo(20);
        assertThat(page.path("totalElements").asLong()).isEqualTo(1);
        assertThat(page.path("totalPages").asInt()).isEqualTo(1);
        assertThat(ids(created.path("categoryIds")))
                .containsExactlyInAnyOrder(categoryId("it"), categoryId("education")).isSorted();
        assertThat(ids(created.path("tagIds")))
                .containsExactlyInAnyOrder(tagId("java"), tagId("artificial-intelligence")).isSorted();
        assertPrivateResponse(listing);
    }

    @Test
    void preservesAllOwnModerationStatesCancelledAndPastEvents() throws Exception {
        Account owner = register("event-history@example.com");
        long pendingId = createdId(owner, "Pending event");
        long approvedId = createdId(owner, "Approved event");
        long rejectedId = createdId(owner, "Rejected event");
        long cancelledId = createdId(owner, "Cancelled event");
        long pastId = createdId(owner, "Past event");
        jdbcTemplate.update("UPDATE events SET status = 'APPROVED' WHERE id = ?", approvedId);
        jdbcTemplate.update("UPDATE events SET status = 'REJECTED', rejection_reason = ? WHERE id = ?",
                "The venue details need clarification.", rejectedId);
        jdbcTemplate.update("""
                UPDATE events SET status = 'APPROVED', cancelled_at = CURRENT_TIMESTAMP WHERE id = ?
                """, cancelledId);
        jdbcTemplate.update("""
                UPDATE events SET starts_at = CURRENT_TIMESTAMP - INTERVAL '2 days',
                    ends_at = CURRENT_TIMESTAMP - INTERVAL '1 day' WHERE id = ?
                """, pastId);

        JsonNode page = response(read(owner, "/api/events/my", 200));

        assertThat(eventIds(page)).containsExactlyInAnyOrder(pendingId, approvedId, rejectedId, cancelledId, pastId);
        assertThat(page.path("totalElements").asLong()).isEqualTo(5);
        assertThat(response(read(owner, "/api/events/" + rejectedId, 200)).path("status").asText())
                .isEqualTo("REJECTED");
        assertThat(response(read(owner, "/api/events/" + cancelledId, 200)).path("cancelledAt").isNull())
                .isFalse();
        assertThat(Instant.parse(response(read(owner, "/api/events/" + pastId, 200)).path("endsAt").asText()))
                .isBefore(clock.instant());
    }

    @Test
    void paginatesWithoutDuplicatingEventsWithMultipleCatalogLinksAndUsesStableCreationOrder() throws Exception {
        Account owner = register("paged-events@example.com");
        Account other = register("paged-foreign@example.com");
        long oldestId = createdId(owner, "Oldest event");
        long tiedLowerId = createdId(owner, "Older ID at equal creation time");
        long tiedHigherId = createdId(owner, "Newer ID at equal creation time");
        create(other, "Excluded foreign event");
        jdbcTemplate.update("UPDATE events SET created_at = TIMESTAMPTZ '2020-01-01 00:00:00+00' WHERE id = ?",
                oldestId);
        jdbcTemplate.update("""
                UPDATE events SET created_at = TIMESTAMPTZ '2021-01-01 00:00:00+00' WHERE id IN (?, ?)
                """, tiedLowerId, tiedHigherId);

        JsonNode firstPage = response(read(owner, "/api/events/my?page=0&size=2", 200));
        JsonNode lastPage = response(read(owner, "/api/events/my?page=1&size=2", 200));
        JsonNode beyondLastPage = response(read(owner, "/api/events/my?page=2&size=2", 200));

        assertThat(eventIds(firstPage)).containsExactly(tiedHigherId, tiedLowerId);
        assertThat(firstPage.path("totalElements").asLong()).isEqualTo(3);
        assertThat(firstPage.path("totalPages").asInt()).isEqualTo(2);
        assertThat(firstPage.path("size").asInt()).isEqualTo(2);
        assertThat(eventIds(lastPage)).containsExactly(oldestId);
        assertThat(lastPage.path("page").asInt()).isEqualTo(1);
        assertThat(lastPage.path("totalElements").asLong()).isEqualTo(3);
        assertThat(lastPage.path("totalPages").asInt()).isEqualTo(2);
        assertThat(eventIds(beyondLastPage)).isEmpty();
        assertThat(beyondLastPage.path("page").asInt()).isEqualTo(2);
        assertThat(beyondLastPage.path("totalElements").asLong()).isEqualTo(3);
        assertThat(beyondLastPage.path("totalPages").asInt()).isEqualTo(2);
    }

    @Test
    void returnsAnEmptyPageForAnOwnerWithoutEvents() throws Exception {
        Account owner = register("no-own-events@example.com");

        JsonNode page = response(read(owner, "/api/events/my", 200));

        assertThat(eventIds(page)).isEmpty();
        assertThat(page.path("page").asInt()).isZero();
        assertThat(page.path("size").asInt()).isEqualTo(20);
        assertThat(page.path("totalElements").asLong()).isZero();
        assertThat(page.path("totalPages").asInt()).isZero();
    }

    @Test
    void hidesForeignEventsUsingTheSameNotFoundResponseAsMissingEventsEvenForAnAdministrator() throws Exception {
        Account owner = register("private-event-owner@example.com");
        Account outsider = register("private-event-outsider@example.com");
        long eventId = createdId(owner, "Private ownership");
        JsonNode missing = response(read(outsider, "/api/events/" + Long.MAX_VALUE, 404));
        JsonNode foreignPending = response(read(outsider, "/api/events/" + eventId, 404));
        assertThat(foreignPending.path("detail").asText()).isEqualTo("Event not found.");
        assertThat(foreignPending.path("detail")).isEqualTo(missing.path("detail"));

        jdbcTemplate.update("UPDATE events SET status = 'APPROVED' WHERE id = ?", eventId);
        JsonNode foreignApproved = response(read(outsider, "/api/events/" + eventId, 404));
        assertThat(foreignApproved.path("detail")).isEqualTo(missing.path("detail"));
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", outsider.id());
        Account administrator = login(outsider);
        JsonNode foreignForAdmin = response(read(administrator, "/api/events/" + eventId, 404));
        assertThat(foreignForAdmin.path("detail")).isEqualTo(missing.path("detail"));
        assertThat(eventIds(response(read(administrator, "/api/events/my", 200)))).isEmpty();
    }

    @ParameterizedTest
    @MethodSource("invalidPagination")
    void rejectsInvalidPagination(String query) throws Exception {
        Account owner = register("invalid-page@example.com");

        read(owner, "/api/events/my?" + query, 400);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "not-an-id", "9223372036854775808"})
    void rejectsInvalidEventIds(String eventId) throws Exception {
        Account owner = register("invalid-event-id@example.com");

        read(owner, "/api/events/" + eventId, 400);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/events/my", "/api/events/1"})
    void requiresAValidAccessTokenForBothReadRoutes(String path) throws Exception {
        mockMvc.perform(get(path)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, "Bearer invalid-access-token"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsTokensForADeletedUserOnBothReadRoutes() throws Exception {
        Account deleted = register("deleted-event-reader@example.com");
        jdbcTemplate.update("DELETE FROM users WHERE id = ?", deleted.id());

        read(deleted, "/api/events/my", 401);
        read(deleted, "/api/events/1", 401);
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

    private MvcResult create(Account owner, String title) throws Exception {
        Instant start = clock.instant().plus(Duration.ofDays(1)).truncatedTo(ChronoUnit.MICROS);
        Map<String, Object> request = Map.ofEntries(
                Map.entry("title", title),
                Map.entry("description", "A local event for Java developers."),
                Map.entry("startsAt", start.toString()),
                Map.entry("endsAt", start.plusSeconds(7200).toString()),
                Map.entry("venueName", "Kyiv coworking space"),
                Map.entry("address", "Khreshchatyk Street, 1"),
                Map.entry("latitude", new BigDecimal("50.4501")),
                Map.entry("longitude", new BigDecimal("30.5234")),
                Map.entry("priceUah", new BigDecimal("100.00")),
                Map.entry("categoryIds", List.of(categoryId("it"), categoryId("education"))),
                Map.entry("tagIds", List.of(tagId("java"), tagId("artificial-intelligence"))));
        return mockMvc.perform(post("/api/events").header(HttpHeaders.AUTHORIZATION, owner.authorization())
                        .contentType(MediaType.APPLICATION_JSON).content(jsonMapper.writeValueAsString(request)))
                .andExpect(status().isCreated()).andReturn();
    }

    private long createdId(Account owner, String title) throws Exception {
        return response(create(owner, title)).path("id").asLong();
    }

    private MvcResult read(Account owner, String path, int expectedStatus) throws Exception {
        MvcResult result = mockMvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, owner.authorization()))
                .andExpect(status().is(expectedStatus)).andReturn();
        if (expectedStatus >= 400) {
            assertThat(result.getResponse().getContentType()).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        }
        return result;
    }

    private void assertPrivateResponse(MvcResult result) throws Exception {
        assertThat(result.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        assertThat(result.getResponse().getHeader(HttpHeaders.PRAGMA)).isEqualTo("no-cache");
        assertThat(result.getResponse().getContentAsString()).doesNotContain(
                "@example.com", "passwordHash", "password_hash", "accessToken", "refreshToken");
    }

    private List<Long> eventIds(JsonNode page) {
        List<Long> result = new ArrayList<>();
        for (JsonNode event : page.path("content")) {
            result.add(event.path("id").asLong());
        }
        return result;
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

    private static Stream<Arguments> invalidPagination() {
        return Stream.of(
                Arguments.of("page=-1"),
                Arguments.of("size=0"),
                Arguments.of("size=101"),
                Arguments.of("page=2147483647&size=100"),
                Arguments.of("page=2147483648"),
                Arguments.of("page=invalid"),
                Arguments.of("size=1.5"));
    }

    private record Account(long id, String email, String password, String authorization) {
    }
}
