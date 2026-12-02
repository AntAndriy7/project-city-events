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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
@SpringBootTest(useMainMethod = SpringBootTest.UseMainMethod.ALWAYS, properties =
        "spring.jpa.properties.hibernate.query.fail_on_pagination_over_collection_fetch=true")
class PublicEventsIntegrationIT {

    private static final String EVENTS = "/api/events";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7")
            .withDatabaseName("city_events_public_test")
            .withUsername("city_events_public_test")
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
    void exposesOnlyApprovedUncancelledEventsAndTheirPublicFields() throws Exception {
        Account owner = register("public-event-owner@example.com");
        long approved = create(owner, eventDetails("Public meetup")).path("id").asLong();
        long pending = create(owner, eventDetails("Pending meetup")).path("id").asLong();
        long rejected = create(owner, eventDetails("Rejected meetup")).path("id").asLong();
        long cancelled = create(owner, eventDetails("Cancelled meetup")).path("id").asLong();

        jdbcTemplate.update("UPDATE events SET status = 'APPROVED' WHERE id = ?", approved);
        jdbcTemplate.update("UPDATE events SET status = 'REJECTED', rejection_reason = ? WHERE id = ?",
                "Private rejection reason", rejected);
        jdbcTemplate.update("UPDATE events SET status = 'APPROVED', cancelled_at = CURRENT_TIMESTAMP WHERE id = ?",
                cancelled);

        MvcResult result = mockMvc.perform(get(EVENTS)).andExpect(status().isOk()).andReturn();
        JsonNode page = response(result);
        assertThat(result.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        assertThat(result.getResponse().getHeader(HttpHeaders.PRAGMA)).isEqualTo("no-cache");
        assertThat(eventIds(page)).containsExactly(approved);
        assertThat(page.path("page").asInt()).isZero();
        assertThat(page.path("size").asInt()).isEqualTo(20);
        assertThat(page.path("totalElements").asLong()).isEqualTo(1);
        assertThat(page.path("totalPages").asInt()).isEqualTo(1);

        JsonNode event = page.path("content").get(0);
        assertThat(event.path("title").asText()).isEqualTo("Public meetup");
        assertThat(event.path("description").asText()).isEqualTo("A Kyiv community event.");
        assertThat(event.path("organizerName").asText()).isEqualTo("Event organizer");
        assertThat(event.path("venueName").asText()).isEqualTo("Kyiv coworking space");
        assertThat(event.path("address").asText()).isEqualTo("Khreshchatyk Street, 1");
        assertThat(event.path("cityCode").asText()).isEqualTo("KYIV");
        assertThat(event.path("participantLimit").asInt()).isEqualTo(30);
        assertThat(event.path("categoryIds").size()).isEqualTo(2);
        assertThat(event.path("tagIds").size()).isEqualTo(2);
        for (String privateField : List.of("organizerId", "email", "passwordHash", "rejectionReason", "version",
                "status", "cancelledAt", "createdAt", "updatedAt")) {
            assertThat(event.has(privateField)).as("Public response field %s", privateField).isFalse();
        }
        assertThat(result.getResponse().getContentAsString())
                .doesNotContain("public-event-owner@example.com", "Private rejection reason");

        MvcResult detail = mockMvc.perform(get(EVENTS + "/{eventId}/public", approved))
                .andExpect(status().isOk()).andReturn();
        assertThat(detail.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        assertThat(detail.getResponse().getHeader(HttpHeaders.PRAGMA)).isEqualTo("no-cache");
        assertThat(response(detail)).isEqualTo(event);
        mockMvc.perform(get(EVENTS + "/{eventId}", approved)).andExpect(status().isUnauthorized());

        for (long hiddenId : List.of(pending, rejected, cancelled, Long.MAX_VALUE)) {
            assertPublicEventNotFound(hiddenId);
        }
    }

    @Test
    void paginatesByStartTimeAndIdWithoutDuplicatingEventsWithMultipleCatalogLinks() throws Exception {
        Account owner = register("public-page-owner@example.com");
        Map<String, Object> upcoming = eventDetails("Upcoming event");
        long firstUpcoming = create(owner, upcoming).path("id").asLong();
        long secondUpcoming = create(owner, upcoming).path("id").asLong();
        long past = create(owner, eventDetails("Past event")).path("id").asLong();
        jdbcTemplate.update("UPDATE events SET status = 'APPROVED' WHERE id IN (?, ?, ?)",
                firstUpcoming, secondUpcoming, past);
        jdbcTemplate.update("""
                UPDATE events SET starts_at = CURRENT_TIMESTAMP - INTERVAL '2 days',
                    ends_at = CURRENT_TIMESTAMP - INTERVAL '1 day' WHERE id = ?
                """, past);

        JsonNode firstPage = readPage(0, 2);
        JsonNode lastPage = readPage(1, 2);
        JsonNode beyondLastPage = readPage(2, 2);

        assertThat(eventIds(firstPage)).containsExactly(past, firstUpcoming);
        assertThat(Instant.parse(firstPage.path("content").get(0).path("endsAt").asText()))
                .isBefore(clock.instant());
        assertThat(readPublicEvent(past)).isEqualTo(firstPage.path("content").get(0));
        assertThat(firstPage.path("totalElements").asLong()).isEqualTo(3);
        assertThat(firstPage.path("totalPages").asInt()).isEqualTo(2);
        assertThat(eventIds(lastPage)).containsExactly(secondUpcoming);
        assertThat(lastPage.path("page").asInt()).isEqualTo(1);
        assertThat(lastPage.path("size").asInt()).isEqualTo(2);
        assertThat(lastPage.path("totalElements").asLong()).isEqualTo(3);
        assertThat(eventIds(beyondLastPage)).isEmpty();
        assertThat(beyondLastPage.path("totalPages").asInt()).isEqualTo(2);
    }

    @Test
    void validatesPaginationAndKeepsOwnerRoutesPrivate() throws Exception {
        mockMvc.perform(get(EVENTS).param("page", "-1")).andExpect(status().isBadRequest());
        mockMvc.perform(get(EVENTS).param("size", "0")).andExpect(status().isBadRequest());
        mockMvc.perform(get(EVENTS).param("size", "101")).andExpect(status().isBadRequest());
        mockMvc.perform(get(EVENTS).param("page", "2147483647").param("size", "2"))
                .andExpect(status().isBadRequest());
        for (String invalidId : List.of("0", "-1", "not-an-id", "9223372036854775808")) {
            mockMvc.perform(get(EVENTS + "/{eventId}/public", invalidId)).andExpect(status().isBadRequest());
        }
        mockMvc.perform(get(EVENTS + "/my")).andExpect(status().isUnauthorized());
        mockMvc.perform(get(EVENTS + "/1")).andExpect(status().isUnauthorized());
        mockMvc.perform(post(EVENTS)).andExpect(status().isUnauthorized());
        mockMvc.perform(put(EVENTS + "/1")).andExpect(status().isUnauthorized());
        mockMvc.perform(post(EVENTS + "/1/public")).andExpect(status().isUnauthorized());
        mockMvc.perform(post(EVENTS + "/1/resubmit")).andExpect(status().isUnauthorized());
    }

    @Test
    void removesAnEditedApprovedEventUntilAnAdministratorApprovesItsNewVersion() throws Exception {
        Account owner = register("public-review-owner@example.com");
        Account admin = registerAdmin("public-review-admin@example.com");
        Map<String, Object> details = eventDetails("Original event");
        JsonNode created = create(owner, details);
        long eventId = created.path("id").asLong();
        JsonNode emptyPage = readPage(0, 20);
        assertThat(eventIds(emptyPage)).isEmpty();
        assertThat(emptyPage.path("totalElements").asLong()).isZero();
        assertPublicEventNotFound(eventId);

        approve(admin, eventId, created.path("version").asLong());
        JsonNode approvedPage = readPage(0, 20);
        assertThat(eventIds(approvedPage)).containsExactly(eventId);
        assertThat(approvedPage.path("content").get(0).path("title").asText()).isEqualTo("Original event");
        assertThat(readPublicEvent(eventId)).isEqualTo(approvedPage.path("content").get(0));

        details.put("title", "Updated event");
        JsonNode updated = response(mockMvc.perform(json(put(EVENTS + "/" + eventId), details)
                        .header(HttpHeaders.AUTHORIZATION, owner.authorization()))
                .andExpect(status().isOk()).andReturn());
        assertThat(updated.path("status").asText()).isEqualTo("PENDING");
        assertThat(eventIds(readPage(0, 20))).isEmpty();
        assertPublicEventNotFound(eventId);

        approve(admin, eventId, updated.path("version").asLong());
        JsonNode reapprovedPage = readPage(0, 20);
        assertThat(eventIds(reapprovedPage)).containsExactly(eventId);
        assertThat(reapprovedPage.path("content").get(0).path("title").asText()).isEqualTo("Updated event");
        assertThat(readPublicEvent(eventId)).isEqualTo(reapprovedPage.path("content").get(0));
    }

    @Test
    void searchesTitlesAndDescriptionsCaseInsensitivelyWithLiteralCharacters() throws Exception {
        Account owner = register("public-search-owner@example.com");
        long titleMatch = createApproved(owner, eventDetails("Відкриття МІСЬКОЇ бібліотеки"));
        Map<String, Object> description = eventDetails("Історична лекція");
        description.put("description", "Практикум із міської історії");
        long descriptionMatch = createApproved(owner, description);
        long literalMatch = createApproved(owner, eventDetails("Workshop 40%_discount"));
        long wildcardLookalike = createApproved(owner, eventDetails("Workshop 400Xdiscount"));

        assertThat(eventIds(readFilteredPage(Map.of("q", "  МіСьКоЇ  "))))
                .containsExactlyInAnyOrder(titleMatch, descriptionMatch);
        assertThat(eventIds(readFilteredPage(Map.of("q", "40%_DISCOUNT")))).containsExactly(literalMatch);
        assertThat(eventIds(readFilteredPage(Map.of("q", " \t "))))
                .containsExactlyInAnyOrder(titleMatch, descriptionMatch, literalMatch, wildcardLookalike);
        assertThat(eventIds(readFilteredPage(Map.of("q", "  " + "x".repeat(200) + "  ")))).isEmpty();
    }

    @Test
    void combinesFiltersAndCountsOnlyVisibleEventsMatchingDirectCatalogLinks() throws Exception {
        Account owner = register("public-filter-owner@example.com");
        long education = categoryId("education");
        long technology = categoryId("it");
        long artificialIntelligence = tagId("artificial-intelligence");
        Map<String, Object> freeWorkshop = eventDetails("Open workshop");
        freeWorkshop.put("priceUah", BigDecimal.ZERO);
        long first = createApproved(owner, freeWorkshop);
        long second = createApproved(owner, freeWorkshop);
        create(owner, freeWorkshop);
        long cancelled = createApproved(owner, freeWorkshop);
        jdbcTemplate.update("UPDATE events SET cancelled_at = CURRENT_TIMESTAMP WHERE id = ?", cancelled);

        Map<String, Object> sharedTagWithoutCategory = new HashMap<>(freeWorkshop);
        sharedTagWithoutCategory.put("categoryIds", List.of(technology));
        long technologyOnly = createApproved(owner, sharedTagWithoutCategory);

        Map<String, Object> categoryWithoutTag = new HashMap<>(freeWorkshop);
        categoryWithoutTag.put("tagIds", List.of(tagId("java")));
        long withoutAi = createApproved(owner, categoryWithoutTag);

        long paid = createApproved(owner, eventDetails("Paid workshop"));
        Map<String, Object> otherTitle = new HashMap<>(freeWorkshop);
        otherTitle.put("title", "Public lecture");
        createApproved(owner, otherTitle);

        Map<String, String> filters = new HashMap<>(Map.of(
                "q", "workshop", "categoryId", Long.toString(education),
                "tagId", Long.toString(artificialIntelligence), "maxPriceUah", "0", "size", "1"));
        JsonNode firstPage = readFilteredPage(filters);
        filters.put("page", "1");
        JsonNode secondPage = readFilteredPage(filters);

        assertThat(eventIds(firstPage)).containsExactly(first);
        assertThat(eventIds(secondPage)).containsExactly(second);
        assertThat(firstPage.path("totalElements").asLong()).isEqualTo(2);
        assertThat(secondPage.path("totalPages").asInt()).isEqualTo(2);
        assertThat(eventIds(readFilteredPage(Map.of("categoryId", Long.toString(education)))))
                .contains(withoutAi, paid).doesNotContain(technologyOnly);
        assertThat(eventIds(readFilteredPage(Map.of("tagId", Long.toString(artificialIntelligence)))))
                .contains(technologyOnly).doesNotContain(withoutAi);
        assertThat(readFilteredPage(Map.of("categoryId", Long.toString(Long.MAX_VALUE)))
                .path("totalElements").asLong()).isZero();
        assertThat(eventIds(readFilteredPage(Map.of("tagId", Long.toString(Long.MAX_VALUE))))).isEmpty();
    }

    @Test
    void matchesEventStartDatesAtKyivMidnightAcrossTheDaylightSavingTransition() throws Exception {
        Account owner = register("public-date-owner@example.com");
        long beforeLocalDay = createApprovedAt(owner, "Before the Kyiv calendar day", "2025-03-29T21:59:59.999999Z");
        long firstMoment = createApprovedAt(owner, "Beginning of the Kyiv calendar day", "2025-03-29T22:00:00Z");
        long lastMoment = createApprovedAt(owner, "End of the Kyiv calendar day", "2025-03-30T20:59:59.999999Z");
        long nextLocalDay = createApprovedAt(owner, "Beginning of the next Kyiv day", "2025-03-30T21:00:00Z");
        String transitionDay = "2025-03-30";

        assertThat(eventIds(readFilteredPage(Map.of("dateFrom", transitionDay, "dateTo", transitionDay))))
                .containsExactly(firstMoment, lastMoment);
        assertThat(eventIds(readFilteredPage(Map.of("dateFrom", transitionDay))))
                .containsExactly(firstMoment, lastMoment, nextLocalDay);
        assertThat(eventIds(readFilteredPage(Map.of("dateTo", transitionDay))))
                .containsExactly(beforeLocalDay, firstMoment, lastMoment);
        assertThat(eventIds(readFilteredPage(Map.of("dateFrom", "0001-01-01", "dateTo", "9999-12-31"))))
                .containsExactly(beforeLocalDay, firstMoment, lastMoment, nextLocalDay);
    }

    @Test
    void returnsBadRequestForInvalidSearchFilters() throws Exception {
        for (Map.Entry<String, String> invalid : List.of(
                Map.entry("q", "x".repeat(201)), Map.entry("q", "invalid\0query"),
                Map.entry("categoryId", "0"), Map.entry("tagId", "-1"), Map.entry("tagId", "one"),
                Map.entry("dateFrom", "2025-02-29"), Map.entry("dateFrom", "0000-01-01"),
                Map.entry("dateTo", "+10000-01-01"), Map.entry("maxPriceUah", "-0.01"),
                Map.entry("maxPriceUah", "0.001"), Map.entry("maxPriceUah", "100000000"))) {
            mockMvc.perform(get(EVENTS).param(invalid.getKey(), invalid.getValue()))
                    .andExpect(status().isBadRequest());
        }
        mockMvc.perform(get(EVENTS).param("dateFrom", "2025-04-01").param("dateTo", "2025-03-31"))
                .andExpect(status().isBadRequest());
    }

    private JsonNode readFilteredPage(Map<String, String> filters) throws Exception {
        MockHttpServletRequestBuilder request = get(EVENTS);
        filters.forEach((name, value) -> request.param(name, value));
        return response(mockMvc.perform(request).andExpect(status().isOk()).andReturn());
    }

    private long createApproved(Account owner, Map<String, Object> details) throws Exception {
        long id = create(owner, details).path("id").asLong();
        jdbcTemplate.update("UPDATE events SET status = 'APPROVED' WHERE id = ?", id);
        return id;
    }

    private long createApprovedAt(Account owner, String title, String startsAt) throws Exception {
        long id = createApproved(owner, eventDetails(title));
        jdbcTemplate.update("""
                UPDATE events SET starts_at = CAST(? AS TIMESTAMPTZ), ends_at = CAST(? AS TIMESTAMPTZ)
                WHERE id = ?
                """, startsAt, Instant.parse(startsAt).plus(Duration.ofHours(1)).toString(), id);
        return id;
    }

    private JsonNode readPage(int page, int size) throws Exception {
        return response(mockMvc.perform(get(EVENTS).param("page", Integer.toString(page))
                        .param("size", Integer.toString(size)))
                .andExpect(status().isOk()).andReturn());
    }

    private JsonNode readPublicEvent(long eventId) throws Exception {
        return response(mockMvc.perform(get(EVENTS + "/{eventId}/public", eventId))
                .andExpect(status().isOk()).andReturn());
    }

    private void assertPublicEventNotFound(long eventId) throws Exception {
        JsonNode problem = response(mockMvc.perform(get(EVENTS + "/{eventId}/public", eventId))
                .andExpect(status().isNotFound()).andReturn());
        assertThat(problem.path("detail").asText()).isEqualTo("Event not found.");
    }

    private void approve(Account admin, long eventId, long version) throws Exception {
        mockMvc.perform(json(post("/api/admin/events/" + eventId + "/approve"), Map.of("expectedVersion", version))
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
                .andExpect(status().isOk());
    }

    private List<Long> eventIds(JsonNode page) {
        List<Long> ids = new ArrayList<>();
        for (JsonNode event : page.path("content")) {
            ids.add(event.path("id").asLong());
        }
        return ids;
    }

    private Account register(String email) throws Exception {
        String password = UUID.randomUUID().toString();
        JsonNode registered = response(mockMvc.perform(json(post("/api/auth/register"),
                        Map.of("email", email, "password", password, "displayName", "Event organizer")))
                .andExpect(status().isCreated()).andReturn());
        return new Account(registered.path("user").path("id").asLong(), email, password,
                "Bearer " + registered.path("accessToken").asText());
    }

    private Account registerAdmin(String email) throws Exception {
        Account user = register(email);
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", user.id());
        JsonNode authenticated = response(mockMvc.perform(json(post("/api/auth/login"),
                        Map.of("email", user.email(), "password", user.password())))
                .andExpect(status().isOk()).andReturn());
        return new Account(user.id(), user.email(), user.password(), "Bearer " + authenticated.path("accessToken").asText());
    }

    private JsonNode create(Account owner, Map<String, Object> details) throws Exception {
        return response(mockMvc.perform(json(post(EVENTS), details)
                        .header(HttpHeaders.AUTHORIZATION, owner.authorization()))
                .andExpect(status().isCreated()).andReturn());
    }

    private Map<String, Object> eventDetails(String title) {
        Instant startsAt = clock.instant().plus(Duration.ofDays(1)).truncatedTo(ChronoUnit.MICROS);
        return new HashMap<>(Map.ofEntries(
                Map.entry("title", title),
                Map.entry("description", "A Kyiv community event."),
                Map.entry("startsAt", startsAt.toString()),
                Map.entry("endsAt", startsAt.plusSeconds(3600).toString()),
                Map.entry("venueName", "Kyiv coworking space"),
                Map.entry("address", "Khreshchatyk Street, 1"),
                Map.entry("latitude", new BigDecimal("50.4501")),
                Map.entry("longitude", new BigDecimal("30.5234")),
                Map.entry("priceUah", new BigDecimal("100.00")),
                Map.entry("participantLimit", 30),
                Map.entry("categoryIds", List.of(categoryId("it"), categoryId("education"))),
                Map.entry("tagIds", List.of(tagId("java"), tagId("artificial-intelligence")))));
    }

    private long categoryId(String code) {
        return jdbcTemplate.queryForObject("SELECT id FROM categories WHERE code = ?", Long.class, code);
    }

    private long tagId(String code) {
        return jdbcTemplate.queryForObject("SELECT id FROM tags WHERE code = ?", Long.class, code);
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, Map<String, Object> body)
            throws Exception {
        return request.contentType(MediaType.APPLICATION_JSON).content(jsonMapper.writeValueAsString(body));
    }

    private JsonNode response(MvcResult result) throws Exception {
        return jsonMapper.readTree(result.getResponse().getContentAsByteArray());
    }

    private record Account(long id, String email, String password, String authorization) {
    }
}
