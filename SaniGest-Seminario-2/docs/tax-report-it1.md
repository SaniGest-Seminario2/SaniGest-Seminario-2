# Borrador del IT-1

Declaración mensual del ITBIS: qué escribir en cada casilla del Anexo A y del IT-1 en la Oficina Virtual. Pantalla del frontend:
`/reports/it1`. No depende del plan, y SaniGest **no envía ni genera un archivo**: se declara a mano.

- **Fuente:** el instructivo de llenado de la DGII para el formulario de 2020 (texto de julio de 2026). Los números de casilla son los
  del formulario; en la sección de retenciones (39 a 49), el texto del instructivo va corrido en uno.
- **Quién hace qué:** Billing suma las ventas y guarda lo que la empresa escribe (`it1_drafts`), Purchasing suma las compras y lo
  retenido, y el **frontend calcula las casillas** (`features/reports/model/it1.ts`).
- **Permisos:** los del [606](tax-report-606.md) y del [607](tax-report-607-608.md); guardar, además, `REPORTS_EXPORT`.

## Rutas

| Ruta | Respuesta |
|---|---|
| `GET /companies/{companyId}/reports/it1/sales?month=AAAA-MM` | Ventas, lo guardado (`draft`) y el saldo del mes anterior (`carriedCredit`) |
| `GET /companies/{companyId}/reports/it1/purchases?month=AAAA-MM` | ITBIS de las compras y lo retenido a proveedores |
| `PUT /companies/{companyId}/reports/it1/draft?month=AAAA-MM` | Sustituye lo escrito a mano de ese mes |

## Ventas

A diferencia del 607, incluye los e-CF.

- **Comprobantes (Anexo A, 1 a 11):** crédito fiscal (01 y 31), consumo (02 y 32), notas de crédito (04 y 34), regímenes especiales (14 y 44, casilla
  6) y gubernamentales (15 y 45, casilla 7), sin impuestos.
- **Notas de más de 30 días desde la factura:** no reducen el ITBIS. Restan en la 4, se suman de vuelta en la 9 y se informan en la 43.
- **Tipo de venta (12 a 19):** con impuestos y sin restar notas.
- **Tipo de ingreso (20 a 26):** el de la factura, menos las notas de hasta 30 días; así la 26 coincide con la 11.
- **IT-1, 4 a 15:** lo vendido al 0 % va como exento (4); lo gravado que se vendió sin ITBIS a un régimen especial, como exento por
  destino (5). La 9 las suma. Al 18 % va en la 11 y al 16 %, en la 12. Los activos depreciables al 18 % van en la 15.

## Compras (Anexo A, 47 a 56)

Solo cuenta el ITBIS de los registros que van en el archivo del 606; el del resto es `leftOut` y la pantalla lo avisa. Se reparte entre
bienes y servicios según el importe.

- Llevado al costo: 47. Deducible: 50, o 51 si la empresa vende sobre todo servicios gravados (`mostlyServices`).
- Sujeto a proporcionalidad: 53. Se admite (55) en la proporción de ventas gravadas y exentas por destino sobre el total, sin redondear
  el coeficiente.

## Retenido a proveedores (IT-1, 39 a 60)

Por la fecha del pago. La base que se muestra es la que da el ITBIS retenido a la tasa de la casilla.

| Retención ([withholdings.md](withholdings.md)) | Casillas |
|---|---|
| Servicios de personas físicas, todo el ITBIS | 39 |
| Seguridad, todo el ITBIS | 42 |
| Servicios profesionales, en parte | 43 |
| Bienes con comprobante de compras (B11 o E41) | 47 (18 %) y 48 (16 %) |
| Todo el ITBIS a una empresa, o a quien vende bienes con crédito fiscal | 44 (18 %) y 45 (16 %), como acogido al RST |

SaniGest no sabe quién está en el RST ni quién es una entidad no lucrativa: lo retenido a estas últimas se pasa a mano a la casilla 40.

## Lo que escribe la empresa

ITBIS de aduanas (también el sujeto a proporcionalidad), retiros y faltantes de inventario (cantidad y monto, gravados al 18 %), lo
retenido por tarjetas y por el Estado, saldos compensables, saldo a favor anterior, pagos a cuenta y compensaciones.

- Lo retenido por el Estado se separa de lo que retuvieron los clientes, así que no puede superarlo.
- El saldo a favor anterior se propone con el `newCredit` del borrador guardado del mes anterior. Una vez guardado el mes, no cambia solo:
  la pantalla avisa si ya no coincide.
- Guardar no congela las ventas ni las compras: se vuelven a sumar cada vez.

## Límites actuales

- No cubre exportaciones, constructoras, comisionistas, notas de débito, ni recargos e intereses.
- Si las notas de crédito superan lo vendido o lo comprado hay casillas negativas, que la Oficina Virtual no admite: la pantalla avisa.
- **No se ha contrastado** con una declaración real.

Vence el 20 del mes siguiente, después de enviar el 606, el 607 y el 608.
