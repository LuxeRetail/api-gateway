package com.luxeretail.apigateway.security;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;

@Configuration
@EnableWebFluxSecurity
public class SecurityConfig {

    @Bean
    public SecurityWebFilterChain securityWebFilterChain(
            ServerHttpSecurity http,
            CorsConfigurationSource corsConfigurationSource,
            @Value("${app.security.mode:cognito}") String securityMode) {
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .authorizeExchange(exchanges -> {
                    exchanges.pathMatchers(HttpMethod.OPTIONS, "/**").permitAll();
                    exchanges.pathMatchers("/actuator/health", "/actuator/health/**", "/health/**").permitAll();
                    exchanges.matchers(exchange -> CatalogVisibility.isUnpublishedRead(exchange.getRequest())
                            ? ServerWebExchangeMatcher.MatchResult.match()
                            : ServerWebExchangeMatcher.MatchResult.notMatch()).authenticated();
                    exchanges.pathMatchers(HttpMethod.GET, "/api/products", "/api/products/**").permitAll();
                    if ("local".equalsIgnoreCase(securityMode)) {
                        exchanges.pathMatchers(HttpMethod.POST, "/api/users/auth/dev-token").permitAll();
                    }
                    exchanges.anyExchange().authenticated();
                })
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(Customizer.withDefaults()))
                .build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource(
            @Value("${app.cors.allowed-origins:http://localhost:3000}") String allowedOrigins) {
        List<String> origins = Arrays.stream(allowedOrigins.split(","))
                .map(String::trim)
                .filter(s -> !s.isBlank())
                .toList();

        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(origins);
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Requested-With",
                "X-Customer-Id", "Idempotency-Key", "X-Correlation-Id", "traceparent", "tracestate"));
        config.setExposedHeaders(List.of("Location"));
        config.setAllowCredentials(true);
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    @Bean
    @ConditionalOnProperty(name = "app.security.mode", havingValue = "cognito", matchIfMissing = true)
    public ReactiveJwtDecoder cognitoReactiveJwtDecoder(
            @Value("${app.security.cognito.issuer-uri}") String issuerUri,
            @Value("${app.security.cognito.client-id:}") String userClientId,
            @Value("${app.security.cognito.m2m-client-id:}") String m2mClientId) {
        NimbusReactiveJwtDecoder decoder = NimbusReactiveJwtDecoder.withIssuerLocation(issuerUri).build();
        OAuth2TokenValidator<Jwt> withIssuer = JwtValidators.createDefaultWithIssuer(issuerUri);
        decoder.setJwtValidator(
                new DelegatingOAuth2TokenValidator<>(withIssuer, cognitoTokenValidator(userClientId, m2mClientId)));
        return decoder;
    }

    public static OAuth2TokenValidator<Jwt> cognitoTokenValidator(String userClientId, String m2mClientId) {
        Set<String> allowedClients = new LinkedHashSet<>();
        addNonBlank(allowedClients, userClientId);
        addNonBlank(allowedClients, m2mClientId);

        return jwt -> {
            String tokenUse = jwt.getClaimAsString("token_use");
            if (!"access".equals(tokenUse) && !"id".equals(tokenUse)) {
                return OAuth2TokenValidatorResult.failure(
                        new OAuth2Error("invalid_token", "Cognito token_use must be 'access' or 'id'", null));
            }
            if (!allowedClients.isEmpty()) {
                String clientId = jwt.getClaimAsString("client_id");
                List<String> audience = jwt.getAudience();
                boolean matchesClient = (clientId != null && allowedClients.contains(clientId))
                        || (audience != null && audience.stream().anyMatch(allowedClients::contains));
                if (!matchesClient) {
                    return OAuth2TokenValidatorResult.failure(
                            new OAuth2Error("invalid_token", "Token was not issued for an allowed Cognito App Client",
                                    null));
                }
            }
            return OAuth2TokenValidatorResult.success();
        };
    }

    private static void addNonBlank(Set<String> target, String value) {
        if (value != null && !value.isBlank()) {
            for (String item : value.split(",")) {
                if (!item.isBlank()) {
                    target.add(item.trim());
                }
            }
        }
    }

    @Bean
    @ConditionalOnProperty(name = "app.security.mode", havingValue = "local")
    public ReactiveJwtDecoder localReactiveJwtDecoder(@Value("${app.security.local-jwt.secret}") String secret) {
        SecretKey key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        return NimbusReactiveJwtDecoder.withSecretKey(key)
                .macAlgorithm(MacAlgorithm.HS256)
                .build();
    }
}
