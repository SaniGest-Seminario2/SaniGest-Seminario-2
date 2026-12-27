# Formato 606 de la DGII

Compras, gastos y activos de un mes, para la Oficina Virtual. Pantalla del frontend: `/reports/606`. Lo arma Purchasing
(`PurchaseTaxReportService`, gRPC) y no depende del plan.

- **Fuentes:** instructivo de llenado del 606 (DGII, febrero de 2026) y herramienta de envío en Excel publicada por la DGII
  (octubre de 2025), de la que sale el formato del TXT.
- **Permisos:** `REPORTS_READ`, `PURCHASES_READ` y `EXPENSES_READ`; el archivo, además, `REPORTS_EXPORT`.
- El RNC de la empresa se pide a Company Service (`GetCompany`); si falta o no es válido, el reporte se ve (`taxId: null`) pero
  no hay archivo.

## Rutas

| Ruta | Respuesta |
|---|---|
| `GET /companies/{companyId}/reports/606?month=AAAA-MM` | El reporte |
| `GET /companies/{companyId}/reports/606/file?month=AAAA-MM` | `{ fileName, content, records }` |

Un mes futuro, y un archivo sin RNC, sin registros válidos o con más de 10 000, responden 400.

## Qué registros lleva (`rows`)

| `kind` | Registro |
|---|---|
| `PURCHASE` | Compra registrada con fecha de documento en el mes |
| `NOTE` | Nota del proveedor con fecha en el mes; `modifiedNcf` es el de la compra |
| `WITHHOLDING` | Factura de otro mes con una retención pagada en este: se reenvía con su fecha original |

- Entran también los e-CF recibidos.
- Los comprobantes de compra e informales (B11/E41) van con la cédula o RNC del proveedor; los gastos menores (B13/E43), con el
  de la propia empresa.
- `excluded`: registros sin NCF (`WITHOUT_NCF`) facturas de consumo B02/E32 (`CONSUMER`) y [saldos iniciales](payable-api.md#saldos-iniciales) a los que se
  retuvo en el mes (`OPENING_BALANCE`): el comprobante se reenvía el mes de la retención, pero SaniGest no tiene sus datos. `drafts`: borradores del mes.
- `problems` deja la fila **fuera del archivo**, porque la DGII la rechazaría: `TAX_ID` (proveedor sin RNC o cédula), `NCF` (serie
  no admitida), `AMOUNT` (importe cero) y `DUPLICATED` (segundo registro con el mismo NCF: ya no se
  puede crear, pero puede quedar uno anterior).
- Fecha de pago: solo si es de contado, si quedó saldada al cierre del mes o si hubo retención. Un pago parcial sin
  retención no la lleva y la forma de pago es 04 (crédito).
- Forma de pago: 01 efectivo, 02 transferencia o cheque, 03 tarjeta, 04 crédito, 06 nota de crédito, 07 mixto. Un registro antiguo
  sin medio de pago sale como 01.
- `taxes` lleva lo que se registró en la factura ([purchase-api.md](purchase-api.md)). En el archivo: ITBIS sujeto a proporcionalidad
  (columna 13), llevado al costo (14), por adelantar (15: el facturado menos el llevado al costo), selectivo (20), otros impuestos o
  tasas (21) y propina legal (22). Una nota lleva los suyos y reparte su ITBIS en la misma
  proporción que su factura.
- `totals`: las notas de crédito restan y las filas `WITHHOLDING` solo cuentan en lo retenido. Incluyen las filas con `problems`.

## Retenido en el mes (`withheld`)

Por concepto y tasa, según la **fecha del pago**, también de registros que no van en el 606. El ISR se declara en el IR-17 y el
ITBIS, en el [IT-1](tax-report-it1.md). Reglas y tasas: [withholdings.md](withholdings.md).

## Archivo

`DGII_F_606_<RNC>_<AAAAMM>.TXT`. Encabezado `606|RNC|AAAAMM|registros` y una fila de 23 campos separados por `|`; líneas con CRLF, sin
salto al final. Un mes sin operaciones no lleva archivo: se declara en cero en la Oficina Virtual. Vence el 15 del mes
siguiente.

## Límites actuales

- Las notas de proveedores registradas antes de separar el selectivo, los otros impuestos y la propina los llevan dentro de bienes o servicios.
- No hay pagos al exterior (B17/E47).
- El archivo **no se ha validado** con la herramienta de prevalidación de la DGII.

## Criterios

- Van todos los e-CF recibidos: lo pide el instructivo del 606 de la DGII (febrero de 2026).
- Una factura que se reenvía por su retención conserva la fecha original de su NCF (mismo instructivo). El instructivo no dice si se
  repite el ITBIS facturado: SaniGest lo repite.
- Las facturas de consumo no van. Ningún documento de la DGII revisado lo dice expresamente; no dan crédito fiscal.
