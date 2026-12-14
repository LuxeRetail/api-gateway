package com.luxeretail.apigateway.security;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

/**
 * Refuses a delete while another service still depends on the record. The owning
 * service cannot see that data, so the check is made here before forwarding.
 */
@Configuration
public class DeletionGuard {
    private static final Pattern PRODUCT = Pattern.compile("/api/products/([^/]+)(?:/variants/([^/]+))?/?");
    private static final Pattern CUSTOMER = Pattern.compile("/api/users/customers/([^/]+)/?");

    private interface GuardFilter extends GlobalFilter, Ordered {
        @Override default int getOrder() { return 0; }
    }

    @Bean
    GlobalFilter deletionChecks(WebClient.Builder builder,
            @Value("${PRODUCT_SERVICE_URL:http://localhost:8082}") String products,
            @Value("${INVENTORY_SERVICE_URL:http://localhost:8083}") String inventory,
            @Value("${ORDER_SERVICE_URL:http://localhost:8084}") String orders) {
        WebClient client = builder.build();
        return (GuardFilter) (exchange, chain) -> {
            if (exchange.getRequest().getMethod() != HttpMethod.DELETE) { return chain.filter(exchange); }
            String path = exchange.getRequest().getPath().value();
            var product = PRODUCT.matcher(path);
            if (product.matches() && !"categories".equals(product.group(1))) {
                return stockCheck(client, products, inventory, exchange, chain, product.group(1), product.group(2));
            }
            var customer = CUSTOMER.matcher(path);
            if (customer.matches()) { return orderCheck(client, orders, exchange, chain, customer.group(1)); }
            return chain.filter(exchange);
        };
    }

    private Mono<Void> stockCheck(WebClient client, String products, String inventory, ServerWebExchange exchange,
                                  GatewayFilterChain chain, String productId, String sku) {
        Mono<List<String>> skus = sku != null
                ? Mono.just(List.of(sku))
                : get(client, products + "/api/products/{id}", productId).map(product -> {
                    var found = new ArrayList<String>();
                    product.path("variants").forEach(variant -> found.add(variant.path("sku").asText()));
                    return found;
                });
        return skus.zipWith(get(client, inventory + "/api/inventory/stock"), (wanted, stock) -> {
                    var lookup = new HashSet<>(wanted);
                    for (JsonNode row : stock) {
                        if (lookup.contains(row.path("sku").asText())
                                && (row.path("onHandQty").asInt() > 0 || row.path("reservedQty").asInt() > 0)) {
                            return true;
                        }
                    }
                    return false;
                })
                .onErrorMap(DeletionGuard::unavailable)
                .flatMap(inStock -> inStock
                        ? refuse(exchange, "Stock remains for this item. Set its stock to zero first.")
                        : chain.filter(exchange));
    }

    private Mono<Void> orderCheck(WebClient client, String orders, ServerWebExchange exchange,
                                  GatewayFilterChain chain, String customerId) {
        // Only an administrator may delete, so nobody else learns whether a customer has orders.
        return exchange.getPrincipal().cast(JwtAuthenticationToken.class).flatMap(authentication -> {
            if (!BusinessAuthorizationFilter.hasRole(authentication.getToken().getClaims(), "ADMIN")) {
                return Mono.error(new ResponseStatusException(HttpStatus.FORBIDDEN));
            }
            return get(client, orders + "/api/orders?customerId={id}", customerId)
                    .map(found -> !found.isEmpty())
                    .onErrorMap(DeletionGuard::unavailable)
                    .flatMap(hasOrders -> hasOrders
                            ? refuse(exchange, "This customer has orders and cannot be deleted.")
                            : chain.filter(exchange));
        });
    }

    private static Mono<JsonNode> get(WebClient client, String uri, Object... variables) {
        return client.get().uri(uri, variables).retrieve().bodyToMono(JsonNode.class).timeout(Duration.ofSeconds(5));
    }

    /** A missing record stays a 404; any other failure must not allow the delete. */
    private static Throwable unavailable(Throwable error) {
        if (error instanceof WebClientResponseException.NotFound) {
            return new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Could not check whether the record is in use");
    }

    private static Mono<Void> refuse(ServerWebExchange exchange, String detail) {
        var response = exchange.getResponse();
        response.setStatusCode(HttpStatus.CONFLICT);
        response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        byte[] body = ("{\"status\":409,\"detail\":\"" + detail + "\"}").getBytes(StandardCharsets.UTF_8);
        return response.writeWith(Mono.just(response.bufferFactory().wrap(body)));
    }
}
