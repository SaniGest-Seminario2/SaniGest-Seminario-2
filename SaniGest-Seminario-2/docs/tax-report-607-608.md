# Formatos 607 y 608 de la DGII

Ventas (607) y comprobantes anulados (608) de un mes, para la Oficina Virtual. Pantallas del frontend: `/reports/607` y
`/reports/608`. Los arma Billing (`SalesTaxReportService`, gRPC) y no dependen del plan.

- **Solo comprobantes tradicionales (serie B).** Los e-CF no se reportan en estos formatos: la DGII ya los tiene.
- **Fuentes:** instructivos de llenado del 607 (diciembre de 2025) y del 608 (marzo de 2026), y las herramientas de envío en Excel
  publicadas por la DGII, de las que sale el formato de los TXT.
- **Permisos:** `REPORTS_READ`, `INVOICES_READ` y `PAYMENTS_READ`; los archivos, además, `REPORTS_EXPORT`.
- El RNC de la empresa se pide a Company Service; si falta o no es válido, el reporte se ve (`taxId: null`) pero no hay archivo.

## Rutas

| Ruta | Respuesta |
|---|---|
| `GET /companies/{companyId}/reports/607?month=AAAA-MM` | Las ventas |
| `GET /companies/{companyId}/reports/608?month=AAAA-MM` | Los rangos anulados |
| `GET .../607/file` y `GET .../608/file`, con el mismo `month` | `{ fileName, content, records }` |

Un mes futuro, y un archivo sin RNC, sin registros válidos o con más de los que admite la DGII (65 000 en el 607 y 4 999 en el
608), responden 400.

## 607: qué registros lleva (`rows`)

| `kind` | Registro |
|---|---|
| `INVOICE` | Factura emitida en el mes: las B01, B14 y B15, y las B02 desde RD$250 000 |
| `CREDIT_NOTE` | Nota de crédito B04 del mes; `modifiedNcf` es el de la factura |
| `WITHHOLDING` | Factura de otro mes en la que el cliente retuvo en este: se reenvía con su fecha original |

- **`consumer`:** las B02 menores de RD$250 000 no van en el archivo. Se escriben como totales en el "Resumen General de Facturas de
  Consumo" de la Oficina Virtual: cantidad, monto, ITBIS, `taxes` y formas de pago.
- `incomeType` es el de la factura; en una nota, el de la factura que modifica. `taxes` (`selectiveTax`, `otherTaxes`, `legalTip`) son los que
  se escribieron en la factura ([invoice-api.md](invoice-api.md#propina-y-otros-impuestos)).
- `amount` va sin ITBIS ni `taxes`; `paymentForms`, con todo. Lo vendido a crédito se declara a crédito aunque ya esté cobrado. En una nota,
  lo devuelto lleva su medio y el resto es crédito.
- Lo retenido suma los cobros **del mes**, y su fecha es la del último. Reglas: [withholdings.md](withholdings.md).
- `problems` deja la fila **fuera del archivo**, porque la DGII la rechazaría: `TAX_ID` (cliente sin RNC o cédula; una nota no
  lo necesita si modifica una factura de consumo y su monto no llega a RD$250 000), `AMOUNT` (importe cero) y `MODIFIED_NCF` (la nota
  modifica un e-CF).
- `totals`: las notas restan y las filas `WITHHOLDING` solo cuentan en lo retenido. Incluyen las filas con `problems`, pero no
  `consumer`.
- `withheld`: todo lo que retuvieron los clientes en el mes, también en e-CF, en facturas de consumo pequeñas y en
  [saldos iniciales](receivable-api.md#saldos-iniciales), que no van en el archivo.
- `electronic`: e-CF del mes. `drafts`: borradores con fecha del mes.

## 608: qué registros lleva (`ranges`)

Los números tradicionales que la empresa anuló sin usar ([electronic-invoicing.md](electronic-invoicing.md#anular-números-sin-usar)),
en el mes en que lo hizo (hora de Santo Domingo). El archivo lleva una línea por número; `records` es cuántas son.

`dgiiType` es el tipo de anulación de la DGII. Se ofrecen los que sirven para un número no emitido: 01 deterioro de factura
preimpresa, 02 errores de impresión, 03 impresión defectuosa, 08 errores en secuencia, 09 cese de operaciones y 10 pérdida o hurto de
talonarios. Una anulación anterior a pedirlo tiene `null`: se ve, pero no va en el archivo.

Una factura emitida no se anula: se corrige con una nota de crédito, que va en el 607.

## Archivos

`DGII_F_607_<RNC>_<AAAAMM>.TXT`: encabezado `607|RNC|AAAAMM|registros` y una fila de 23 campos.
`DGII_F_608_<RNC>_<AAAAMM>.TXT`: encabezado `608|RNC|AAAAMM|registros` y filas `NCF|AAAAMMDD|tipo`.

Campos separados por `|`, líneas con CRLF y sin salto al final. Un mes sin operaciones se declara en cero en la Oficina Virtual.
Vencen el 15 del mes siguiente.

## Límites actuales

- SaniGest no registra, y el archivo deja en blanco, los cobros con bonos o certificados de regalo, permutas y otras formas de venta.
- Las facturas anteriores a pedir el tipo de ingreso salen como 1, "Ingresos por operaciones".
- Las facturas desde RD$250 000 exigen el RNC o la cédula del cliente al emitirlas. Las anteriores a esa regla que no lo tengan no
  pueden ir en el archivo.
- Los archivos **no se han validado** con la herramienta de prevalidación de la DGII.

## Criterios que la DGII no detalla

- Una factura que se reenvía por su retención repite el ITBIS facturado.
- Los números sin usar de un rango vencido no van en el 608: ninguno de sus diez tipos de anulación los contempla.
