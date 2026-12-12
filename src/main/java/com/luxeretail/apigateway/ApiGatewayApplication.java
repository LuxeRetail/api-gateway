package com.luxeretail.apigateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.gateway.config.HttpClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import java.time.Duration;

@SpringBootApplication
public class ApiGatewayApplication {
    @Bean
    @Profile("docker")
    HttpClientCustomizer dockerServiceDiscovery() {
        // Docker can assign new addresses when stopped containers start again.
        return client -> client.resolver(resolver -> resolver
                .cacheMaxTimeToLive(Duration.ofSeconds(5))
                .cacheNegativeTimeToLive(Duration.ZERO));
    }

    public static void main(String[] args) {
        SpringApplication.run(ApiGatewayApplication.class, args);
    }
}
