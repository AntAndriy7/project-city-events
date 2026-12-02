package com.cityevents;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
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
import org.springframework.dao.DataIntegrityViolationException;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@ActiveProfiles("test")
@AutoConfigureMockMvc
@SpringBootTest(useMainMethod = SpringBootTest.UseMainMethod.ALWAYS)
class EventIntegrationIT {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7")
            .withDatabaseName("city_events_events_test")
            .withUsername("city_events_events_test")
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
    void createsAndPersistsAPendingKyivEventWithCanonicalValuesAndCatalogLinks() throws Exception {
        Account organizer = register("event-owner@example.com");
        Map<String, Object> request = validRequest();
        request.put("title", " \tЗустріч Java\n ");
        request.put("description", " Опис події\nДругий рядок ");
        request.put("venueName", " Коворкінг ");
        request.put("address", " Вулиця Хрещатик, 1 ");
        request.put("latitude", new BigDecimal("50.450123456"));
        request.put("longitude", new BigDecimal("30.523456789"));
        request.put("priceUah", new BigDecimal("125.5"));
        request.put("participantLimit", 15);
        request.put("categoryIds", List.of(categoryId("it"), categoryId("education"), categoryId("it")));
        request.put("tagIds", List.of(tagId("java"), tagId("artificial-intelligence"), tagId("java")));

        MvcResult result = create(organizer, request, 201);
        JsonNode event = response(result);
        long eventId = event.path("id").asLong();

        assertThat(eventId).isPositive();
        assertThat(event.path("organizerId").asLong()).isEqualTo(organizer.id());
        assertThat(event.path("organizerName").asText()).isEqualTo("Event organizer");
        assertThat(event.path("title").asText()).isEqualTo("Зустріч Java");
        assertThat(event.path("description").asText()).isEqualTo("Опис події\nДругий рядок");
        assertThat(event.path("venueName").asText()).isEqualTo("Коворкінг");
        assertThat(event.path("address").asText()).isEqualTo("Вулиця Хрещатик, 1");
        assertThat(event.path("latitude").decimalValue()).isEqualByComparingTo("50.4501235");
        assertThat(event.path("longitude").decimalValue()).isEqualByComparingTo("30.5234568");
        assertThat(event.path("priceUah").decimalValue()).isEqualByComparingTo("125.50");
        assertThat(event.path("participantLimit").asInt()).isEqualTo(15);
        assertThat(event.path("status").asText()).isEqualTo("PENDING");
        assertThat(event.path("cityCode").asText()).isEqualTo("KYIV");
        assertThat(event.path("cancelledAt").isNull()).isTrue();
        assertThat(event.path("createdAt").asText()).isNotEmpty();
        assertThat(event.path("updatedAt").asText()).isNotEmpty();
        assertThat(ids(event.path("categoryIds")))
                .containsExactlyInAnyOrder(categoryId("it"), categoryId("education")).isSorted();
        assertThat(ids(event.path("tagIds")))
                .containsExactlyInAnyOrder(tagId("java"), tagId("artificial-intelligence")).isSorted();
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM events WHERE id = ?", String.class, eventId))
                .isEqualTo("PENDING");
        assertThat(jdbcTemplate.queryForObject("SELECT organizer_id FROM events WHERE id = ?", Long.class, eventId))
                .isEqualTo(organizer.id());
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM event_categories WHERE event_id = ?",
                Integer.class, eventId)).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM event_tags WHERE event_id = ?",
                Integer.class, eventId)).isEqualTo(2);
        assertThat(result.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        assertThat(result.getResponse().getContentAsString())
                .doesNotContain("event-owner@example.com", "passwordHash", "password_hash", "refreshToken");
    }

    @Test
    void ignoresClientSuppliedOrganizerStatusCityAndCancellationFields() throws Exception {
        Account organizer = register("actual-organizer@example.com");
        Account other = register("other-organizer@example.com");
        Map<String, Object> request = validRequest();
        request.put("organizerId", other.id());
        request.put("organizer", Map.of("id", other.id()));
        request.put("userId", other.id());
        request.put("status", "APPROVED");
        request.put("cityCode", "LVIV");
        request.put("cancelledAt", clock.instant().toString());

        JsonNode created = response(create(organizer, request, 201));

        assertThat(created.path("organizerId").asLong()).isEqualTo(organizer.id());
        assertThat(created.path("status").asText()).isEqualTo("PENDING");
        assertThat(created.path("cityCode").asText()).isEqualTo("KYIV");
        assertThat(created.path("cancelledAt").isNull()).isTrue();
        assertThat(eventCount()).isEqualTo(1);
    }

    @Test
    void allowsFreeEventsWithoutAParticipantLimitAndASharedTagWithOneOfItsCategories() throws Exception {
        Account organizer = register("free-event@example.com");
        Map<String, Object> request = validRequest();
        request.put("priceUah", BigDecimal.ZERO);
        request.put("participantLimit", null);
        request.put("categoryIds", List.of(categoryId("it")));
        request.put("tagIds", List.of(tagId("artificial-intelligence")));

        JsonNode created = response(create(organizer, request, 201));

        assertThat(created.path("priceUah").decimalValue()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(created.path("participantLimit").isNull()).isTrue();
        assertThat(ids(created.path("categoryIds"))).containsExactly(categoryId("it"));
        assertThat(ids(created.path("tagIds"))).containsExactly(tagId("artificial-intelligence"));
    }

    @Test
    void comparesActualInstantsAcrossOffsetsAndPersistsUtc() throws Exception {
        Account organizer = register("offset-event@example.com");
        Map<String, Object> request = validRequest();
        Instant start = futureStart();
        Instant end = start.plusSeconds(3600);
        request.put("startsAt", start.atOffset(ZoneOffset.ofHours(3)).toString());
        request.put("endsAt", end.atOffset(ZoneOffset.UTC).toString());

        JsonNode created = response(create(organizer, request, 201));

        assertThat(Instant.parse(created.path("startsAt").asText())).isEqualTo(start);
        assertThat(Instant.parse(created.path("endsAt").asText())).isEqualTo(end);
        assertThat(jdbcTemplate.queryForObject("""
                SELECT starts_at = CAST(? AS TIMESTAMPTZ) FROM events WHERE id = ?
                """, Boolean.class, start.toString(), created.path("id").asLong())).isTrue();
    }

    @Test
    void allowsEventsThatCrossMidnightAndSpanMoreThanOneDay() throws Exception {
        Account organizer = register("multiday-event@example.com");
        Map<String, Object> request = validRequest();
        LocalDate futureDate = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC).plusDays(2);
        OffsetDateTime start = futureDate.atTime(23, 0).atOffset(ZoneOffset.ofHours(2));
        request.put("startsAt", start.toString());
        request.put("endsAt", start.plusDays(2).plusHours(2).toString());

        JsonNode created = response(create(organizer, request, 201));

        assertThat(Duration.between(Instant.parse(created.path("startsAt").asText()),
                Instant.parse(created.path("endsAt").asText()))).isEqualTo(Duration.ofHours(50));
    }

    @Test
    void rejectsInvalidTimeRangesAfterNormalizingToPostgresPrecision() throws Exception {
        Account organizer = register("time-validation@example.com");
        Instant start = futureStart();
        List<List<Instant>> invalidRanges = List.of(
                List.of(clock.instant().minusSeconds(60), clock.instant().plusSeconds(3600)),
                List.of(start, start),
                List.of(start, start.minusSeconds(1)),
                List.of(start.plusNanos(100), start.plusNanos(200))
        );

        for (List<Instant> range : invalidRanges) {
            Map<String, Object> request = validRequest();
            request.put("startsAt", range.get(0).toString());
            request.put("endsAt", range.get(1).toString());
            create(organizer, request, 400);
            assertNoEventRows();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"startAndEnd", "endOnly"})
    void rejectsDatesBeyondTheSupportedUtcYearRangeWithoutReachingPostgres(String range) throws Exception {
        Account organizer = register("unsupported-year@example.com");
        Map<String, Object> request = validRequest();
        request.put("endsAt", "+999999999-01-01T12:00:00Z");
        if (range.equals("startAndEnd")) {
            request.put("startsAt", "+999999999-01-01T10:00:00Z");
        }

        create(organizer, request, 400);

        assertNoEventRows();
    }

    @ParameterizedTest
    @ValueSource(strings = {"startAndEnd", "endOnly"})
    void rejectsNumericTimestampsEvenWhenTheyDescribeAValidFutureRange(String range) throws Exception {
        Account organizer = register("numeric-time@example.com");
        Map<String, Object> request = validRequest();
        Instant start = futureStart();
        request.put("startsAt", start.toString());
        request.put("endsAt", start.plusSeconds(7200).getEpochSecond());
        if (range.equals("startAndEnd")) {
            request.put("startsAt", start.getEpochSecond());
        }

        create(organizer, request, 400);

        assertNoEventRows();
    }

    @Test
    void rejectsTagsThatDoNotBelongToAnySelectedCategory() throws Exception {
        Account organizer = register("category-mismatch@example.com");
        Map<String, Object> request = validRequest();
        request.put("categoryIds", List.of(categoryId("music")));
        request.put("tagIds", List.of(tagId("java")));

        MvcResult rejected = create(organizer, request, 400);

        assertThat(response(rejected).path("status").asInt()).isEqualTo(400);
        assertNoEventRows();
    }

    @Test
    void rejectsUnknownCategoriesAndTagsWithoutCreatingPartialRows() throws Exception {
        Account organizer = register("unknown-catalog@example.com");
        Map<String, Object> missingCategories = validRequest();
        missingCategories.put("categoryIds", List.of(categoryId("it"), Long.MAX_VALUE));

        JsonNode categoryProblem = response(create(organizer, missingCategories, 404));
        assertThat(ids(categoryProblem.path("missingCategoryIds"))).containsExactly(Long.MAX_VALUE);
        assertNoEventRows();

        Map<String, Object> missingTags = validRequest();
        missingTags.put("tagIds", List.of(tagId("java"), Long.MAX_VALUE));
        JsonNode tagProblem = response(create(organizer, missingTags, 404));
        assertThat(ids(tagProblem.path("missingTagIds"))).containsExactly(Long.MAX_VALUE);
        assertNoEventRows();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidFields")
    void rejectsInvalidFieldsWithoutPersistingEvents(String description, String field, Object value) throws Exception {
        Account organizer = register("invalid-event@example.com");
        Map<String, Object> request = validRequest();
        request.put(field, value);

        create(organizer, request, 400);

        assertNoEventRows();
    }

    @Test
    void requiresAuthenticationAndRejectsADeletedOrganizer() throws Exception {
        mockMvc.perform(post("/api/events").contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(validRequest())))
                .andExpect(status().isUnauthorized());
        assertNoEventRows();

        Account organizer = register("deleted-organizer@example.com");
        jdbcTemplate.update("DELETE FROM users WHERE id = ?", organizer.id());
        create(organizer, validRequest(), 401);
        assertNoEventRows();
    }

    @Test
    void databaseProtectsOrganizersAndCatalogReferencesAndCascadesOnlyEventLinks() throws Exception {
        Account organizer = register("event-integrity@example.com");
        JsonNode created = response(create(organizer, validRequest(), 201));
        long eventId = created.path("id").asLong();
        long category = categoryId("it");
        long tag = tagId("java");

        assertThatThrownBy(() -> jdbcTemplate.update("DELETE FROM users WHERE id = ?", organizer.id()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO event_categories (event_id, category_id) VALUES (?, ?)
                """, eventId, category)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO event_tags (event_id, tag_id) VALUES (?, ?)
                """, eventId, Long.MAX_VALUE)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO event_categories (event_id, category_id) VALUES (?, ?)
                """, Long.MAX_VALUE, category)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbcTemplate.update("UPDATE events SET ends_at = starts_at WHERE id = ?", eventId))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbcTemplate.update("UPDATE events SET price_uah = -1 WHERE id = ?", eventId))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbcTemplate.update("UPDATE events SET price_uah = 'NaN' WHERE id = ?", eventId))
                .isInstanceOf(DataIntegrityViolationException.class);

        jdbcTemplate.update("DELETE FROM events WHERE id = ?", eventId);

        assertNoEventRows();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM users WHERE id = ?", Integer.class, organizer.id()))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM categories WHERE id = ?", Integer.class, category))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM tags WHERE id = ?", Integer.class, tag))
                .isEqualTo(1);
    }

    private Account register(String email) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(Map.of(
                                "email", email, "password", UUID.randomUUID().toString(), "displayName", "Event organizer"))))
                .andExpect(status().isCreated()).andReturn();
        JsonNode body = response(result);
        return new Account(body.path("user").path("id").asLong(), "Bearer " + body.path("accessToken").asText());
    }

    private Map<String, Object> validRequest() {
        Instant start = futureStart();
        Map<String, Object> request = new HashMap<>();
        request.put("title", "Java meetup");
        request.put("description", "A local event for Java developers.");
        request.put("startsAt", start.atOffset(ZoneOffset.ofHours(2)).toString());
        request.put("endsAt", start.plusSeconds(7200).atOffset(ZoneOffset.ofHours(2)).toString());
        request.put("venueName", "Kyiv coworking space");
        request.put("address", "Khreshchatyk Street, 1");
        request.put("latitude", new BigDecimal("50.4501"));
        request.put("longitude", new BigDecimal("30.5234"));
        request.put("priceUah", new BigDecimal("100.00"));
        request.put("categoryIds", List.of(categoryId("it")));
        request.put("tagIds", List.of(tagId("java")));
        return request;
    }

    private Instant futureStart() {
        return clock.instant().plus(Duration.ofDays(1)).truncatedTo(ChronoUnit.MICROS);
    }

    private MvcResult create(Account organizer, Map<String, Object> request, int expectedStatus) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/events")
                        .header(HttpHeaders.AUTHORIZATION, organizer.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(request)))
                .andExpect(status().is(expectedStatus)).andReturn();
        if (expectedStatus >= 400) {
            assertThat(result.getResponse().getContentType()).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        }
        return result;
    }

    private void assertNoEventRows() {
        assertThat(eventCount()).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM event_categories", Integer.class)).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM event_tags", Integer.class)).isZero();
    }

    private int eventCount() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM events", Integer.class);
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

    private List<Long> ids(JsonNode values) {
        List<Long> result = new ArrayList<>();
        for (JsonNode value : values) {
            result.add(value.asLong());
        }
        return result;
    }

    private static Stream<Arguments> invalidFields() {
        return Stream.of(
                Arguments.of("missing title", "title", null),
                Arguments.of("blank title", "title", " \t\n "),
                Arguments.of("too long title", "title", "a".repeat(201)),
                Arguments.of("NUL in title", "title", "Title\u0000"),
                Arguments.of("blank description", "description", " "),
                Arguments.of("too long description", "description", "a".repeat(5001)),
                Arguments.of("blank venue", "venueName", " "),
                Arguments.of("too long venue", "venueName", "a".repeat(161)),
                Arguments.of("blank address", "address", " "),
                Arguments.of("too long address", "address", "a".repeat(256)),
                Arguments.of("missing start", "startsAt", null),
                Arguments.of("missing end", "endsAt", null),
                Arguments.of("missing offset", "startsAt", "2035-01-01T12:00:00"),
                Arguments.of("missing latitude", "latitude", null),
                Arguments.of("invalid global latitude", "latitude", new BigDecimal("90.01")),
                Arguments.of("invalid global longitude", "longitude", new BigDecimal("180.01")),
                Arguments.of("outside Kyiv latitude", "latitude", new BigDecimal("49.84")),
                Arguments.of("outside Kyiv longitude", "longitude", new BigDecimal("24.03")),
                Arguments.of("missing price", "priceUah", null),
                Arguments.of("negative price", "priceUah", new BigDecimal("-0.01")),
                Arguments.of("too precise price", "priceUah", new BigDecimal("1.001")),
                Arguments.of("too large price", "priceUah", new BigDecimal("100000000.00")),
                Arguments.of("zero capacity", "participantLimit", 0),
                Arguments.of("negative capacity", "participantLimit", -1),
                Arguments.of("fractional capacity", "participantLimit", new BigDecimal("1.5")),
                Arguments.of("missing categories", "categoryIds", null),
                Arguments.of("empty categories", "categoryIds", List.of()),
                Arguments.of("invalid category id", "categoryIds", List.of(0)),
                Arguments.of("fractional category id", "categoryIds", List.of(new BigDecimal("1.5"))),
                Arguments.of("missing tags", "tagIds", null),
                Arguments.of("empty tags", "tagIds", List.of()),
                Arguments.of("invalid tag id", "tagIds", List.of(-1))
        );
    }

    private record Account(long id, String authorization) {
    }
}
