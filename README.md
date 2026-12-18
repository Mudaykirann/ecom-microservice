# E-Commerce Microservices

A Spring Boot e-commerce backend split into independently deployable services.
It provides product and inventory management, order processing, service
discovery, centralized configuration, load-balanced gateway routing, and
OpenTelemetry tracing.

## System overview

```mermaid
flowchart LR
    Client["Client"] --> Gateway["API Gateway :9090"]
    Gateway --> Eureka["Eureka :8761"]
    Gateway --> Order["Order Service :8080"]
    Gateway --> Inventory["Inventory Service :8081"]
    Gateway --> Product["Product Service :8082"]
    Order -.->|"Feign"| Eureka
    Inventory -.->|"Feign"| Eureka
    Order --> Inventory
    Order --> Product
    Inventory --> Product
    Product --> ProductDb[("products_db")]
    Inventory --> InventoryDb[("inventory_db")]
    Order --> OrderDb[("orders_db")]
```

| Module | Responsibility | Default port |
|---|---|---:|
| `config-server` | Serves configuration from `config-repo` | 8888 |
| `eureka-server` | Service registration and discovery | 8761 |
| `api-gateway` | External HTTP entry point and route rewriting | 9090 |
| `order-service` | Orders, order items, totals, and inventory orchestration | 8080 |
| `inventory-service` | Stock, reservations, and reservation history | 8081 |
| `product-service` | Product catalog CRUD | 8082 |
| `otel-collectors` | OTLP collector and Zipkin trace UI | 4317, 4318, 9411 |

The services communicate through REST APIs and Eureka-aware Feign clients.
Cross-service calls are not part of one database transaction; reservation
operations and idempotency records are used to make retry behavior deterministic.

## Technology

- Java 21
- Spring Boot 4.2.0
- Spring Cloud 2026.0.0
- Spring Cloud Config and Netflix Eureka
- Spring Cloud Gateway WebFlux
- Spring Data JPA, Flyway, and PostgreSQL
- OpenFeign, OpenTelemetry, and Zipkin
- Maven Wrapper in each Maven module

## Prerequisites

- JDK 21
- PostgreSQL, or Docker for a local PostgreSQL instance
- Maven is not required separately; use the module's Maven Wrapper
- Docker and Docker Compose for optional tracing

## Configure PostgreSQL

Create the three databases expected by the central configuration:

```sql
CREATE DATABASE products_db;
CREATE DATABASE inventory_db;
CREATE DATABASE orders_db;
```

Copy the environment template and set the PostgreSQL credentials:

```bash
cp .env.example .env
```

The default `.env.example` values are:

```dotenv
POSTGRES_HOST=localhost
POSTGRES_PORT=5432
POSTGRES_USERNAME=postgres
POSTGRES_PASSWORD=change-me

CONFIG_SERVER_URL=http://localhost:8888
CONFIG_REPO_PATH=./config-repo
ENV_FILE_PATH=./.env
```

If you run the services in Docker, `POSTGRES_HOST` must be reachable from the
containers, and the OTLP endpoint may need to use a container or host address
instead of `localhost`.

## Run locally

Start the infrastructure and application modules in separate terminals in this
order:

1. Config Server
2. Eureka Server
3. Product, Inventory, and Order services
4. API Gateway

Run each command below in its own terminal, from the repository root:

```bash
cd config-server && ./mvnw spring-boot:run
```

```bash
cd eureka-server && ./mvnw spring-boot:run
```

```bash
cd product-service && ./mvnw spring-boot:run
```

```bash
cd inventory-service && ./mvnw spring-boot:run
```

```bash
cd order-service && ./mvnw spring-boot:run
```

```bash
cd api-gateway && ./mvnw spring-boot:run
```

Each `spring-boot:run` process stays active, so each service needs its own
terminal.

On Windows, use `mvnw.cmd` in place of `./mvnw`.

## Endpoints

Use the API Gateway at `http://localhost:9090` for normal client requests.

| Method | Gateway path | Target |
|---|---|---|
| `GET`, `POST`, `PUT`, `DELETE` | `/product`, `/product/{id}` | Product catalog |
| `GET`, `POST`, `PUT`, `DELETE` | `/inventory`, `/inventory/{id}` | Inventory records |
| `POST` | `/inventory/{id}/reserve` | Reserve stock; requires `Idempotency-Key` |
| `POST` | `/inventory/commit` | Commit a reservation |
| `POST` | `/inventory/release` | Release a reservation |
| `GET` | `/inventory/reservations` | Reservation history with optional filters |
| `GET`, `POST` | `/api/v1/orders`, `/api/v1/orders/{id}` | Order listing and details |
| `POST` | `/api/v1/orders/{orderId}/items` | Add an order item |
| `PUT`, `DELETE` | `/api/v1/orders/{orderId}/items/{itemId}` | Change or remove an item |
| `PATCH` | `/api/v1/orders/{orderId}/status` | Set order status |
| `POST` | `/order/{productId}` | Quick place-order flow |

Example requests are available in [`test.http`](test.http). Order and inventory
retry semantics are documented in
[`docs/order-and-inventory-idempotency.md`](docs/order-and-inventory-idempotency.md).

Useful dashboards and APIs:

- Eureka: `http://localhost:8761`
- API Gateway: `http://localhost:9090`
- Product OpenAPI UI: `http://localhost:8082/swagger-ui.html`
- Product API docs: `http://localhost:8082/v3/api-docs`

## Configuration

Central configuration is stored in `config-repo` and loaded by the Config Server.
The Config Server reads that directory in native mode and is available on port
8888. Individual modules still load their local `application.yaml`, environment
file, and profile-specific configuration.

- Default Spring profile: `local`
- Config profile files: `config-repo/*-test.yml` for test configuration
- Eureka default: `http://localhost:8761/eureka`
- OTLP trace endpoint:
  `http://localhost:4318/v1/traces`

## OpenTelemetry and Zipkin

Start the optional collector and Zipkin UI:

```bash
cd otel-collectors
docker compose up -d
```

The collector exposes OTLP gRPC on `4317`, OTLP HTTP on `4318`, and Zipkin on
`9411`. Open the Zipkin UI at `http://localhost:9411`.

Stop the stack with:

```bash
docker compose down
```

## Build and test

Run tests or build a package for each module from the module directory:

```bash
./mvnw test
./mvnw package
```

To test all modules, run the Maven Wrapper once from each module directory:

```bash
cd config-server && ./mvnw test
cd ../eureka-server && ./mvnw test
cd ../api-gateway && ./mvnw test
cd ../product-service && ./mvnw test
cd ../inventory-service && ./mvnw test
cd ../order-service && ./mvnw test
```
