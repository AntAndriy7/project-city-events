package com.cityevents;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@ActiveProfiles("test")
@AutoConfigureMockMvc
@SpringBootTest(useMainMethod = SpringBootTest.UseMainMethod.ALWAYS)
class RegistrationIntegrationIT {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7")
            .withDatabaseName("city_events_registration_test")
            .withUsername("city_events_registration_test")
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
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void clearRegisteredUsers() {
        jdbcTemplate.update("DELETE FROM refresh_tokens");
        jdbcTemplate.update("DELETE FROM refresh_sessions");
        jdbcTemplate.update("DELETE FROM users");
    }

    @Test
    void registersANormalizedRegularUserAndStoresOnlyAnArgon2idHash() throws Exception {
        String password = randomPassword(36);
        Map<String, Object> request = registration(" \tPerson@Example.COM\n", password, " Андрій ");

        MvcResult result = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.user.id").isNumber())
                .andExpect(jsonPath("$.user.email").value("person@example.com"))
                .andExpect(jsonPath("$.user.displayName").value("Андрій"))
                .andExpect(jsonPath("$.user.role").value("USER"))
                .andExpect(jsonPath("$.user.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.user.updatedAt").isNotEmpty())
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.user.password").doesNotExist())
                .andExpect(jsonPath("$.user.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.refreshToken").isNotEmpty())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andReturn();

        String storedHash = hashFor("person@example.com");
        assertThat(storedHash).startsWith("{argon2id}$argon2id$v=19$m=19456,t=2,p=1$")
                .doesNotContain(password);
        assertThat(passwordEncoder.matches(password, storedHash)).isTrue();
        assertThat(result.getResponse().getContentAsString()).doesNotContain(password, storedHash);
        assertThat(result.getResponse().getHeader("Set-Cookie")).isNull();
        assertThat(result.getRequest().getSession(false)).isNull();
        assertThat(userCount()).isEqualTo(1);
    }

    @Test
    void neverAcceptsAnAdministratorRoleFromRegistrationJson() throws Exception {
        Map<String, Object> request = registration("regular@example.com", randomPassword(36), "Regular user");
        request.put("role", "ADMIN");

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.user.role").value("USER"));

        assertThat(jdbcTemplate.queryForObject("SELECT role FROM users", String.class)).isEqualTo("USER");
    }

