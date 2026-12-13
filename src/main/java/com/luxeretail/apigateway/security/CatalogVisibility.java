package com.luxeretail.apigateway.security;

import java.util.Locale;
import java.util.Set;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.reactive.ServerHttpRequest;

/** Identifies catalog reads that go beyond the public storefront and therefore need a staff role. */
final class CatalogVisibility {
    private static final Set<String> FALSE_VALUES = Set.of("false", "0", "no", "off");

    private CatalogVisibility() {
    }

    static boolean isCatalogPath(String path) {
        return path.equals("/api/products") || path.startsWith("/api/products/");
    }

    /** True for a product listing that asks for anything other than published storefront items. */
    static boolean isUnpublishedRead(ServerHttpRequest request) {
        if (request.getMethod() != HttpMethod.GET || !isCatalogPath(request.getPath().value())) {
            return false;
        }
        String storefront = request.getQueryParams().getFirst("storefront");
        return storefront != null && FALSE_VALUES.contains(storefront.trim().toLowerCase(Locale.ROOT));
    }
}
