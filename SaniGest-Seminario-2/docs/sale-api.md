# API de ventas (Billing Service)

Pantallas del frontend: `/sales` (listado con indicadores, filtros y exportación CSV) y `/sales/{invoiceId}` (ficha de
la venta, para quien no puede abrir la de la factura).

## Modelo

Una **venta** es una factura **emitida** (`status=ISSUED`), de contado o a crédito, cobrada o no. Los borradores nunca
cuentan. No es una entidad nueva: se lee de la tabla `invoices` que mantiene facturación; `balance` y `paymentStatus`
los actualizan los cobros ([receivable-api.md](receivable-api.md)). Es de solo lectura.

## Arquitectura

```
Frontend ──REST──▶ gateway-service ──gRPC SaleService──▶ billing-service ──▶ PostgreSQL (invoices)
                   (forma)                                │
                                                          └─ company-service  CheckPermissions (SALES_READ)
```

- Mismo patrón que [receivable-api.md](receivable-api.md): el gateway valida la forma (`SaleGatewayController`),
  `SaleFacade` autoriza fuera de la transacción y `SaleService @Transactional(readOnly = true)` consulta con
  `SaleSpecifications` y suma con `SaleTotalsQuery` (una sola consulta agregada).
- Contrato: `libraries/billing-contract/src/main/proto/sale.proto`; cliente:
  `libraries/grpc-communication/.../billing/SaleServiceClient`. Matriz service-auth: gateway →
  `sanigest.billing.v1.SaleService/*` (`config-data/billing-service.yml`).
- Índice parcial `ix_invoices_company_sales (company_id, issue_date DESC, number DESC) WHERE status = 'ISSUED'`
  (`db/invoices.sql`).

## Permisos

`SALES_READ` ya existía en Company Service ([company-rbac.md](company-rbac.md)):

| Acción | Permiso | Roles |
|---|---|---|
| Listado, indicadores y ficha | `SALES_READ` | OWNER, ADMIN, BILLER, ACCOUNTANT, VIEWER |
| Exportar CSV (solo lo aplica el frontend) | `REPORTS_EXPORT` | OWNER, ADMIN, ACCOUNTANT |

CASHIER y PURCHASING_MANAGER no lo tienen (403). Abrir la ficha completa de la factura desde ventas exige además `INVOICES_READ`
(lo decide el frontend; ver [invoice-api.md](invoice-api.md)).

## `GET /companies/{companyId}/sales`

| Parámetro | Valores | Notas |
|---|---|---|
| `search` | ≤ 100 caracteres | Número, NCF o cliente; sin acentos ni mayúsculas (`search_text` de facturas). |
| `from`, `to` | `AAAA-MM-DD` | Sobre `issueDate`, ambos incluidos. `from > to` → 400. |
| `paymentCondition` | `CASH`, `CREDIT` | |
| `paymentStatus` | `PAID`, `PENDING`, `PARTIAL` | |
| `customerId` | UUID | |
| `sort` | `-issueDate` (defecto), `issueDate`, `-total` | Desempate por número y por id: orden estable. |
| `page`, `size` | `page` 0..10000; `size` 1..100 (defecto 20) | |

```json
{
  "success": true,
  "message": "Ventas obtenidas",
  "data": {
    "items": [{
      "invoiceId": "0b8f…", "number": "FAC-000123", "ncf": "B0100000123", "receiptType": "CREDITO_FISCAL",
      "customerId": "3f25…", "customerName": "Comercial Duarte SRL", "issueDate": "2026-12-20",
      "paymentCondition": "CREDIT", "total": "2624.00", "credited": "0.00", "collected": "1000.00", "balance": "1624.00",
      "paymentStatus": "PARTIAL"
    }],
    "page": 0, "size": 20, "totalElements": 3, "totalPages": 1,
    "summary": {
      "total": "7872.00", "cash": "2624.00", "credit": "5248.00", "count": 3,
      "averageTicket": "2624.00", "outstanding": "4248.00"
    }
  }
}
```

- `summary` es sobre **todo** el filtro, no sobre la página: `total`, `cash` y `credit` suman `total`; `outstanding`
  suma `balance`; `averageTicket = total / count` con `HALF_UP` a 2 decimales (`"0.00"` si `count = 0`). Aritmética
  `BigDecimal`, nunca coma flotante.
- `summary` es neto de [notas de crédito](credit-note-api.md); una venta acreditada entera no suma en `count`. Las filas
  conservan su `total` original y traen `credited`.
- `collected = total − credited − balance`.

## `GET /companies/{companyId}/sales/{invoiceId}`

`data` es una fila con la misma forma que `items[]` (mensaje "Venta obtenida"). 404 "La venta no existe en la
empresa" si no existe, es un borrador, es de otra empresa o el id no es un UUID (el mismo mensaje en todos los casos).

## Errores

| Estado | Cuándo |
|---|---|
| 400 | Forma inválida (enums, enteros, UUID, longitud de `search`) en el gateway; fechas o `from > to` en el servicio. `data`: `campo: mensaje; ...` |
| 401 | Sin `Authorization` o JWT inválido |
| 403 | Sin `SALES_READ` |
| 404 | Venta inexistente (solo la ficha) |
| 503 / 504 | Billing o Company Service no disponibles / sin respuesta. Son lecturas: seguras de reintentar |

## Pendiente

- Exportación en el servidor (`GET /sales/export`, `text/csv` en streaming). Hoy el frontend pagina con `size=100` hasta
  5.000 filas y genera el CSV en el navegador.
