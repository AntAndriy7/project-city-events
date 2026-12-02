package com.cityevents;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@ActiveProfiles("test")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        useMainMethod = SpringBootTest.UseMainMethod.ALWAYS
)
class DatabaseIntegrationIT {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7")
            .withDatabaseName("city_events_test")
            .withUsername("city_events_test")
            .withPassword(UUID.randomUUID().toString());

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void executesJpaQueriesInUtcAgainstTheIsolatedPostgresDatabase() {
        try (EntityManager entityManager = entityManagerFactory.createEntityManager()) {
            Object databaseName = entityManager.createNativeQuery("SELECT current_database()", String.class)
                    .getSingleResult();

            assertThat(databaseName).isEqualTo(POSTGRES.getDatabaseName());
            assertThat(entityManager.createNativeQuery("SELECT current_setting('TimeZone')", String.class)
                    .getSingleResult()).isEqualTo("UTC");
        }
    }

    @Test
    void initializesLiquibaseHistoryAndReleasesTheMigrationLock() {
        Integer historyTableCount = jdbcTemplate.queryForObject("""
                SELECT count(*)
                FROM information_schema.tables
                WHERE table_schema = current_schema()
                  AND table_name = 'databasechangelog'
                """, Integer.class);
        Integer migrationLockCount = jdbcTemplate.queryForObject("""
                SELECT count(*)
                FROM databasechangeloglock
                WHERE locked = true
                """, Integer.class);

        assertThat(historyTableCount).isEqualTo(1);
        assertThat(migrationLockCount).isZero();
    }
}