    @Test
    void rejectsADuplicateEmailAfterNormalizingItsCaseAndSurroundingWhitespace() throws Exception {
        register(registration("person@example.com", randomPassword(36), "First user"));
        String duplicatePassword = randomPassword(36);

        MvcResult result = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(registration(
                                " PERSON@Example.COM ", duplicatePassword, "Duplicate user"))))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(409))
                .andReturn();

        assertThat(result.getResponse().getContentAsString())
                .doesNotContain(duplicatePassword, "PERSON@Example.COM", "person@example.com", "password_hash");
        assertThat(userCount()).isEqualTo(1);
    }

    @Test
    void preservesTheExactPasswordIncludingLeadingAndTrailingSpaces() throws Exception {
        String password = " " + randomPassword(36) + " ";
        register(registration("spaces@example.com", password, "Exact password"));

        String storedHash = hashFor("spaces@example.com");
        assertThat(passwordEncoder.matches(password, storedHash)).isTrue();
        assertThat(passwordEncoder.matches(password.strip(), storedHash)).isFalse();
    }

    @Test
    void generatesDifferentSaltsForUsersWithTheSamePassword() throws Exception {
        String password = randomPassword(36);
        register(registration("first@example.com", password, "First user"));
        register(registration("second@example.com", password, "Second user"));

        String firstHash = hashFor("first@example.com");
        String secondHash = hashFor("second@example.com");
        assertThat(firstHash).isNotEqualTo(secondHash);
        assertThat(passwordEncoder.matches(password, firstHash)).isTrue();
        assertThat(passwordEncoder.matches(password, secondHash)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(ints = {8, 64})
    void acceptsPasswordsAtTheDocumentedLengthBoundaries(int length) throws Exception {
        String password = randomPassword(length);
        register(registration("boundary@example.com", password, "Boundary user"));

        assertThat(passwordEncoder.matches(password, hashFor("boundary@example.com"))).isTrue();
    }

    @Test
    void countsSupplementaryUnicodeCharactersAsSinglePasswordCharacters() throws Exception {
        String password = supplementaryPassword(8);
        register(registration("unicode@example.com", password, "Unicode password"));

        assertThat(passwordEncoder.matches(password, hashFor("unicode@example.com"))).isTrue();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidRegistrations")
    void rejectsInvalidRegistrationWithoutPersistingAnAccount(String description, String field,
                                                             String invalidValue) throws Exception {
        Map<String, Object> request = registration("valid@example.com", randomPassword(36), "Valid name");
        request.put(field, invalidValue);

        MvcResult result = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andReturn();

        String body = result.getResponse().getContentAsString();
        assertThat(body).doesNotContain("rejectedValue", "passwordHash", "$argon2id$");
        Object suppliedPassword = request.get("password");
        if (suppliedPassword instanceof String password && !password.isBlank()) {
            assertThat(body).doesNotContain(password);
        }
        assertThat(userCount()).isZero();
    }

    @Test
    void doesNotReflectCredentialsWhenTheRequestJsonIsMalformed() throws Exception {
        String password = randomPassword(36);
        String malformedJson = jsonMapper.writeValueAsString(registration(
                "malformed@example.com", password, "Malformed request"));
        malformedJson = malformedJson.substring(0, malformedJson.length() - 1);

        MvcResult result = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(malformedJson))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andReturn();

        assertThat(result.getResponse().getContentAsString()).doesNotContain(password);
        assertThat(userCount()).isZero();
    }

    @Test
    void allowsOnlyOneOfTwoConcurrentRegistrationsForTheSameEmail() throws Exception {
        String password = randomPassword(36);
        String firstJson = jsonMapper.writeValueAsString(registration(
                "race@example.com", password, "First concurrent user"));
        String secondJson = jsonMapper.writeValueAsString(registration(
                " RACE@Example.COM ", password, "Second concurrent user"));
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<MvcResult> first = executor.submit(() -> concurrentRegistration(firstJson, ready, start));
            Future<MvcResult> second = executor.submit(() -> concurrentRegistration(secondJson, ready, start));
            try {
                assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            } finally {
                start.countDown();
            }

            int firstStatus = first.get(30, TimeUnit.SECONDS).getResponse().getStatus();
            int secondStatus = second.get(30, TimeUnit.SECONDS).getResponse().getStatus();
            assertThat(new int[]{firstStatus, secondStatus}).containsExactlyInAnyOrder(201, 409);
        }

        assertThat(userCount()).isEqualTo(1);
        assertThat(passwordEncoder.matches(password, hashFor("race@example.com"))).isTrue();
    }

    @Test
    void keepsTheCatalogPublicAndRequiresAuthenticationForOtherRoutes() throws Exception {
        mockMvc.perform(get("/api/categories")).andExpect(status().isOk());
        mockMvc.perform(get("/api/tags")).andExpect(status().isOk());

        MvcResult unauthorized = mockMvc.perform(get("/api/users/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andReturn();
        mockMvc.perform(post("/api/categories"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        assertThat(unauthorized.getResponse().getRedirectedUrl()).isNull();
        assertThat(unauthorized.getResponse().getHeader("WWW-Authenticate")).startsWith("Bearer");
        assertThat(unauthorized.getResponse().getHeader("Set-Cookie")).isNull();
        assertThat(unauthorized.getRequest().getSession(false)).isNull();
    }

    private void register(Map<String, Object> request) throws Exception {
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(request)))
                .andExpect(status().isCreated());
    }

    private MvcResult concurrentRegistration(String json, CountDownLatch ready,
                                             CountDownLatch start) throws Exception {
        ready.countDown();
        if (!start.await(10, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Concurrent registration did not start in time");
        }
        return mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON).content(json))
                .andReturn();
    }

    private String hashFor(String email) {
        return jdbcTemplate.queryForObject("SELECT password_hash FROM users WHERE email = ?", String.class, email);
    }

    private int userCount() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM users", Integer.class);
    }

    private static Map<String, Object> registration(String email, String password, String displayName) {
        Map<String, Object> request = new HashMap<String, Object>();
        request.put("email", email);
        request.put("password", password);
        request.put("displayName", displayName);
        return request;
    }

    private static String randomPassword(int length) {
        return UUID.randomUUID().toString().repeat((length / 36) + 1).substring(0, length);
    }

    private static String supplementaryPassword(int codePoints) {
        StringBuilder value = new StringBuilder();
        for (int index = 0; index < codePoints; index++) {
            value.appendCodePoint(0x1F600 + ThreadLocalRandom.current().nextInt(64));
        }
        return value.toString();
    }

    private static Stream<Arguments> invalidRegistrations() {
        return Stream.of(
                Arguments.of("null email", "email", null),
                Arguments.of("empty email", "email", ""),
                Arguments.of("blank email", "email", " \t\n "),
                Arguments.of("invalid email format", "email", "invalid-" + UUID.randomUUID()),
                Arguments.of("Unicode whitespace in email", "email", "first\u00A0last@example.com"),
                Arguments.of("email longer than 254 characters", "email", "a".repeat(243) + "@example.com"),
                Arguments.of("null password", "password", null),
                Arguments.of("empty password", "password", ""),
                Arguments.of("blank password", "password", " ".repeat(20)),
                Arguments.of("Unicode blank password", "password", "\u00A0".repeat(20)),
                Arguments.of("password shorter than 8 characters", "password", randomPassword(7)),
                Arguments.of("password longer than 64 characters", "password", randomPassword(65)),
                Arguments.of("7 supplementary password characters", "password", supplementaryPassword(7)),
                Arguments.of("null display name", "displayName", null),
                Arguments.of("empty display name", "displayName", ""),
                Arguments.of("blank display name", "displayName", " \t\n "),
                Arguments.of("Unicode blank display name", "displayName", "\u0085\u00A0"),
                Arguments.of("null character in display name", "displayName", "Name\u0000"),
                Arguments.of("display name longer than 120 characters", "displayName", "a".repeat(121))
        );
    }
}
