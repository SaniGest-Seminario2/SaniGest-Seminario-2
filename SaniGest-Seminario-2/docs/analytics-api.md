# API de analítica (dashboard)

Resúmenes de ventas y compras de una empresa, calculados por Analytics Service a partir de los eventos
`billing.sales.v1` y `purchasing.purchases.v1` ([analytics-events.md](analytics-events.md)).

```
Frontend ─REST─▶ Gateway ─gRPC (2 JWT)─▶ Analytics Service ─gRPC CheckPermissions─▶ Company Service
                                               └─ analytics-db (sales, purchases, vistas diarias)
```

- **Autorización:** `REPORTS_READ` (OWNER, ADMIN, ACCOUNTANT y VIEWER; ver [company-rbac.md](company-rbac.md)), verificado
  en Company Service en cada llamada, sin caché. Fail-closed: si Company Service no responde, 503.
- **Plan Pro:** la proyección y las alertas exigen `INSIGHTS_READ`: los mismos roles, pero solo si el plan de la empresa las
  incluye ([subscriptions.md](subscriptions.md)).
- **Consistencia eventual:** un documento recién emitido o registrado puede tardar unos segundos en aparecer.
- **Histórico:** solo cuentan los documentos emitidos/registrados después de activar los eventos (no hay backfill aún).

## Rango de fechas (todas las rutas salvo la proyección y las alertas)

`from` y `to` en `AAAA-MM-DD`, inclusivos, sobre la fecha del documento (fecha de negocio, America/Santo_Domingo).

| Parámetros | Rango usado |
|---|---|
| ninguno | últimos 30 días hasta hoy |
| solo `from` | `from` + 29 días |
| solo `to` | `to` − 29 días |
| ambos | tal cual (máximo 366 días; `from > to` → 400) |

La respuesta incluye siempre `range` con el rango efectivo.

## Rutas

Todas: `GET`, header `Authorization: Bearer <token>`, respuesta `{ success, message, data }`. Dinero como texto decimal
con 2 decimales.

### `GET /companies/{companyId}/analytics/summary`

```json
{
  "range": { "from": "2026-12-01", "to": "2026-12-31" },
  "sales": { "count": 3, "subtotal": "7500.00", "discount": "600.00", "itbis": "972.00", "total": "7872.00",
             "cash": "5248.00", "credit": "2624.00", "averageTicket": "2624.00" },
  "purchases": { "count": 2, "total": "2360.00", "purchases": "1180.00", "expenses": "1180.00", "assets": "0.00" },
  "net": "5512.00"
}
```

`net` = `sales.total − purchases.total` (incluye gastos y activos; no es utilidad contable).

### `GET /companies/{companyId}/analytics/sales/daily`

`days[]`: `{ day, count, total, cash, credit }`, ascendente, solo días con ventas.

### `GET /companies/{companyId}/analytics/sales/projection`

Cierre estimado del **mes en curso** (hoy en America/Santo_Domingo). No admite `from`/`to`.

```json
{
  "month": { "from": "2026-12-01", "to": "2026-12-31" },
  "asOf": "2026-12-24",
  "actual": "62976.00",
  "projected": "81344.00",
  "previousMonth": "70000.00",
  "historyDays": 56
}
```

- `actual`: vendido del día 1 a hoy, con el mismo `total` (ITBIS incluido) del resumen.
- `projected` = `actual` + el promedio reciente de cada día de la semana por cada día que falta. El promedio usa los 56
  días anteriores a hoy (desde la primera venta de la empresa, si es posterior) y cuenta los días sin ventas como cero.
  Para hoy se toma lo mayor entre lo ya vendido y su promedio.
- `projected` es `null` con menos de 14 días de historial (`historyDays`).
- Es un promedio simple: no conoce temporadas, feriados ni tendencias.

### `GET /companies/{companyId}/analytics/alerts`

Alertas a la fecha de hoy. No admite `from`/`to`. Se calculan en cada consulta: no se guardan ni se envían por correo.

```json
{
  "asOf": "2026-12-24",
  "salesEvaluated": true,
  "salesDrop": { "period": { "from": "2026-12-10", "to": "2026-12-23" }, "total": "700.00", "expected": "1400.00" },
  "inactiveCustomerCount": 1,
  "inactiveCustomers": [
    { "customerId": "…", "lastPurchase": "2026-10-31", "daysSince": 54, "usualIntervalDays": 10, "total": "13120.00" }
  ]
}
```

- **Caída de ventas** (`salesDrop`): los últimos 14 días completos (sin hoy) suman un 30 % o más por debajo de `expected`,
  el ritmo de las 8 semanas anteriores llevado a 14 días. Con menos de 4 semanas anteriores no se evalúa
  (`salesEvaluated: false`). `null` si no hay caída.
- **Clientes que dejaron de comprar** (`inactiveCustomers`): compraron al menos 3 días distintos en los últimos 365 y
  llevan sin comprar más de 3 veces su intervalo habitual (`usualIntervalDays`), y más de 14 días. Hasta 10, primero los
  de mayor `total` (365 días); `inactiveCustomerCount` los cuenta todos.
- Solo va el `customerId`: los eventos no llevan datos personales. El frontend pide el nombre a Customer Service.
- Los umbrales son constantes de `services/analytics-service/app/queries/alerts.py`.

### `GET /companies/{companyId}/analytics/purchases/daily`

`days[]`: `{ day, type, count, total }` con `type` = `PURCHASE`, `EXPENSE` o `ASSET`; ascendente por día y tipo.

### `GET /companies/{companyId}/analytics/products/top`

Parámetros extra: `limit` 1–50 (10 por defecto) e `itemType` `PRODUCT` o `SERVICE` (ambos si se omite).
`products[]`: `{ productId, productName, itemType, quantity, total }`, descendente por `total`. `productName` es el de la
venta más reciente del rango.

El RPC `GetIncomeStatement` no tiene ruta aquí: lo usa el estado de resultados ([report-api.md](report-api.md)).

## Errores

| HTTP | Cuándo |
|---|---|
| 400 | forma inválida (empresa, `limit`, `itemType`) en el gateway; fechas o rango inválidos en el servicio (`data` con el motivo) |
| 401 | sin token o token inválido |
| 403 | sin `REPORTS_READ` (o `INSIGHTS_READ`) en la empresa, o sin membresía activa |
| 503 | Analytics Service o Company Service no disponibles |

## Contrato gRPC

`libraries/analytics-contract/src/main/proto/analytics.proto` (`sanigest.analytics.v1.AnalyticsService`). El cliente Java
es `com.sanigest.grpc.analytics.AnalyticsServiceClient` (grpc-communication); el servidor está en
`services/analytics-service/app/grpc/`, con el código Python generado por `scripts/generate_grpc.py`.
