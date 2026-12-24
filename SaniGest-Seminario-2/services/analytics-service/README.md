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
- **Migraciones:** `app/migrations/NNN_*.sql`, aplicadas en orden al arrancar. No se edita una ya aplicada.

Todavía no expone API de consulta: llegará por gRPC a través del gateway.

## Desarrollo

```bash
cd services/analytics-service
python -m venv .venv && . .venv/bin/activate   # Windows: .venv\Scripts\activate
pip install -e ".[dev]"
ruff check .
pytest                     # los tests de base usan Testcontainers (Docker); sin Docker se saltan
```

## Variables

| Variable | Valor por defecto |
|---|---|
| `ANALYTICS_DB_URL` | `postgresql://analytics@localhost:5432/sanigest_analytics` |
| `ANALYTICS_DB_PASSWORD` | — |
| `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` |
| `ANALYTICS_CONSUMER_GROUP` | `analytics-service` |
| `ANALYTICS_KAFKA_ENABLED` | `true` |
| `BILLING_SALES_TOPIC` / `PURCHASING_PURCHASES_TOPIC` | `billing.sales.v1` / `purchasing.purchases.v1` |

## Pendiente

- Carga inicial (backfill) de facturas y compras anteriores a los eventos.
- API de consulta (gRPC) + gateway + cliente de Keycloak.
