# LuxeRetail API Gateway

Spring Cloud Gateway (WebFlux) entry point on port `8080` with edge JWT validation (Amazon Cognito in `cognito`/`prod`, local HS256 in `local`) and CORS support.

## Public vs Protected Routes

- **Public**:
  - `/actuator/health`, `/actuator/health/**`, `/health/**`
  - `GET /api/products`, `GET /api/products/**`
  - `POST /api/users/auth/dev-token` (`local` profile only)
  - `OPTIONS /**` (CORS preflight)
- **Protected (valid Bearer JWT required)**:
  - All other `/api/**` routes (`/api/users/**`, `/api/orders/**`, `/api/inventory/**`, `/api/notifications/**`, write operations on `/api/products/**`)

## Running Locally With Real AWS Cognito
```powershell
mvn spring-boot:run "-Dspring-boot.run.profiles=local,cognito"
```

## Running Fully Offline (`local` profile)
```powershell
mvn spring-boot:run
```
