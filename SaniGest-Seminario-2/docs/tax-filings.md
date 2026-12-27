# Declaraciones presentadas y "Mis clientes" (Company Service)

La empresa o su contador anotan qué se presentó a la DGII cada mes. SaniGest **no envía nada ni lo comprueba** con la DGII, y marcarlo no
bloquea cambios: para eso está el [cierre de mes](month-close.md).

## Reglas

- Formatos: `606`, `607`, `608` e `IT1`. Los tres primeros vencen el 15 del mes siguiente y el IT-1, el 20.
- La fecha es posterior al mes declarado y no futura, en hora de Santo Domingo. El mes en curso no se marca.
- Marcar lo ya marcado, o quitar una marca que no existe, es 409. Para corregir la fecha se quita la marca y se vuelve a poner.
- Lo ve quien tiene `REPORTS_READ` (OWNER, ADMIN, ACCOUNTANT y VIEWER). Lo marca y lo quita quien tiene `REPORTS_EXPORT` (los tres primeros), también
  con la suscripción vencida: la obligación con la DGII sigue.
- Cada marca y cada vez que se quita queda en el historial del mes y en `audit_events`.

La tabla `tax_filings` solo recibe filas nuevas; la última de cada empresa, mes y formato es la vigente.

## API

| Método | Ruta | Cuerpo | Permiso |
|---|---|---|---|
| GET | `/companies/{companyId}/tax-filings?month=2026-11` | | `REPORTS_READ` |
| POST | `/companies/{companyId}/tax-filings/mark` | `{ "month": "2026-11", "form": "606", "filedOn": "2026-12-10" }` | `REPORTS_EXPORT` |
| POST | `/companies/{companyId}/tax-filings/undo` | `{ "month": "2026-11", "form": "606" }` | `REPORTS_EXPORT` |

Las tres responden el estado de ese mes:

```json
{
  "companyId": 10,
  "month": "2026-11",
  "filings": [
    { "form": "606", "action": "FILED", "filedOn": "2026-12-10", "actorName": "Luisa Beltré", "occurredAt": "2026-12-10T14:00:00Z" }
  ],
  "events": [
    { "form": "606", "action": "FILED", "filedOn": "2026-12-10", "actorName": "Luisa Beltré", "occurredAt": "2026-12-10T14:00:00Z" },
    { "form": "606", "action": "UNDONE", "filedOn": null, "actorName": "Luisa Beltré", "occurredAt": "2026-12-10T13:58:00Z" }
  ]
}
```

`filings` trae los vigentes y `events`, los 24 cambios más recientes del mes. `actorName` es `null` si User Service no responde. Las escrituras no se
reintentan.

## Pantallas

- **En cada reporte** (606, 607, 608 e IT-1): si está presentado, pendiente o vencido, quién lo marcó y el historial.
- **Mis clientes** (`/clients`): para quien es ACCOUNTANT activo en dos o más empresas. Una fila por empresa con el cierre del mes, lo presentado, los
  comprobantes con problemas del 606 y el 607, y el resultado del borrador del IT-1. Es lo primero que ve quien solo lleva clientes; quien además tiene
  otro rol en alguna empresa entra por la bienvenida.

No hay endpoint propio ni permisos nuevos: la web consulta cada empresa con las rutas de siempre, seis por cliente, y solo las diez de la página visible.
Cada servicio autoriza por empresa, así que un cliente que quita el acceso desaparece de la lista.

Un contador por empresa no ocupa plaza en el plan: ver [subscriptions.md](subscriptions.md#qué-pasa-en-cada-límite).
