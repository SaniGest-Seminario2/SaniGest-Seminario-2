# Analytics Service

Servicio en Python (FastAPI) que construye las tablas de lectura del dashboard a partir de los eventos de ventas y
compras (`docs/analytics-events.md`). Tiene su propia base (`analytics-db`) y no lee las bases de otros servicios.

```
billing.sales.v1 ────────┐
                         ├─▶ consumidor (aiokafka) ─▶ sales / sale_lines / purchases / purchase_lines
purchasing.purchases.v1 ─┘                            └─ vistas daily_sales, daily_product_sales, daily_purchases
```

- **Idempotente:** cada evento se aplica una vez (`processed_events`) y cada documento una vez (clave del documento).
- **At-least-once:** el offset se confirma después de escribir en la base.
- **Errores:** un evento inválido se registra y se salta; un error de base se reintenta sin avanzar el offset.
- **Readiness** (`/health/readiness`) = PostgreSQL. Kafka no cuenta: sin broker los eventos esperan.
- **Migraciones:** `app/db/migrations/NNN_*.sql`, aplicadas en orden al arrancar. No se edita una ya aplicada.

- **API (gRPC, puerto 50057):** `sanigest.analytics.v1.AnalyticsService` para el gateway: resumen, ventas y compras por
  día, productos más vendidos, proyección de ventas del mes y alertas ([docs/analytics-api.md](../../docs/analytics-api.md)). Cada llamada exige los dos JWT
  (servicio y usuario, como los servicios Java) y `REPORTS_READ` en Company Service (fail-closed).

## Estructura

Mismas capas que los servicios Java, con convenciones de Python (los modelos Pydantic hacen de DTO y de mapper; las
tablas se manejan con SQL, sin ORM).

```
app/
├── main.py          # arranque y lifespan                       (≈ *Application.java)
├── config/          # settings por variables de entorno          (≈ config/)
├── contracts/       # eventos de entrada, uno por archivo        (≈ libraries/*-event-contract)
├── messaging/       # consumidor de Kafka                        (≈ messaging/)
├── projections/     # escritura de los hechos, una por evento    (≈ repository/)
├── db/              # pool de conexiones y migraciones SQL
├── api/             # endpoints HTTP (salud)
├── grpc/            # servidor y servicer gRPC; generated/ = código generado (no se versiona)
├── security/        # validación de los dos JWT + interceptor gRPC   (≈ libraries/security)
├── clients/         # credencial de servicio y CheckPermissions       (≈ client/)
└── queries/         # consultas del dashboard y rango de fechas       (≈ service/)
tests/
├── unit/            # sin Docker
└── integration/     # PostgreSQL real con Testcontainers
```

## Desarrollo

```bash
cd services/analytics-service
python -m venv .venv && . .venv/bin/activate   # Windows: .venv\Scripts\activate
pip install -e ".[dev]"
python scripts/generate_grpc.py   # código gRPC desde libraries/*-contract (repetir si cambia un .proto)
ruff check .
lint-imports               # reglas de arquitectura: qué capa puede importar a cuál (pyproject.toml)
pytest                     # los tests de base usan Testcontainers (Docker); sin Docker se saltan
```

## Variables

Todas se leen del entorno (`app/config/settings.py`). Los valores por defecto sirven para ejecutar el servicio en
local fuera de Docker; en compose se definen en `compose.yml`. La contraseña de la base no tiene valor por defecto.

| Variable | Valor por defecto | Uso |
|---|---|---|
| `PORT` | `8091` | puerto HTTP (salud) |
| `ANALYTICS_GRPC_PORT` | `50057` | puerto gRPC |
| `KEYCLOAK_ISSUER_URI` | `http://localhost:8080/realms/sanigest` | `iss` esperado en los dos JWT |
| `KEYCLOAK_JWK_SET_URI` | `…/protocol/openid-connect/certs` (localhost) | claves de firma |
| `ANALYTICS_JWKS_CACHE_SECONDS` | `300` | caché de las claves |
| `SANIGEST_API_AUDIENCE` | `sanigest-api` | audiencia del JWT de usuario |
| `ANALYTICS_SERVICE_AUDIENCE` / `ANALYTICS_SERVICE_SCOPE` | `sanigest-analytics-service` / `sanigest.analytics.delegated` | credencial de servicio entrante |
| `ANALYTICS_ALLOWED_CALLERS` | `sanigest-gateway-service,sanigest-assistant-service` | llamadores admitidos (lista separada por comas) |
| `KEYCLOAK_TOKEN_URI` | `…/protocol/openid-connect/token` (localhost) | client credentials propios |
| `ANALYTICS_SERVICE_CLIENT_ID` | `sanigest-analytics-service` | cliente confidencial propio |
| `ANALYTICS_SERVICE_CLIENT_SECRET` | — | secreto del cliente (obligatorio) |
| `COMPANY_GRPC_TARGET` / `COMPANY_GRPC_TIMEOUT` | `localhost:50051` / `3` | `CheckPermissions` |
| `ANALYTICS_BUSINESS_TIMEZONE` | `America/Santo_Domingo` | "hoy" del rango por defecto |
| `ANALYTICS_DEFAULT_RANGE_DAYS` / `ANALYTICS_MAX_RANGE_DAYS` | `30` / `366` | rango de las consultas |
| `ANALYTICS_DB_URL` | `postgresql://analytics@localhost:5432/sanigest_analytics` | conexión libpq |
| `ANALYTICS_DB_PASSWORD` | — | contraseña de la base |
| `ANALYTICS_DB_POOL_MAX` | `5` | conexiones máximas del pool |
| `ANALYTICS_DB_STARTUP_TIMEOUT` | `30` | segundos de espera a la base al arrancar |
| `ANALYTICS_READINESS_TIMEOUT` | `2` | segundos del check de readiness |
| `ANALYTICS_KAFKA_ENABLED` | `true` | `false` para arrancar sin consumidor |
| `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` | broker |
| `ANALYTICS_CONSUMER_GROUP` | `analytics-service` | consumer group |
| `BILLING_SALES_TOPIC` | `billing.sales.v1` | tópico de ventas |
| `PURCHASING_PURCHASES_TOPIC` | `purchasing.purchases.v1` | tópico de compras |
| `CATALOG_PRODUCT_COSTS_TOPIC` | `catalog.product-costs.v1` | tópico de costos de los productos |
| `ANALYTICS_KAFKA_MAX_RECORDS` | `200` | mensajes por lote |
| `ANALYTICS_KAFKA_POLL_TIMEOUT_MS` | `1000` | espera de cada lectura |
| `ANALYTICS_KAFKA_RECONNECT_MAX_BACKOFF` | `60` | segundos máximos entre reconexiones al broker |
| `ANALYTICS_RETRY_INITIAL_BACKOFF` | `0.5` | segundos del primer reintento de un evento (error de base) |
| `ANALYTICS_RETRY_MAX_BACKOFF` | `30` | segundos máximos entre reintentos de un evento |

## Pendiente

- Carga inicial (backfill) de facturas y compras anteriores a los eventos.
- TLS en gRPC (al preparar producción).

## Datos de prueba en local

Los crea el servicio `dev-seed` de `compose.override.yml` al levantar en local (ver docs/docker.md): llegan aquí por
los eventos de billing y purchasing, como en producción.
