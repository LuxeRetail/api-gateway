package com.luxeretail.apigateway.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

class TrustedHeaderFilterTest {

    @Test
    void removesClientSuppliedCustomerHeaderBeforeForwarding() {
        var filter = new TrustedHeaderFilter.RemoveUntrustedIdentityHeaders();
        var exchange = MockServerWebExchange.from(MockServerHttpRequest
                .post("/api/orders")
                .header(TrustedHeaderFilter.CUSTOMER_ID, "attacker-chosen-customer")
                .header("Authorization", "Bearer token"));

        AtomicReference<ServerWebExchange> forwarded = new AtomicReference<>();
        filter.filter(exchange, sanitized -> {
            forwarded.set(sanitized);
            return Mono.empty();
        }).block();

        assertThat(forwarded.get()).isNotNull();
        assertThat(forwarded.get().getRequest().getHeaders().containsKey(TrustedHeaderFilter.CUSTOMER_ID)).isFalse();
        assertThat(forwarded.get().getRequest().getHeaders().getFirst("Authorization")).isEqualTo("Bearer token");
    }
}
