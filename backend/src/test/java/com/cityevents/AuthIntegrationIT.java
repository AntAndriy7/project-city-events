package com.cityevents;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@ActiveProfiles("test")
@AutoConfigureMockMvc
@SpringBootTest(useMainMethod = SpringBootTest.UseMainMethod.ALWAYS)
class AuthIntegrationIT {

    private static final String JWT_SECRET = randomToken();

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7")
            .withDatabaseName("city_events_auth_test")
            .withUsername("city_events_auth_test")
            .withPassword(UUID.randomUUID().toString());

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("app.auth.jwt-secret-base64", () -> JWT_SECRET);
        registry.add("app.auth.issuer", () -> "city-events-platform");
        registry.add("app.auth.audience", () -> "city-events-mobile");
        registry.add("app.auth.access-token-ttl", () -> "15m");
        registry.add("app.auth.refresh-token-ttl", () -> "30d");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper jsonMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private JwtEncoder jwtEncoder;

    @Autowired
    private Clock clock;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void clearAccountsAndSessions() {
        jdbcTemplate.update("DELETE FROM refresh_tokens");
        jdbcTemplate.update("DELETE FROM refresh_sessions");
        jdbcTemplate.update("DELETE FROM users");
    }

    @Test
    void automaticallyAuthenticatesAfterRegistrationAndLoadsTheCurrentProfile() throws Exception {
        String password = randomPassword();
        MvcResult result = register("person@example.com", password);
        JsonNode response = response(result);

        assertThat(response.path("tokenType").asText()).isEqualTo("Bearer");
        assertThat(response.path("expiresIn").asLong()).isEqualTo(900);
        assertThat(Instant.parse(response.path("refreshExpiresAt").asText()))
                .isBetween(clock.instant().plus(Duration.ofDays(29)), clock.instant().plus(Duration.ofDays(31)));
        assertThat(response.path("refreshToken").asText()).matches("[A-Za-z0-9_-]{43}");
        assertThat(result.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        assertThat(result.getResponse().getHeader(HttpHeaders.SET_COOKIE)).isNull();
        assertThat(result.getRequest().getSession(false)).isNull();

        MvcResult profile = mockMvc.perform(get("/api/users/me")
                        .header(HttpHeaders.AUTHORIZATION, bearer(response)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(response.path("user").path("id").asLong()))
                .andExpect(jsonPath("$.email").value("person@example.com"))
                .andExpect(jsonPath("$.role").value("USER"))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andReturn();
        assertThat(profile.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
    }

    @Test
    void logsInWithNormalizedEmailAndTheExactPasswordAndCreatesAnIndependentSession() throws Exception {
        String password = " " + randomPassword() + " ";
        JsonNode registration = response(register("person@example.com", password));

        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(Map.of(
                                "email", " \tPERSON@Example.COM\n", "password", password))))
                .andExpect(status().isOk()).andReturn();
        JsonNode login = response(loginResult);

        assertThat(login.path("user").path("id").asLong())
                .isEqualTo(registration.path("user").path("id").asLong());
        assertThat(login.path("refreshToken").asText()).isNotEqualTo(registration.path("refreshToken").asText());
        assertThat(login.path("accessToken").asText()).isNotEqualTo(registration.path("accessToken").asText());
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM refresh_sessions", Integer.class)).isEqualTo(2);
        assertThat(loginResult.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        assertThat(loginResult.getResponse().getHeader(HttpHeaders.SET_COOKIE)).isNull();
    }

    @Test
    void returnsTheSameGenericFailureForUnknownEmailAndIncorrectPassword() throws Exception {
        String password = randomPassword();
        register("person@example.com", password);
        String wrongPassword = randomPassword();

        MvcResult wrong = failedLogin("person@example.com", wrongPassword);
        MvcResult unknown = failedLogin("unknown@example.com", wrongPassword);

        assertThat(response(wrong).path("detail").asText()).isEqualTo(response(unknown).path("detail").asText());
        assertThat(wrong.getResponse().getContentAsString()).doesNotContain(password, wrongPassword, "person@example.com");
        assertThat(unknown.getResponse().getContentAsString()).doesNotContain(wrongPassword, "unknown@example.com");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM refresh_sessions", Integer.class)).isEqualTo(1);
    }

    @Test
    void allowsExistingPasswordsLongerThanTheCurrentRegistrationMaximum() throws Exception {
        String password = UUID.randomUUID().toString().repeat(3);
        jdbcTemplate.update("""
                INSERT INTO users (email, password_hash, display_name)
                VALUES ('legacy@example.com', ?, 'Existing user')
                """, passwordEncoder.encode(password));

        JsonNode authenticated = response(login("legacy@example.com", password));

        assertThat(authenticated.path("user").path("email").asText()).isEqualTo("legacy@example.com");
        assertThat(authenticated.path("accessToken").asText()).isNotEmpty();
    }

    @Test
    void storesOnlySha256RefreshHashesAndKeepsSecretsOutOfJwtClaims() throws Exception {
        String password = randomPassword();
        JsonNode registration = response(register("person@example.com", password));
        String rawRefresh = registration.path("refreshToken").asText();
        String storedHash = jdbcTemplate.queryForObject("SELECT token_hash FROM refresh_tokens", String.class);

        assertThat(storedHash).isEqualTo(sha256(rawRefresh)).doesNotContain(rawRefresh);
        String[] jwtParts = registration.path("accessToken").asText().split("\\.");
        JsonNode claims = jsonMapper.readTree(Base64.getUrlDecoder().decode(jwtParts[1]));
        assertThat(claims.path("sub").asText()).isEqualTo(registration.path("user").path("id").asText());
        assertThat(claims.path("role").asText()).isEqualTo("USER");
        assertThat(claims.path("token_use").asText()).isEqualTo("access");
        assertThat(claims.has("email")).isFalse();
        assertThat(claims.has("password")).isFalse();
        assertThat(claims.has("passwordHash")).isFalse();
        assertThat(claims.has("refreshToken")).isFalse();
    }

    @Test
    void rotatesRefreshTokensAndPreservesTheOriginalSessionExpiry() throws Exception {
        JsonNode original = response(register("person@example.com", randomPassword()));
        MvcResult refreshedResult = refresh(original.path("refreshToken").asText(), 200);
        JsonNode refreshed = response(refreshedResult);

        assertThat(refreshed.path("refreshToken").asText()).isNotEqualTo(original.path("refreshToken").asText());
        assertThat(refreshed.path("accessToken").asText()).isNotEqualTo(original.path("accessToken").asText());
        assertThat(Instant.parse(refreshed.path("refreshExpiresAt").asText()))
                .isEqualTo(Instant.parse(original.path("refreshExpiresAt").asText()));
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM refresh_tokens", Integer.class)).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM refresh_tokens WHERE consumed_at IS NOT NULL",
                Integer.class)).isEqualTo(1);
        assertThat(refreshedResult.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        mockMvc.perform(get("/api/users/me").header(HttpHeaders.AUTHORIZATION, bearer(refreshed)))
                .andExpect(status().isOk());
    }

    @Test
    void replayingAConsumedTokenPermanentlyRevokesItsSession() throws Exception {
        JsonNode original = response(register("person@example.com", randomPassword()));
        JsonNode descendant = response(refresh(original.path("refreshToken").asText(), 200));

        refresh(original.path("refreshToken").asText(), 401);
        refresh(descendant.path("refreshToken").asText(), 401);

        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM refresh_sessions WHERE revoked_at IS NOT NULL",
                Integer.class)).isEqualTo(1);
    }

    @Test
    void refreshesRolesFromCurrentUserData() throws Exception {
        JsonNode original = response(register("person@example.com", randomPassword()));
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE email = 'person@example.com'");

        JsonNode renewed = response(refresh(original.path("refreshToken").asText(), 200));
        String[] jwtParts = renewed.path("accessToken").asText().split("\\.");
        JsonNode claims = jsonMapper.readTree(Base64.getUrlDecoder().decode(jwtParts[1]));

        assertThat(renewed.path("user").path("role").asText()).isEqualTo("ADMIN");
        assertThat(claims.path("role").asText()).isEqualTo("ADMIN");
    }

    @Test
    void logoutRevokesOnlyTheCurrentSessionAndDoesNotInvalidateExistingAccessJwt() throws Exception {
        String password = randomPassword();
        JsonNode first = response(register("person@example.com", password));
        JsonNode second = response(login("person@example.com", password));
        String token = first.path("refreshToken").asText();

        MvcResult logout = mockMvc.perform(post("/api/auth/logout").contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(Map.of("refreshToken", token))))
                .andExpect(status().isNoContent()).andReturn();
        assertThat(logout.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        mockMvc.perform(post("/api/auth/logout").contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(Map.of("refreshToken", token))))
                .andExpect(status().isNoContent());
        refresh(token, 401);
        refresh(second.path("refreshToken").asText(), 200);
        mockMvc.perform(get("/api/users/me").header(HttpHeaders.AUTHORIZATION, bearer(first)))
                .andExpect(status().isOk());
    }

    @Test
    void rejectsExpiredAndUnknownRefreshTokensWithoutReflectingTheirValues() throws Exception {
        JsonNode registered = response(register("person@example.com", randomPassword()));
        jdbcTemplate.update("""
                UPDATE refresh_sessions
                SET created_at = TIMESTAMPTZ '2020-01-01 00:00:00+00',
                    expires_at = TIMESTAMPTZ '2020-01-02 00:00:00+00'
                """);
        String expiredToken = registered.path("refreshToken").asText();
        MvcResult expired = refresh(expiredToken, 401);
        assertThat(expired.getResponse().getContentAsString()).doesNotContain(expiredToken);

        String unknownToken = randomOpaqueToken();
        MvcResult unknown = refresh(unknownToken, 401);
        assertThat(unknown.getResponse().getContentAsString()).doesNotContain(unknownToken);
    }

    @Test
    void simultaneousRefreshesAllowOneRotationAndRevokeTheSessionOnReplay() throws Exception {
        JsonNode registered = response(register("person@example.com", randomPassword()));
        String raw = registered.path("refreshToken").asText();
        String payload = jsonMapper.writeValueAsString(Map.of("refreshToken", raw));
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<MvcResult> first = executor.submit(() -> concurrentRefresh(payload, ready, start));
            Future<MvcResult> second = executor.submit(() -> concurrentRefresh(payload, ready, start));
            try {
                assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            } finally {
                start.countDown();
            }
            MvcResult firstResult = first.get(30, TimeUnit.SECONDS);
            MvcResult secondResult = second.get(30, TimeUnit.SECONDS);
            assertThat(new int[]{firstResult.getResponse().getStatus(), secondResult.getResponse().getStatus()})
                    .containsExactlyInAnyOrder(200, 401);
            JsonNode winner = response(firstResult.getResponse().getStatus() == 200 ? firstResult : secondResult);
            refresh(winner.path("refreshToken").asText(), 401);
        }
    }

    @Test
    void rejectsTamperedAndUnsignedAccessTokens() throws Exception {
        JsonNode registered = response(register("person@example.com", randomPassword()));
        String[] parts = registered.path("accessToken").asText().split("\\.");
        String signature = parts[2];
        String tampered = parts[0] + "." + parts[1] + "." + (signature.charAt(0) == 'A' ? 'B' : 'A') + signature.substring(1);
        unauthorizedAccess(tampered);
        String unsignedHeader = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        unauthorizedAccess(unsignedHeader + "." + parts[1] + ".");
    }

    @Test
    void rejectsExpiredOrNotYetValidAccessTokensEvenWithAValidSignature() throws Exception {
        JsonNode registered = response(register("person@example.com", randomPassword()));
        long userId = registered.path("user").path("id").asLong();
        unauthorizedAccess(signedToken(userId, builder -> builder
                .issuedAt(clock.instant().minusSeconds(120))
                .expiresAt(clock.instant().minusSeconds(1))));
        unauthorizedAccess(signedToken(userId, builder -> builder.notBefore(clock.instant().plusSeconds(120))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"issuer", "audience", "token_use", "subject", "role"})
    void rejectsAccessTokensWithInvalidIdentityClaims(String claim) throws Exception {
        JsonNode registered = response(register("person@example.com", randomPassword()));
        long userId = registered.path("user").path("id").asLong();
        String token = signedToken(userId, builder -> {
            switch (claim) {
                case "issuer" -> builder.issuer("untrusted-issuer");
                case "audience" -> builder.audience(List.of("another-application"));
                case "token_use" -> builder.claim("token_use", "refresh");
                case "subject" -> builder.subject("not-a-user-id");
                case "role" -> builder.claim("role", "SUPER_ADMIN");
                default -> throw new IllegalArgumentException("Unknown test claim");
            }
        });
        unauthorizedAccess(token);
    }

    @Test
    void rejectsAnAccessTokenWhenItsUserNoLongerExists() throws Exception {
        JsonNode registered = response(register("person@example.com", randomPassword()));
        jdbcTemplate.update("DELETE FROM refresh_tokens");
        jdbcTemplate.update("DELETE FROM refresh_sessions");
        jdbcTemplate.update("DELETE FROM users");
        unauthorizedAccess(registered.path("accessToken").asText());
    }

    @Test
    void rejectsMalformedTokenRequestsAndRequiresBearerAuthenticationForTheProfile() throws Exception {
        mockMvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"short\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        mockMvc.perform(post("/api/auth/logout").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/users/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    private MvcResult register(String email, String password) throws Exception {
        return mockMvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(Map.of(
                                "email", email, "password", password, "displayName", "Test user"))))
                .andExpect(status().isCreated()).andReturn();
    }

    private MvcResult login(String email, String password) throws Exception {
        return mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(Map.of("email", email, "password", password))))
                .andExpect(status().isOk()).andReturn();
    }

    private MvcResult failedLogin(String email, String password) throws Exception {
        return mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(Map.of("email", email, "password", password))))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).andReturn();
    }

    private MvcResult refresh(String token, int expectedStatus) throws Exception {
        return mockMvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(Map.of("refreshToken", token))))
                .andExpect(status().is(expectedStatus)).andReturn();
    }

    private MvcResult concurrentRefresh(String payload, CountDownLatch ready, CountDownLatch start) throws Exception {
        ready.countDown();
        if (!start.await(10, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Concurrent refresh did not start in time");
        }
        return mockMvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON).content(payload))
                .andReturn();
    }

    private void unauthorizedAccess(String token) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).andReturn();
        assertThat(result.getResponse().getContentAsString()).doesNotContain(token);
    }

    private String signedToken(long userId, Consumer<JwtClaimsSet.Builder> customizer) {
        Instant now = clock.instant();
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer("city-events-platform")
                .audience(List.of("city-events-mobile"))
                .subject(Long.toString(userId))
                .issuedAt(now)
                .expiresAt(now.plusSeconds(900))
                .id(UUID.randomUUID().toString())
                .claim("role", "USER")
                .claim("token_use", "access");
        customizer.accept(claims);
        return jwtEncoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).type("JWT").build(), claims.build())).getTokenValue();
    }

    private JsonNode response(MvcResult result) throws Exception {
        return jsonMapper.readTree(result.getResponse().getContentAsByteArray());
    }

    private String bearer(JsonNode response) {
        return "Bearer " + response.path("accessToken").asText();
    }

    private static String randomPassword() {
        return UUID.randomUUID().toString();
    }

    private static String randomToken() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }

    private static String randomOpaqueToken() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String sha256(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }
}
