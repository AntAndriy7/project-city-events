package com.cityevents;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@ActiveProfiles("test")
@AutoConfigureMockMvc
@SpringBootTest(useMainMethod = SpringBootTest.UseMainMethod.ALWAYS)
class CatalogIntegrationIT {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7")
            .withDatabaseName("city_events_catalog_test")
            .withUsername("city_events_catalog_test")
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
    private JdbcTemplate jdbcTemplate;

    @Test
    void listsSeededCategoriesInDisplayOrder() throws Exception {
        mockMvc.perform(get("/api/categories"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$[*].code", contains(
                        "music", "it", "board-games", "sports", "volunteering", "education", "other")))
                .andExpect(jsonPath("$[0].id").isNumber())
                .andExpect(jsonPath("$[0].name").value("Концерти та музичні заходи"))
                .andExpect(jsonPath("$[0].sortOrder").doesNotExist());
    }

    @Test
    void listsTagsInCodeOrderWithoutDuplicatingSharedTags() throws Exception {
        String response = mockMvc.perform(get("/api/tags"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        List<String> codes = JsonPath.read(response, "$[*].code");

        assertThat(codes).isSorted().doesNotHaveDuplicates()
                .contains("artificial-intelligence", "flutter", "jazz", "running");
    }

    @Test
    void filtersTagsByCategoryAndPreservesAllCategoriesOfASharedTag() throws Exception {
        Long itId = categoryId("it");
        Long educationId = categoryId("education");
        String response = mockMvc.perform(get("/api/tags").param("categoryId", itId.toString()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        List<String> codes = JsonPath.read(response, "$[*].code");
        List<Number> sharedCategoryIds = JsonPath.read(response,
                "$[?(@.code == 'artificial-intelligence')].categoryIds[*]");

        assertThat(codes).containsExactly("artificial-intelligence", "flutter", "java");
        assertThat(sharedCategoryIds.stream().map(Number::longValue).toList())
                .containsExactlyInAnyOrder(itId, educationId);
    }

    @Test
    @Transactional
    void returnsAnEmptyListForAnExistingCategoryWithoutTags() throws Exception {
        Long emptyCategoryId = jdbcTemplate.queryForObject("""
                INSERT INTO categories (code, name, sort_order)
                VALUES ('test-empty', 'Empty test category', 999)
                RETURNING id
                """, Long.class);

        mockMvc.perform(get("/api/tags").param("categoryId", emptyCategoryId.toString()))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));
    }

    @Test
    void returnsProblemDetailsForAnUnknownCategory() throws Exception {
        mockMvc.perform(get("/api/tags").param("categoryId", Long.toString(Long.MAX_VALUE)))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.title").value("Not Found"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "abc", "9223372036854775808"})
    void rejectsInvalidCategoryIds(String categoryId) throws Exception {
        mockMvc.perform(get("/api/tags").param("categoryId", categoryId))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void databaseRejectsDuplicateCodesAndInvalidCategoryTagLinks() {
        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO categories (code, name, sort_order) VALUES ('music', 'Duplicate', 999)
                """)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO tags (code, name) VALUES ('jazz', 'Duplicate')
                """)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO category_tags (category_id, tag_id)
                SELECT category_id, tag_id FROM category_tags LIMIT 1
                """)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO category_tags (category_id, tag_id) VALUES (?, ?)
                """, categoryId("music"), Long.MAX_VALUE))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private Long categoryId(String code) {
        return jdbcTemplate.queryForObject("SELECT id FROM categories WHERE code = ?", Long.class, code);
    }
}
