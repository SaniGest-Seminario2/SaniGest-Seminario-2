# Retenciones de ITBIS e ISR

Dos casos distintos, con los mismos dos impuestos:

| | La empresa retiene a su proveedor | El cliente le retiene a la empresa |
|---|---|---|
| Dónde se registra | Al pagar ([payable-api.md](payable-api.md)) o al registrar una compra de contado ([purchase-api.md](purchase-api.md)) | Al cobrar ([receivable-api.md](receivable-api.md)) |
| Quién calcula | El servidor, con la tasa vigente | Nadie: se escribe lo que dice la constancia del cliente |
| Servicio | purchasing-service | billing-service |

En ambos, `amount` es lo que **baja el saldo**, con lo retenido incluido. El dinero que se mueve es `amount` menos lo
retenido, y es lo único que llega a [Ingresos y egresos](movement-api.md) y a las cuentas.

Ejemplo: factura de honorarios de 11,800.00 (10,000.00 + 1,800.00 de ITBIS) de una persona física. Se retienen 1,500.00 de ISR
(15 %) y 1,800.00 de ITBIS (100 %). El saldo baja 11,800.00 y al proveedor se le pagan 8,500.00.

Lo retenido a proveedores se le debe a la DGII. Al pagarlo se registra un egreso manual de categoría "Pago de impuestos".

## Tasas

Tabla `withholding_rates` (`db/withholdings.sql`), igual para todas las empresas: concepto, `valid_from` y porcentaje. Un
cambio de tasa es una **fila nueva**. Decide la fecha del **pago**, no la de la factura, y cada pago guarda la tasa que usó.

| Concepto | Código 606 | Sobre | Tasa | Desde |
|---|---|---|---|---|
| `ISR_RENT` alquileres | 01 | Servicios sin ITBIS | 10 % / 15 % | 2012-01-01 / 2026-07-01 |
| `ISR_FEES` honorarios | 02 | Servicios sin ITBIS | 10 % / 15 % | 2012-01-01 / 2026-07-01 |
| `ISR_OTHER` otras rentas | 03 | Servicios sin ITBIS | 10 % / 15 % | 2012-01-01 / 2026-07-01 |
| `ISR_TECHNICAL` servicios técnicos | 04 | Servicios sin ITBIS | 2 % / 3 % | 2012-01-01 / 2026-07-01 |
| `ITBIS_INDIVIDUAL` persona física o informal | — | ITBIS facturado | 100 % | 2012-01-01 |
| `ITBIS_PROFESSIONAL` profesionales y alquiler de equipos | — | ITBIS facturado | 30 % | 2012-01-01 |
| `ITBIS_SECURITY` seguridad y vigilancia | — | ITBIS facturado | 100 % | 2012-01-01 |

> Las tasas de ISR desde el 2026-07-01 son las del artículo 17 de la Ley 30-26, leídas en fuentes secundarias que citan a la DGII, no
> en el texto de la ley. Corregir una es un `UPDATE` en la tabla; el arranque del servicio no la pisa. Lo ya retenido no se recalcula.

## Reglas al retener a un proveedor

- Como máximo un concepto por impuesto, y el mismo concepto de ISR en todos los pagos de una factura.
- La base no supera lo que falta por retener: servicios sin ITBIS (ISR) o ITBIS (ITBIS), con las notas del proveedor.
- Lo retenido es menor que el pago: siempre sale algo de dinero.
- **Norma General 02-2026**: en pagos desde el 2026-09-16 no se admiten `ITBIS_PROFESSIONAL` ni `ITBIS_SECURITY` si el
  proveedor es una empresa (RNC de 9 dígitos) y facturó con e-CF (NCF que empieza por `E`). El ISR y las personas
  físicas no cambian.
- El servicio no decide si toca retener: eso lo elige quien paga.

## Reglas al cobrar con retención

- `isrWithheld` no supera el importe de la factura sin ITBIS, propina ni otros impuestos, ni `itbisWithheld` su ITBIS, menos notas de crédito y lo ya retenido.
- Un cobro puede ser solo retención (el cliente entrega la constancia después). Entonces no lleva medio ni cuenta.

## Notas y devoluciones

Una nota de crédito nunca devuelve más dinero del que se movió: lo retenido lo tiene la DGII, no la otra parte. Vale para
las [notas del proveedor](supplier-note-api.md) y las [de cliente](credit-note-api.md).

## Límites actuales

- Una factura de contado y un cobro dentro de un turno de caja no admiten retención del cliente. Se emite a crédito y se registra el
  cobro el mismo día.
- La retención de una compra de contado no se guarda en el borrador: se indica al registrar.
- Una nota de débito del proveedor sobre un registro de contado no admite retención.
- "Pagado" y "Cobrado en el período" (`paidInRange`, `collectedInRange`) incluyen lo retenido.
- No están los conceptos de intereses ni de pagos del Estado.
- El resumen mensual de lo retenido está en el [606](tax-report-606.md).
