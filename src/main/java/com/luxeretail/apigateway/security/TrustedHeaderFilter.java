package com.luxeretail.apigateway.security;

import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Removes identity headers supplied by the client before any business filter runs.
 *
 * <p>{@code X-Customer-Id} is an internal trust header that downstream services
 * treat as authoritative. The gateway derived it from the validated JWT in
 * {@link BusinessAuthorizationFilter}; a client must never be able to choose it.</p>
 */
@Configuration
public class TrustedHeaderFilter {

    public static final String CUSTOMER_ID = "X-Customer-Id";

    @Bean
    GlobalFilter removeUntrustedIdentityHeaders() {
        return new RemoveUntrustedIdentityHeaders();
    }

    static final class RemoveUntrustedIdentityHeaders implements GlobalFilter, Ordered {

        @Override
        public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
            ServerWebExchange sanitized = exchange.mutate()
                    .request(exchange.getRequest().mutate()
                            .headers(headers -> headers.remove(CUSTOMER_ID))
                            .build())
                    .build();
            return chain.filter(sanitized);
        }

        @Override
        public int getOrder() {
            return -2;
        }
    }
}
