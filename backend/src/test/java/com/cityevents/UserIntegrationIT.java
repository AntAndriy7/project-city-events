package com.cityevents;

import com.cityevents.entity.User;
import com.cityevents.entity.UserRole;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.stream.Stream;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@ActiveProfiles("test")
@Transactional
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        useMainMethod = SpringBootTest.UseMainMethod.ALWAYS
)
class UserIntegrationIT {

    private static final String TEST_HASH = "test-hash-not-a-real-credential";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7")
            .withDatabaseName("city_events_users_test")
            .withUsername("city_events_users_test")
            .withPassword(UUID.randomUUID().toString());

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void persistsAndReadsANormalizedRegularUser() {
        User user = new User(" \tPerson@Example.COM\n", TEST_HASH, " Андрій ");
        entityManager.persist(user);
        entityManager.flush();
        entityManager.clear();

        User saved = entityManager.find(User.class, user.getId());

        assertThat(saved.getId()).isPositive();
        assertThat(saved.getEmail()).isEqualTo("person@example.com");
        assertThat(saved.getPasswordHash()).isEqualTo(TEST_HASH);
        assertThat(saved.getDisplayName()).isEqualTo("Андрій");
        assertThat(saved.getRole()).isEqualTo(UserRole.USER);
        assertThat(saved.getCreatedAt()).isNotNull();
        assertThat(saved.getUpdatedAt()).isAfterOrEqualTo(saved.getCreatedAt());
    }

    @Test
    void updatesTheDisplayNameAndUpdateTimestampWhilePreservingTheCreationTimestamp() {
        Instant originalTimestamp = Instant.parse("2020-01-01T00:00:00Z");
        Long userId = jdbcTemplate.queryForObject("""
                INSERT INTO users (email, password_hash, display_name, created_at, updated_at)
                VALUES ('rename@example.com', ?, 'Original name',
                        TIMESTAMPTZ '2020-01-01 00:00:00+00', TIMESTAMPTZ '2020-01-01 00:00:00+00')
                RETURNING id
                """, Long.class, TEST_HASH);
        User user = entityManager.find(User.class, userId);

        user.updateDisplayName(" Нове ім'я ");
        entityManager.flush();
        entityManager.clear();

        User updated = entityManager.find(User.class, userId);
        assertThat(updated.getDisplayName()).isEqualTo("Нове ім'я");
        assertThat(updated.getCreatedAt()).isEqualTo(originalTimestamp);
        assertThat(updated.getUpdatedAt()).isAfter(originalTimestamp);
    }

    @Test
    void rejectsDuplicateNormalizedEmailsInTheDatabase() {
        User user = new User(" Person@Example.COM ", TEST_HASH, "First user");
        entityManager.persist(user);
        entityManager.flush();

        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO users (email, password_hash, display_name)
                VALUES ('person@example.com', ?, 'Duplicate user')
                """, TEST_HASH)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void appliesDatabaseDefaultsAndMapsTheAdministratorRoleAsAString() {
        Long regularUserId = jdbcTemplate.queryForObject("""
                INSERT INTO users (email, password_hash, display_name)
                VALUES ('regular@example.com', ?, 'Regular user')
                RETURNING id
                """, Long.class, TEST_HASH);
        Long adminId = jdbcTemplate.queryForObject("""
                INSERT INTO users (email, password_hash, display_name, role)
                VALUES ('admin@example.com', ?, 'Administrator', 'ADMIN')
                RETURNING id
                """, Long.class, TEST_HASH);

        User regularUser = entityManager.find(User.class, regularUserId);
        assertThat(regularUser.getRole()).isEqualTo(UserRole.USER);
        assertThat(regularUser.getCreatedAt()).isNotNull();
        assertThat(regularUser.getUpdatedAt()).isNotNull();
        assertThat(entityManager.find(User.class, adminId).getRole()).isEqualTo(UserRole.ADMIN);
    }

    @Test
    void recordsTheUsersMigrationWithoutSeedingAccounts() {
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM databasechangelog
                WHERE id = '002-create-users' AND author = 'cityevents'
                """, Integer.class)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM users", Integer.class)).isZero();
    }

    @ParameterizedTest
    @MethodSource("invalidUsers")
    void rejectsInvalidUserDataInTheDatabase(String email, String passwordHash,
                                            String displayName, String role) {
        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO users (email, password_hash, display_name, role)
                VALUES (?, ?, ?, ?)
                """, email, passwordHash, displayName, role))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private static Stream<Arguments> invalidUsers() {
        return Stream.of(
                Arguments.of(null, TEST_HASH, "Name", "USER"),
                Arguments.of("", TEST_HASH, "Name", "USER"),
                Arguments.of("MixedCase@example.com", TEST_HASH, "Name", "USER"),
                Arguments.of(" user@example.com ", TEST_HASH, "Name", "USER"),
                Arguments.of("\tuser@example.com\n", TEST_HASH, "Name", "USER"),
                Arguments.of("user@example.com", null, "Name", "USER"),
                Arguments.of("user@example.com", "   ", "Name", "USER"),
                Arguments.of("user@example.com", "\t\n", "Name", "USER"),
                Arguments.of("user@example.com", TEST_HASH, null, "USER"),
                Arguments.of("user@example.com", TEST_HASH, "   ", "USER"),
                Arguments.of("user@example.com", TEST_HASH, "\t\n", "USER"),
                Arguments.of("user@example.com", TEST_HASH, "Name", null),
                Arguments.of("user@example.com", TEST_HASH, "Name", "ORGANIZER")
        );
    }
}
