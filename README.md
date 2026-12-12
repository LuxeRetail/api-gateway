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
Use [manual-testing.http](api-client/http/manual-testing.http) for the ordered manual flow,
sample JSON and expected database changes. The combined collection is
[here](api-client/collection/LuxeRetail.postman_collection.json), in **00 Manual testing - ordered flow**.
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

## Service communication and validation

- Product checks creator employee existence and ACTIVE employment status through authenticated User HTTP reads before creating a category/product. Missing references return 404; inactive ones return 409; unavailable dependencies fail closed with 503.
- Inventory uses Product's `/api/products/variants/{sku}/catalog` identity endpoint before stocking. Draft/non-archived catalog records may be stocked; new reservations require the existing sellable-SKU contract. Compensation and idempotent replay deliberately do not depend on Product availability.
- Outbound HTTP calls use a 2-second connection timeout and 5-second read timeout (Notification's User connection timeout is 3 seconds). Invalid identities/payloads are rejected rather than treated as success. Dependency authentication/rate-limit/server failures cannot mark an Order as sold out.
- Order resolves customer status and Product prices before persistence. Nonzero caller-defined discount, shipping and tax adjustments are rejected until a server-owned pricing policy exists. Item count, SKU and idempotency-header limits align with Inventory/SQL storage.
- Inventory reservation keys are derived from the Order ID. Pending cancellation records a durable RELEASED marker before Order is marked CANCELLED; late reservations cannot leak stock. Order transitions use short row-locked SQL transactions, with network calls outside those transactions.
- Order records events in its SQL transaction, then publishes asynchronously. `next_attempt_at` schedules durable exponential retry after publish failure. The v1 JSON envelope contains `eventId`, `eventType`, `schemaVersion`, `occurredAt`, `source`, `correlationId`, order/customer identity and business fields. SQS attributes must agree with the body.
- Notification persists one delivery per `(event_id, EMAIL)`, claims work conditionally, and acknowledges only completed or durably quarantined messages. Duplicate SENT events do not send again; reusing an event ID for a different customer/order is rejected. Failed delivery retries are delayed; terminal/third-receive failures are copied to the DLQ before source acknowledgement. Broker redrive after five receives is the fallback.
- The local broker is pinned to ElasticMQ 1.7.1 by digest and persists messages to its own `queue-data` volume with synchronous H2 commits. Explicit quarantine avoids a restored broker-redrive persistence fault found by the recovery tests.

The launcher mints distinct local `SERVICE` identities for Product, Order and Notification.
They can read required User reference endpoints but cannot mutate User records or access administrative lists.
Production must supply externally managed service tokens/renewal and provision managed SQS/DLQ resources with IAM.
Local tokens and simulated email are development facilities. Product/Inventory/Order public endpoint authentication
and end-user ownership enforcement still require production security work. A checked employee/customer reference
does not prove the caller's identity. Exactly-once external email cannot be promised across a provider-ack/database-commit crash.

The patterns follow [AWS transactional outbox guidance](https://docs.aws.amazon.com/prescriptive-guidance/latest/cloud-design-patterns/transactional-outbox.html)
and [SQS visibility/DLQ behavior](https://docs.aws.amazon.com/AWSSimpleQueueService/latest/SQSDeveloperGuide/sqs-dead-letter-queues.html).
They provide at-least-once processing with idempotent business effects, not a global cross-database transaction.

From infrastructure-service, run `python tools/integration-check.py --base-url http://127.0.0.1:8080 --verify-restart`.
For outage, quarantine, duplicate, broker durability and reserve/cancel race checks, install `boto3` and run
`python tools/communication-check.py`. This test briefly stops dependencies and creates disposable records.

Verified on 12 December 2026: all 88 service unit/contract tests, 125 ordered manual requests
covering 62 controller operations, database/backend restart persistence checks, and the full
communication failure/recovery suite passed. The communication suite includes invalid/inactive
reference rejection, duplicate/conflicting events, DLQ quarantine, durable broker messages,
broker-outage outbox recovery, dependency outages and ten concurrent reserve/cancel races.

Three additional gateway checks confirmed fractional prices/quantities return 400 before persistence.
After testing, all business tables and both queues were cleared; schemas, migrations and built-in
roles/permissions were retained. Start the ordered manual flow from its first request.
