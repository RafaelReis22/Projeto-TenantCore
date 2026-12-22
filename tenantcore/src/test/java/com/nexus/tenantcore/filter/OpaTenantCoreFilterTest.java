package com.nexus.tenantcore.filter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpaTenantCoreFilterTest {

    private static final String ALLOW = "{\"result\":{\"allow\":true}}";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AtomicReference<String> sentToOpa = new AtomicReference<>();
    private final AtomicReference<ServerWebExchange> forwarded = new AtomicReference<>();

    @Test
    void forwardsWhenOpaAllowsAndDropsTenantHeader() throws Exception {
        MockServerWebExchange exchange = send(200, ALLOW, "TENANT_A", "TENANT_A");

        assertNotNull(forwarded.get());
        assertNull(forwarded.get().getRequest().getHeaders().getFirst(OpaTenantCoreFilter.TENANT_HEADER));
        assertNull(exchange.getResponse().getStatusCode());
    }

    @Test
    void comparesTokenTenantWithRequestedTenant() throws Exception {
        send(200, ALLOW, "TENANT_B", "TENANT_A");

        JsonNode input = objectMapper.readTree(sentToOpa.get()).get("input");
        assertEquals("TENANT_B", input.at("/user/tenant_id").asText());
        assertEquals("TENANT_A", input.at("/resource/tenant_id").asText());
        assertEquals("GET", input.at("/request/method").asText());
    }

    @Test
    void rejectsWithReasonWhenOpaDenies() throws Exception {
        MockServerWebExchange exchange = send(200,
                "{\"result\":{\"allow\":false,\"reason\":\"motivo\"}}", "TENANT_B", "TENANT_A");

        assertRejected(exchange);
        assertTrue(exchange.getResponse().getBodyAsString().block().contains("\"reason\":\"motivo\""));
    }

    @Test
    void rejectsWhenPolicyIsMissingOrOpaFails() throws Exception {
        assertRejected(send(200, "{}", "TENANT_A", null));
        assertRejected(send(500, "erro", "TENANT_A", null));
    }

    @Test
    void rejectsRequestWithoutToken() {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/products"));

        filter("http://localhost:1").apply(new OpaTenantCoreFilter.Config())
                .filter(exchange, this::forward).block();

        assertRejected(exchange);
    }

    /** O filtro já existiu sem estar em nenhuma rota. Este teste impede que isso volte. */
    @Test
    void everyRouteGoesThroughOpa() throws Exception {
        var config = new YamlPropertySourceLoader().load("base", new ClassPathResource("application.yml")).get(0);
        int route = 0;
        while (config.getProperty("spring.cloud.gateway.routes[" + route + "].id") != null) {
            assertEquals("OpaTenantCoreFilter",
                    String.valueOf(config.getProperty("spring.cloud.gateway.routes[" + route + "].filters[0].name")));
            route++;
        }
        assertTrue(route > 0);

        var docker = new YamlPropertySourceLoader().load("docker", new ClassPathResource("application-docker.yml")).get(0);
        assertNull(docker.getProperty("spring.cloud.gateway.routes[0].id"));
    }

    private MockServerWebExchange send(int opaStatus, String opaBody, String tokenTenant, String requestedTenant) {
        forwarded.set(null);
        DisposableServer opa = HttpServer.create().port(0).route(routes -> routes.post("/v1/data/nexus/authz",
                (request, response) -> request.receive().aggregate().asString().doOnNext(sentToOpa::set)
                        .then(response.status(opaStatus).header("Content-Type", "application/json")
                                .sendString(Mono.just(opaBody)).then()))).bindNow();
        try {
            var request = MockServerHttpRequest.get("/api/products");
            if (requestedTenant != null) {
                request.header(OpaTenantCoreFilter.TENANT_HEADER, requestedTenant);
            }
            MockServerWebExchange exchange = MockServerWebExchange.from(request);
            Jwt jwt = Jwt.withTokenValue("token").header("alg", "none")
                    .claim("tenant_id", tokenTenant).claim("role", "ADMIN").build();

            filter("http://localhost:" + opa.port()).apply(new OpaTenantCoreFilter.Config())
                    .filter(exchange, this::forward)
                    .contextWrite(ReactiveSecurityContextHolder.withAuthentication(new JwtAuthenticationToken(jwt)))
                    .block();
            return exchange;
        } finally {
            opa.disposeNow();
        }
    }

    private Mono<Void> forward(ServerWebExchange exchange) {
        forwarded.set(exchange);
        return Mono.empty();
    }

    private void assertRejected(MockServerWebExchange exchange) {
        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        assertNull(forwarded.get());
        assertFalse(exchange.getResponse().getBodyAsString().block().isBlank());
    }

    private OpaTenantCoreFilter filter(String opaUrl) {
        return new OpaTenantCoreFilter(WebClient.builder(), CircuitBreakerRegistry.ofDefaults(), objectMapper, opaUrl);
    }
}
