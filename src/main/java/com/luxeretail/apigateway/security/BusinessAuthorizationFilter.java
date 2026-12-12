package com.luxeretail.apigateway.security;

import java.time.Duration;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;

/** Authorization at the public boundary; internal services remain on the private network. */
@Configuration
public class BusinessAuthorizationFilter {
    private interface EarlyGlobalFilter extends GlobalFilter, org.springframework.core.Ordered {
        @Override default int getOrder() { return -1; }
    }
    @Bean
    GlobalFilter businessAuthorization(WebClient.Builder builder,
            @Value("${USER_SERVICE_URL:http://localhost:8081}") String users,
            @Value("${ORDER_SERVICE_URL:http://localhost:8084}") String orders) {
        WebClient client = builder.build();
        return (EarlyGlobalFilter) (exchange, chain) -> {
            String path = exchange.getRequest().getPath().value();
            boolean order = path.equals("/api/orders") || path.startsWith("/api/orders/");
            boolean inventory = path.equals("/api/inventory") || path.startsWith("/api/inventory/");
            boolean catalogWrite = (path.equals("/api/products") || path.startsWith("/api/products/"))
                    && exchange.getRequest().getMethod() != HttpMethod.GET;
            if (!order && !inventory && !catalogWrite) { return chain.filter(exchange); }
            return exchange.getPrincipal().cast(JwtAuthenticationToken.class).flatMap(authentication -> {
                var jwt = authentication.getToken();
                if (hasRole(jwt.getClaims(), "ADMIN", "STAFF")) { return chain.filter(exchange); }
                if (!order) {
                    if (inventory && hasRole(jwt.getClaims(), "SERVICE")) { return chain.filter(exchange); }
                    return Mono.error(new ResponseStatusException(HttpStatus.FORBIDDEN));
                }
                return client.get().uri(users + "/api/users/me")
                        .headers(headers -> headers.setBearerAuth(jwt.getTokenValue()))
                        .retrieve().bodyToMono(com.fasterxml.jackson.databind.JsonNode.class)
                        .timeout(Duration.ofSeconds(5))
                        .flatMap(me -> {
                            String customer = me.path("customerProfile").path("customerId").asText("");
                            if (customer.isBlank() || !"ACTIVE".equals(me.path("principal").path("status").asText())) {
                                return Mono.error(new ResponseStatusException(HttpStatus.FORBIDDEN));
                            }
                            var request = exchange.getRequest().mutate().headers(headers -> headers.set("X-Customer-Id", customer));
                            if (path.equals("/api/orders")) {
                                if (exchange.getRequest().getMethod() == HttpMethod.GET) {
                                    request.uri(UriComponentsBuilder.fromUri(exchange.getRequest().getURI())
                                            .replaceQueryParam("customerId", customer).build(true).toUri());
                                }
                                return chain.filter(exchange.mutate().request(request.build()).build());
                            }
                            String id = path.substring("/api/orders/".length()).split("/")[0];
                            try { java.util.UUID.fromString(id); }
                            catch (IllegalArgumentException invalid) { return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST)); }
                            return client.get().uri(orders + "/api/orders/" + id)
                                    .headers(headers -> headers.setBearerAuth(jwt.getTokenValue()))
                                    .retrieve()
                                    .bodyToMono(com.fasterxml.jackson.databind.JsonNode.class).timeout(Duration.ofSeconds(5))
                                    .flatMap(snapshot -> customer.equals(snapshot.path("customerId").asText())
                                            ? chain.filter(exchange.mutate().request(request.build()).build())
                                            : Mono.error(new ResponseStatusException(HttpStatus.FORBIDDEN)));
                        }).onErrorMap(error -> !(error instanceof ResponseStatusException),
                                error -> new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Authorization dependency unavailable"));
            });
        };
    }

    static boolean hasRole(Map<String, Object> claims, String... roles) {
        Set<String> allowed = Set.of(roles);
        for (String claim : new String[]{"roles", "cognito:groups"}) {
            if (claims.get(claim) instanceof Collection<?> values && values.stream()
                    .anyMatch(value -> allowed.contains(String.valueOf(value).replaceFirst("^ROLE_", "").toUpperCase(java.util.Locale.ROOT)))) { return true; }
        }
        return false;
    }
}
