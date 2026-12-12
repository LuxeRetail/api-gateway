# API gateway

The gateway listens on http://localhost:8080. It forwards `/api/products` and every
`/api/products/**` request unchanged to product-service, including category and variant APIs.
Product-service owns domain validation and DynamoDB persistence; the gateway only routes requests.

From `C:\Users\shyam\Desktop\LuxeRetail\infrastructure-service` in PowerShell, with product-service and DynamoDB already running:

```powershell
docker compose up -d --build --no-deps api-gateway
```

For a fresh local start, apply service-owned migrations explicitly:

```powershell
docker compose up -d product-db
docker compose build product-migrations
docker compose run --rm --no-deps product-migrations up
docker compose up -d --build product-service
docker compose up -d --build --no-deps api-gateway
```

`--no-deps` starts only the gateway; other services can be added when needed.
Compose resolves product-service through `http://product-service:8082` on its internal network.
The host direct-service address remains http://localhost:8083. Container port 8082 and host port 8083
are different sides of the same mapping; the gateway must use the container address.

Use `api-client/http/gateway.http` with VS Code REST Client for gateway and upstream health checks.
All service `.http` clients and the combined importable Postman collection JSON are indexed in
[api-client/README.md](api-client/README.md).
The full create/edit/lifecycle workflow is in `api-client/http/product-service.http`,
which now defaults to the gateway address.

| Address | Checks |
| --- | --- |
| GET `/actuator/health` | Gateway process |
| GET `/health/product-service` | Forwarded product-service health |
| `/api/products`, `/api/products/**` | Product/category business endpoints |

Other service routes remain configured but require their services to be running.
With the Docker profile, gateway DNS entries expire after five seconds so service
containers can change addresses during a restart without leaving stale routes.
Authentication, authorization and browser CORS policy are not configured in this local milestone.
Do not expose the unauthenticated catalog APIs publicly.

When running the gateway with Maven outside Compose, its local default upstream is
http://localhost:8082. To use the Compose product container from a host-run gateway, set
`$env:PRODUCT_SERVICE_URL = 'http://localhost:8083'` before starting it.
