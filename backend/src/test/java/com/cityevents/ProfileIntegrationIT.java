package com.cityevents;

import java.time.Instant;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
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
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@ActiveProfiles("test")
@AutoConfigureMockMvc
@SpringBootTest(useMainMethod = SpringBootTest.UseMainMethod.ALWAYS)
class ProfileIntegrationIT {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7")
            .withDatabaseName("city_events_profile_test")
            .withUsername("city_events_profile_test")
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

    @BeforeEach
    void clearAccountsAndSessions() {
        jdbcTemplate.update("DELETE FROM refresh_tokens");
        jdbcTemplate.update("DELETE FROM refresh_sessions");
        jdbcTemplate.update("DELETE FROM users");
    }

    @Test
    void updatesTheOwnDisplayNameAndReturnsFreshAuditFieldsWithoutChangingCredentials() throws Exception {
        Account account = register("profile@example.com");
        jdbcTemplate.update("""
                UPDATE users
                SET created_at = TIMESTAMPTZ '2020-01-01 00:00:00+00',
                    updated_at = TIMESTAMPTZ '2020-01-01 00:00:00+00'
                WHERE id = ?
                """, account.id());
        Map<String, Object> originalCredentials = credentials(account.id());

        MvcResult updated = mockMvc.perform(patch("/api/users/me")
                        .header(HttpHeaders.AUTHORIZATION, account.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(Map.of("displayName", " \tОновлене ім'я\n "))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(account.id()))
                .andExpect(jsonPath("$.displayName").value("Оновлене ім'я"))
                .andExpect(jsonPath("$.email").value("profile@example.com"))
                .andExpect(jsonPath("$.role").value("USER"))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andReturn();

        JsonNode body = response(updated);
        assertThat(Instant.parse(body.path("createdAt").asText())).isEqualTo(Instant.parse("2020-01-01T00:00:00Z"));
        assertThat(Instant.parse(body.path("updatedAt").asText())).isAfter(Instant.parse("2020-01-01T00:00:00Z"));
        assertThat(credentials(account.id())).isEqualTo(originalCredentials);
        assertThat(updated.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        assertThat(updated.getResponse().getHeader(HttpHeaders.PRAGMA)).isEqualTo("no-cache");
        assertThat(updated.getResponse().getHeader(HttpHeaders.SET_COOKIE)).isNull();
        mockMvc.perform(get("/api/users/me").header(HttpHeaders.AUTHORIZATION, account.authorization()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.displayName").value("Оновлене ім'я"));
    }

    @Test
    void ignoresClientSuppliedOwnershipAndCredentialFieldsWhileLeavingTheOtherProfileUnchanged() throws Exception {
        Account first = register("first@example.com");
        Account second = register("second@example.com");
        Map<String, Object> firstCredentials = credentials(first.id());
        Map<String, Object> secondCredentials = credentials(second.id());

        mockMvc.perform(patch("/api/users/me")
                        .header(HttpHeaders.AUTHORIZATION, first.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(Map.of(
                                "displayName", "Changed by owner", "id", second.id(), "userId", second.id(),
                                "email", "replacement@example.com", "role", "ADMIN", "password", UUID.randomUUID().toString()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(first.id()))
                .andExpect(jsonPath("$.email").value("first@example.com"))
                .andExpect(jsonPath("$.role").value("USER"));

        assertThat(credentials(first.id())).isEqualTo(firstCredentials);
        assertThat(credentials(second.id())).isEqualTo(secondCredentials);
        mockMvc.perform(get("/api/users/me").header(HttpHeaders.AUTHORIZATION, second.authorization()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.displayName").value("Original name"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidProfileUpdates")
    void rejectsInvalidNamesWithoutChangingTheProfile(String description, String json) throws Exception {
        Account account = register("invalid-profile@example.com");

        mockMvc.perform(patch("/api/users/me")
                        .header(HttpHeaders.AUTHORIZATION, account.authorization())
                        .contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        assertThat(jdbcTemplate.queryForObject("SELECT display_name FROM users WHERE id = ?", String.class, account.id()))
                .isEqualTo("Original name");
    }

    @Test
    void startsWithAnEmptyPrivateInterestSelection() throws Exception {
        Account account = register("empty-interests@example.com");

        MvcResult result = mockMvc.perform(get("/api/users/me/interests")
                        .header(HttpHeaders.AUTHORIZATION, account.authorization()))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"))
                .andReturn();

        assertThat(result.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        assertThat(result.getResponse().getHeader(HttpHeaders.PRAGMA)).isEqualTo("no-cache");
    }

    @Test
    void replacesDeduplicatesAndClearsInterestsWithoutRemovingSharedCatalogTags() throws Exception {
        Account account = register("interests@example.com");
        long jazz = tagId("jazz");
        long sharedAi = tagId("artificial-intelligence");
        long java = tagId("java");
        Integer catalogSize = jdbcTemplate.queryForObject("SELECT count(*) FROM tags", Integer.class);

        MvcResult selected = putInterests(account, List.of(jazz, sharedAi, jazz), 200);
        JsonNode selection = response(selected);
        assertThat(codes(selection)).containsExactly("artificial-intelligence", "jazz");
        List<Long> expectedCategories = jdbcTemplate.queryForList("""
                SELECT category_id FROM category_tags WHERE tag_id = ? ORDER BY category_id
                """, Long.class, sharedAi);
        assertThat(ids(selection.get(0).path("categoryIds"))).isEqualTo(expectedCategories).hasSize(2);
        assertThat(interestIds(account.id())).containsExactlyInAnyOrder(jazz, sharedAi);
        assertThat(selected.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");

        MvcResult repeated = putInterests(account, List.of(sharedAi, jazz, sharedAi), 200);
        assertThat(response(repeated)).isEqualTo(selection);
        assertThat(interestIds(account.id())).hasSize(2);
        assertThat(codes(getInterests(account))).containsExactly("artificial-intelligence", "jazz");

        assertThat(codes(response(putInterests(account, List.of(java), 200)))).containsExactly("java");
        assertThat(interestIds(account.id())).containsExactly(java);

        assertThat(response(putInterests(account, List.of(), 200)).size()).isZero();
        assertThat(getInterests(account).size()).isZero();
        assertThat(interestIds(account.id())).isEmpty();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM tags", Integer.class)).isEqualTo(catalogSize);
    }

    @Test
    void keepsTheOtherUsersInterestSelectionPrivateAndUnchanged() throws Exception {
        Account first = register("first-interests@example.com");
        Account second = register("second-interests@example.com");
        long jazz = tagId("jazz");
        long java = tagId("java");
        long chess = tagId("chess");
        putInterests(first, List.of(jazz), 200);
        putInterests(second, List.of(java, jazz), 200);

        mockMvc.perform(put("/api/users/me/interests")
                        .header(HttpHeaders.AUTHORIZATION, first.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(Map.of(
                                "tagIds", List.of(chess), "userId", second.id(), "id", second.id()))))
                .andExpect(status().isOk());

        assertThat(codes(getInterests(first))).containsExactly("chess");
        assertThat(codes(getInterests(second))).containsExactly("java", "jazz");
        assertThat(interestIds(second.id())).containsExactlyInAnyOrder(java, jazz);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM tags", Integer.class)).isEqualTo(19);
    }

    @Test
    void rejectsUnknownTagIdsAtomicallyAndReportsTheMissingIdentifiers() throws Exception {
        Account account = register("missing-tags@example.com");
        long jazz = tagId("jazz");
        putInterests(account, List.of(jazz), 200);

        MvcResult result = putInterests(account, List.of(tagId("java"), Long.MAX_VALUE, Long.MAX_VALUE), 404);
        JsonNode problem = response(result);
        assertThat(problem.path("status").asInt()).isEqualTo(404);
        assertThat(ids(problem.path("missingTagIds"))).containsExactly(Long.MAX_VALUE);
        assertThat(result.getResponse().getContentType()).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        assertThat(interestIds(account.id())).containsExactly(jazz);
        assertThat(codes(getInterests(account))).containsExactly("jazz");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidInterestUpdates")
    void rejectsInvalidInterestRequestsWithoutChangingTheSavedSelection(String description, String json) throws Exception {
        Account account = register("invalid-interests@example.com");
        long jazz = tagId("jazz");
        putInterests(account, List.of(jazz), 200);

        mockMvc.perform(put("/api/users/me/interests")
                        .header(HttpHeaders.AUTHORIZATION, account.authorization())
                        .contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        assertThat(interestIds(account.id())).containsExactly(jazz);
    }

    @Test
    void requiresAuthenticationForProfileAndInterestOperations() throws Exception {
        mockMvc.perform(patch("/api/users/me").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Changed name\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        mockMvc.perform(get("/api/users/me/interests"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(put("/api/users/me/interests").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tagIds\":[]}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void serializesConcurrentReplacementsIntoOneCompleteSubmittedSelection() throws Exception {
        Account account = register("concurrent-interests@example.com");
        Set<Long> firstSet = Set.of(tagId("jazz"), tagId("artificial-intelligence"));
        Set<Long> secondSet = Set.of(tagId("java"), tagId("chess"));
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<MvcResult> first = executor.submit(() -> concurrentPut(account, firstSet, ready, start));
            Future<MvcResult> second = executor.submit(() -> concurrentPut(account, secondSet, ready, start));
            try {
                assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            } finally {
                start.countDown();
            }
            assertThat(first.get(30, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(200);
            assertThat(second.get(30, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(200);
        }

        Set<Long> savedIds = new HashSet<>(interestIds(account.id()));
        assertThat(savedIds.equals(firstSet) || savedIds.equals(secondSet)).isTrue();
        assertThat(getInterests(account).size()).isEqualTo(2);
    }

    @Test
    void databaseEnforcesUniqueLinksForeignKeysAndDeletesOnlyLinksWithTheirOwner() throws Exception {
        Account account = register("interest-constraints@example.com");
        long jazz = tagId("jazz");
        putInterests(account, List.of(jazz), 200);

        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO user_interest_tags (user_id, tag_id) VALUES (?, ?)
                """, account.id(), jazz)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO user_interest_tags (user_id, tag_id) VALUES (?, ?)
                """, Long.MAX_VALUE, jazz)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO user_interest_tags (user_id, tag_id) VALUES (?, ?)
                """, account.id(), Long.MAX_VALUE)).isInstanceOf(DataIntegrityViolationException.class);

        jdbcTemplate.update("DELETE FROM users WHERE id = ?", account.id());
        assertThat(interestIds(account.id())).isEmpty();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM tags WHERE id = ?", Integer.class, jazz)).isEqualTo(1);
    }

    private Account register(String email) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(Map.of(
                                "email", email, "password", UUID.randomUUID().toString(), "displayName", "Original name"))))
                .andExpect(status().isCreated()).andReturn();
        JsonNode body = response(result);
        return new Account(body.path("user").path("id").asLong(), "Bearer " + body.path("accessToken").asText());
    }

    private MvcResult putInterests(Account account, List<Long> ids, int expectedStatus) throws Exception {
        return mockMvc.perform(put("/api/users/me/interests")
                        .header(HttpHeaders.AUTHORIZATION, account.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(Map.of("tagIds", ids))))
                .andExpect(status().is(expectedStatus)).andReturn();
    }

    private JsonNode getInterests(Account account) throws Exception {
        return response(mockMvc.perform(get("/api/users/me/interests")
                        .header(HttpHeaders.AUTHORIZATION, account.authorization()))
                .andExpect(status().isOk()).andReturn());
    }

    private MvcResult concurrentPut(Account account, Set<Long> ids, CountDownLatch ready,
                                    CountDownLatch start) throws Exception {
        ready.countDown();
        if (!start.await(10, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Concurrent interest replacement did not start in time");
        }
        return mockMvc.perform(put("/api/users/me/interests")
                        .header(HttpHeaders.AUTHORIZATION, account.authorization())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(Map.of("tagIds", ids))))
                .andReturn();
    }

    private long tagId(String code) {
        return jdbcTemplate.queryForObject("SELECT id FROM tags WHERE code = ?", Long.class, code);
    }

    private List<Long> interestIds(long userId) {
        return jdbcTemplate.queryForList("SELECT tag_id FROM user_interest_tags WHERE user_id = ? ORDER BY tag_id",
                Long.class, userId);
    }

    private Map<String, Object> credentials(long userId) {
        return jdbcTemplate.queryForMap("SELECT email, password_hash, role, created_at FROM users WHERE id = ?", userId);
    }

    private JsonNode response(MvcResult result) throws Exception {
        return jsonMapper.readTree(result.getResponse().getContentAsByteArray());
    }

    private List<String> codes(JsonNode tags) {
        List<String> result = new ArrayList<String>();
        for (int index = 0; index < tags.size(); index++) {
            result.add(tags.get(index).path("code").asText());
        }
        return result;
    }

    private List<Long> ids(JsonNode values) {
        List<Long> result = new ArrayList<Long>();
        for (int index = 0; index < values.size(); index++) {
            result.add(values.get(index).asLong());
        }
        return result;
    }

    private static Stream<Arguments> invalidProfileUpdates() {
        return Stream.of(
                Arguments.of("missing display name", "{}"),
                Arguments.of("null display name", "{\"displayName\":null}"),
                Arguments.of("empty display name", "{\"displayName\":\"\"}"),
                Arguments.of("blank display name", "{\"displayName\":\" \\t\\n \"}"),
                Arguments.of("Unicode blank display name", "{\"displayName\":\"\\u0085\\u00A0\"}"),
                Arguments.of("null character in display name", "{\"displayName\":\"Name\\u0000\"}"),
                Arguments.of("too long display name", "{\"displayName\":\"" + "a".repeat(121) + "\"}")
        );
    }

    private static Stream<Arguments> invalidInterestUpdates() {
        return Stream.of(
                Arguments.of("missing tag list", "{}"),
                Arguments.of("null tag list", "{\"tagIds\":null}"),
                Arguments.of("null tag id", "{\"tagIds\":[null]}"),
                Arguments.of("zero tag id", "{\"tagIds\":[0]}"),
                Arguments.of("negative tag id", "{\"tagIds\":[-1]}"),
                Arguments.of("fractional tag id", "{\"tagIds\":[1.5]}"),
                Arguments.of("nonnumeric tag id", "{\"tagIds\":[\"invalid\"]}"),
                Arguments.of("overflowing tag id", "{\"tagIds\":[9223372036854775808]}"),
                Arguments.of("list must be an array", "{\"tagIds\":{}}")
        );
    }

    private record Account(long id, String authorization) {
    }
}
