package com.luxeretail.apigateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.luxeretail.apigateway.security.SecurityConfig;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "app.security.mode=local",
                "app.cors.allowed-origins=http://localhost:3000"
        }
)
class ApiGatewaySecurityTest {

    @LocalServerPort
    private int port;

    private WebTestClient webTestClient;

    @BeforeEach
    void setUp() {
        this.webTestClient = WebTestClient.bindToServer()
                .baseUrl("http://localhost:" + port)
                .build();
    }

    @Test
    void healthEndpoint_isPublic() {
        webTestClient.get()
                .uri("/actuator/health")
                .exchange()
                .expectStatus().isOk();
    }

    @Test
    void protectedRoutes_returnUnauthorizedWithoutJwt() {
        webTestClient.get()
                .uri("/api/users/me")
                .exchange()
                .expectStatus().isUnauthorized();

        webTestClient.post()
                .uri("/api/products")
                .exchange()
                .expectStatus().isUnauthorized();

        webTestClient.get()
                .uri("/api/orders")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void publicProductGet_isNotBlockedBySecurity() {
        webTestClient.get()
                .uri("/api/products")
                .exchange()
                .expectStatus().value(status -> assertThat(status).isNotEqualTo(401));
    }

    @Test
    void unpublishedProductListing_requiresSignIn() {
        webTestClient.get()
                .uri("/api/products?storefront=false")
                .exchange()
                .expectStatus().isUnauthorized();

        webTestClient.get()
                .uri("/api/products?storefront=FALSE&status=DRAFT")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void corsPreflight_allowsConfiguredOrigin() {
        webTestClient.options()
                .uri("/api/users/me")
                .header(HttpHeaders.ORIGIN, "http://localhost:3000")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "Authorization")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:3000");
    }

    @Test
    void checkoutPreflight_allowsRequiredBusinessHeaders() {
        webTestClient.options().uri("/api/orders")
                .header(HttpHeaders.ORIGIN, "http://localhost:3000")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS,
                        "Authorization,Content-Type,X-Customer-Id,Idempotency-Key,X-Correlation-Id,traceparent,tracestate")
                .exchange().expectStatus().isOk()
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:3000");
    }

    @Test
    void cognitoValidator_validatesClientIdAndTokenUse() {
        String userClientId = "msfgcttasq0bfook4ii9d95sg";
        String m2mClientId = "m2m-notification-client";
        OAuth2TokenValidator<Jwt> validator = SecurityConfig.cognitoTokenValidator(userClientId, m2mClientId);

        Jwt validAccess = Jwt.withTokenValue("tok")
                .header("alg", "RS256")
                .subject("sub-1")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .claim("token_use", "access")
                .claim("client_id", userClientId)
                .build();

        Jwt validM2m = Jwt.withTokenValue("tok")
                .header("alg", "RS256")
                .subject(m2mClientId)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .claim("token_use", "access")
                .claim("client_id", m2mClientId)
                .claim("scope", "luxeretail-users/customers.read")
                .build();

        Jwt invalidClient = Jwt.withTokenValue("tok")
                .header("alg", "RS256")
                .subject("sub-1")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .claim("token_use", "id")
                .audience(List.of("wrong-client"))
                .build();

        assertThat(validator.validate(validAccess).hasErrors()).isFalse();
        assertThat(validator.validate(validM2m).hasErrors()).isFalse();
        assertThat(validator.validate(invalidClient).hasErrors()).isTrue();
    }
}
