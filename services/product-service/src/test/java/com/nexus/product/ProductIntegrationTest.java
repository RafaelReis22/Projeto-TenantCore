package com.nexus.product;

import com.nexus.product.context.TenantContext;
import com.nexus.product.model.Product;
import com.nexus.product.repository.ProductRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Sobe o Postgres com os mesmos scripts do docker-compose e conecta com o mesmo papel
 * da aplicação. Com um superusuário, o RLS seria ignorado e o teste não provaria nada.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class ProductIntegrationTest {

    private static final String APP_PASSWORD = "senha-de-teste";

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16")
            .withDatabaseName("multi_tenant_db")
            .withUsername("admin")
            .withPassword("password")
            .withEnv("APP_DB_PASSWORD", APP_PASSWORD)
            .withCopyFileToContainer(MountableFile.forHostPath("../../postgres-init"), "/docker-entrypoint-initdb.d");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "app_user");
        registry.add("spring.datasource.password", () -> APP_PASSWORD);
        // Uma única conexão obriga o pool a reaproveitá-la entre Tenants.
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> 1);
    }

    @Autowired
    private ProductRepository repository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private MockMvc mockMvc;

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @Test
    void shouldEnforceTenantIsolation() {
        assertTrue(namesSeenBy("TENANT_A").containsAll(List.of("Iphone 15 (Tenant A)", "Macbook M3 (Tenant A)")));
        assertEquals(List.of("Galaxy S24 (Tenant B)"), namesSeenBy("TENANT_B"));
    }

    @Test
    void shouldReturnNothingWithoutTenant() {
        namesSeenBy("TENANT_A");
        TenantContext.clear();

        assertTrue(repository.findAll().isEmpty());
    }

    @Test
    void shouldRejectWriteIntoAnotherTenant() {
        TenantContext.setTenantId("TENANT_B");

        assertThrows(Exception.class, () -> jdbcTemplate.update(
                "INSERT INTO products (name, price, tenant_id) VALUES ('Invasor', 1, 'TENANT_A')"));
    }

    @Test
    void shouldNotConnectWithARoleThatBypassesRls() {
        Boolean bypasses = jdbcTemplate.queryForObject(
                "SELECT rolsuper OR rolbypassrls FROM pg_roles WHERE rolname = current_user", Boolean.class);

        assertEquals(Boolean.FALSE, bypasses);
    }

    @Test
    void shouldIsolateThroughHttp() throws Exception {
        mockMvc.perform(post("/api/products").with(tenant("TENANT_A"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Teclado\",\"price\":350}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value("TENANT_A"));

        mockMvc.perform(get("/api/products").with(tenant("TENANT_B")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].tenantId").value("TENANT_B"));
    }

    @Test
    void shouldRejectTokenWithoutTenant() throws Exception {
        mockMvc.perform(get("/api/products").with(jwt())).andExpect(status().isForbidden());
    }

    private List<String> namesSeenBy(String tenantId) {
        TenantContext.setTenantId(tenantId);
        return repository.findAll().stream().map(Product::getName).toList();
    }

    private static RequestPostProcessor tenant(String tenantId) {
        return jwt().jwt(token -> token.claim("tenant_id", tenantId));
    }
}
