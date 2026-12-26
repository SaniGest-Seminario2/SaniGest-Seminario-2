# Conciliación bancaria

Cruza las líneas del estado de cuenta de un banco con los [ingresos y egresos](movement-api.md) de esa cuenta: qué coincide, qué
cobró el banco y no está registrado, y qué está registrado y no aparece en el banco. Es del plan Pro
([subscriptions.md](subscriptions.md)). **No cambia ningún saldo ni importe**, así que un mes cerrado no la impide.

```
Frontend ──REST──▶ gateway-service ──gRPC ReconciliationService──▶ billing-service ──▶ PostgreSQL
                                                     (bank_statement_lines, reconciled_movements; lee la vista de movimientos)
```

## Reglas

- Solo cuentas de tipo `BANK` o `CARD`. Una caja no tiene estado de cuenta (400).
- Los importes llevan **signo visto desde la cuenta**: positivo, entra. Una transferencia entre dos bancos propios resta en uno y
  suma en el otro, y se concilia una vez en cada uno.
- Una línea se concilia con **uno o varios** movimientos vigentes que **suman exactamente** su importe: un depósito puede agrupar
  varios cobros, y una liquidación de tarjetas, las ventas menos la comisión. Un movimiento no se reparte entre varias líneas.
- Un movimiento manual conciliado no se puede anular hasta deshacer la conciliación (400 en `reason`).
- Los movimientos antiguos sin cuenta no aparecen en ninguna.

## Importar

El frontend lee el `.xlsx` y envía lotes de hasta 100 líneas; cada lote es todo o nada. Volver a importar el mismo archivo, o uno que
se solapa, **no duplica**: una línea se reconoce por cuenta, fecha, importe, descripción, referencia y `occurrence`, que numera las líneas
idénticas de un archivo (dos comisiones iguales el mismo día son la 1 y la 2). `validateOnly` comprueba sin guardar.

No se guarda el archivo ni el balance que indica el banco. Los nombres de columna que se reconocen están en `statementImport.ts`; no
se han contrastado con archivos reales de cada banco, y para los que no se reconozcan está la plantilla.

## Coincidencias propuestas

`ReconciliationMatcher` propone un movimiento solo cuando **no hay duda**: mismo importe y signo, fecha entre 30 días antes y 5 después
de la del banco, un único candidato para la línea y una única línea para él. Busca por niveles, del más seguro al menos: misma referencia
(`TRF-000451823` = `451823`), mismo día, hasta 3 días y todo el plazo. Lo ambiguo lo elige una persona. Nada se concilia solo:
siempre lo confirma alguien, línea a línea o todas las propuestas del período.

## API

Base: `/companies/{companyId}/money-accounts/{accountId}/reconciliation`. `from` y `to` son obligatorias (como máximo 3 meses).

| Método | Ruta | Permiso | Qué hace |
|---|---|---|---|
| GET | `` | `FINANCE_READ` | Líneas del período (`status`: `PENDING`, `RECONCILED`; `page`, `size`), con sus `movements` o su `suggestion`, el `summary` de todo el período e `included` (si el plan la incluye) |
| GET | `/movements` | `FINANCE_READ` | Movimientos sin conciliar; `search` en número, concepto y referencia |
| POST | `/statement-lines/import` | `FINANCE_MANAGE` + plan | `{rows: [{date, description, reference, amount, occurrence}], validateOnly}` → `{newCount, existingRows}` |
| PUT | `/statement-lines/{lineId}/movements` | `FINANCE_MANAGE` + plan | `{movementIds}` (1 a 100). 400 si no suman; 409 si algo ya estaba conciliado |
| POST | `/suggestions` | `FINANCE_MANAGE` + plan | `{from, to}`: concilia todas las propuestas → `{count}` |
| DELETE | `/statement-lines/{lineId}/movements` | `FINANCE_MANAGE` | Deshace. Repetirla da el mismo resultado |
| DELETE | `/statement-lines` | `FINANCE_MANAGE` | Elimina las líneas **sin conciliar** del período → `{count}` |

Sin el plan, importar y conciliar responden 400 (`plan: …`); consultar, deshacer y eliminar siguen disponibles, para que quien baja de
plan pueda corregir. El plan llega en `GetInvoiceSender.bank_reconciliation` de company-service.

`summary.difference` es el neto del banco menos el de los movimientos en el período. No tiene por qué ser 0: un cheque emitido a fin de
mes aparece en el estado de cuenta siguiente.

## Concurrencia

Importar, conciliar, deshacer y eliminar toman un bloqueo por cuenta (`pg_advisory_xact_lock`). Anular un movimiento no lo toma: se
excluye con el bloqueo de su fila, que conciliar también pide antes de leerla. Los índices únicos de `db/reconciliation.sql` son la
última barrera.
