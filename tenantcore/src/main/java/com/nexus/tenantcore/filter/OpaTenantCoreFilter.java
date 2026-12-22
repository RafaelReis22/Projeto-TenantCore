package com.nexus.tenantcore.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.reactor.circuitbreaker.operator.CircuitBreakerOperator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

/**
 * Pergunta ao OPA se a requisição pode seguir. Só um "allow: true" explícito libera.
 *
 * O Tenant pedido vem do header X-Tenant-ID. Sem ele, vale o Tenant do token.
 */
@Component
public class OpaTenantCoreFilter extends AbstractGatewayFilterFactory<OpaTenantCoreFilter.Config> {

    public static final String TENANT_HEADER = "X-Tenant-ID";

    private static final Logger logger = LoggerFactory.getLogger(OpaTenantCoreFilter.class);
    private static final String POLICY_PATH = "/v1/data/nexus/authz";
    private static final Duration OPA_TIMEOUT = Duration.ofSeconds(2);

    private final WebClient webClient;
    private final CircuitBreaker circuitBreaker;
    private final ObjectMapper objectMapper;

    public OpaTenantCoreFilter(WebClient.Builder webClientBuilder,
                               CircuitBreakerRegistry circuitBreakerRegistry,
                               ObjectMapper objectMapper,
                               @Value("${tenantcore.opa-url}") String opaUrl) {
        super(Config.class);
        this.webClient = webClientBuilder.baseUrl(opaUrl).build();
        this.circuitBreaker = circuitBreakerRegistry.circuitBreaker("opaAuth");
        this.objectMapper = objectMapper;
    }

    @Override
    public GatewayFilter apply(Config config) {
        return (exchange, chain) -> ReactiveSecurityContextHolder.getContext()
                .filter(context -> context.getAuthentication() != null
                        && context.getAuthentication().getPrincipal() instanceof Jwt)
                .map(context -> (Jwt) context.getAuthentication().getPrincipal())
                .flatMap(jwt -> askOpa(exchange.getRequest(), jwt))
                .defaultIfEmpty(Decision.deny("Requisição sem token válido."))
                .flatMap(decision -> decision.allowed()
                        ? chain.filter(withoutTenantHeader(exchange))
                        : reject(exchange.getResponse(), decision.reason()));
    }

    private Mono<Decision> askOpa(ServerHttpRequest request, Jwt jwt) {
        String tokenTenant = textOrEmpty(jwt.getClaimAsString("tenant_id"));
        String requestedTenant = request.getHeaders().getFirst(TENANT_HEADER);

        Map<String, Object> input = Map.of("input", Map.of(
                "user", Map.of("tenant_id", tokenTenant, "role", textOrEmpty(jwt.getClaimAsString("role"))),
                "request", Map.of("method", request.getMethod().name(), "path", request.getPath().value()),
                "resource", Map.of("tenant_id",
                        StringUtils.hasText(requestedTenant) ? requestedTenant : tokenTenant)));

        return webClient.post()
                .uri(POLICY_PATH)
                .bodyValue(input)
                .retrieve()
                .bodyToMono(OpaResponse.class)
                .timeout(OPA_TIMEOUT)
                .transformDeferred(CircuitBreakerOperator.of(circuitBreaker))
                .map(OpaTenantCoreFilter::toDecision)
                // ESPECIALISTA: Por segurança (Fail-Safe), negamos o acesso se o validador cair.
                .onErrorResume(error -> {
                    logger.error("OPA indisponível, acesso negado por segurança. Erro: {}", error.toString());
                    return Mono.just(Decision.deny("Validador de acesso indisponível."));
                });
    }

    private static Decision toDecision(OpaResponse response) {
        OpaResult result = response.result();
        if (result != null && Boolean.TRUE.equals(result.allow())) {
            return Decision.allow();
        }
        return Decision.deny(result != null && result.reason() != null ? result.reason() : "Acesso negado.");
    }

    /** O serviço usa só o Tenant do token, então o header do cliente não passa adiante. */
    private static ServerWebExchange withoutTenantHeader(ServerWebExchange exchange) {
        return exchange.mutate()
                .request(request -> request.headers(headers -> headers.remove(TENANT_HEADER)))
                .build();
    }

    private Mono<Void> reject(ServerHttpResponse response, String reason) {
        response.setStatusCode(HttpStatus.FORBIDDEN);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        return response.writeWith(Mono.fromCallable(() -> toBuffer(response, reason)));
    }

    private DataBuffer toBuffer(ServerHttpResponse response, String reason) throws Exception {
        String body = objectMapper.writeValueAsString(Map.of("layer", "opa", "reason", reason));
        return response.bufferFactory().wrap(body.getBytes(StandardCharsets.UTF_8));
    }

    private static String textOrEmpty(String value) {
        return value == null ? "" : value;
    }

    private record Decision(boolean allowed, String reason) {
        static Decision allow() {
            return new Decision(true, null);
        }

        static Decision deny(String reason) {
            return new Decision(false, reason);
        }
    }

    private record OpaResponse(OpaResult result) {}

    private record OpaResult(Boolean allow, String reason) {}

    public static class Config {}
}
