# Ingresos y egresos: contrato

El contrato oficial es [`docs/movement-api.md`](../../../../../SaniGest-Seminario-2/docs/movement-api.md) del backend
(SaniGest-Seminario-2), implementado en billing-service. Referencias: `MovementGatewayController.java` y
`libraries/billing-contract/src/main/proto/movement.proto`. Si algo de aquí lo contradice, manda la doc.

Las pantallas van detrás de `VITE_FEATURE_MOVEMENTS=true` (encendido en `.env.example`). `VITE_MOCK_MOVEMENTS=false`: el
mock (`src/mocks/movements.ts`) queda para los tests. Si el contrato cambia, actualizar `model/types.ts`, el mock y estas
notas en el mismo PR.

## Notas del frontend

- **Acceso** (`model/movementsAccess.ts`, el único sitio que lo decide; solo oculta, el servidor autoriza):
  `FINANCE_READ` para ver, `FINANCE_MANAGE` para registrar, anular y adjuntar soportes, y `REPORTS_EXPORT` para el CSV. "Consultar origen" exige
  además el acceso al módulo de ese origen: Cuentas por cobrar, Facturación, Cuentas por pagar o Compras.
- **Cuentas**: el botón "Cuentas" (`FINANCE_MANAGE`) gestiona el catálogo de la empresa. El formulario solo ofrece las
  activas; el detalle muestra el nombre actual.
- **Elegir la cuenta** (`features/shared-ledger/AccountField.tsx`): común a cobros, pagos, caja y operaciones de contado.
  Según el medio propone la cuenta solo si es la única activa de su tipo; con varias, elige el usuario.
- **Operaciones antiguas**: sin cuenta se muestra "No especificada" y, si son de contado, sin medio, "No especificado".
- **Filtros en la URL**: `q` (al API como `search`), `from`, `to`, `type`, `origin`, `method`, `category` y `page`.
- **Vistas**: un botón alterna el listado y "Flujo de efectivo por fecha" (`view=flow` en la URL, no va al API). Los
  filtros solo se ven en el listado, pero siguen aplicados en el flujo, que lo avisa.
- **Indicadores y gráficos**: siempre del `summary`; el cliente no suma filas ni calcula saldos.
- **Saldos**: suman las cuentas con saldo de partida y solo dependen de las fechas. Con `null` se muestra "Sin datos". Una
  nota bajo los indicadores dice qué cuentas activas faltan (`balanceNotes`, con `GET /money-accounts/balances`).
- **Saldo de partida**: se fija o corrige en "Cuentas", que también muestra el saldo actual de cada una.
- **Pagos a proveedores y compras de contado**: llegan a billing-service por Kafka; uno recién registrado puede tardar unos segundos en
  aparecer.
- **Idempotencia**: una clave por apertura del formulario. Tras un 504 los campos se bloquean y solo cabe "Reintentar"
  (mismo cuerpo y misma clave) o cerrar: con otro cuerpo, el servidor devolvería el movimiento anterior.
- **Exportar CSV**: lo arma el servidor con los filtros de la pantalla, sin la página; si se pasa del máximo, se muestra su
  motivo. `shared/lib/csv.ts` queda para ventas y para el mock.
- **Anular** (solo manuales, en el detalle): pide el motivo. Un 409 (otra persona se adelantó) o un 504 vuelven al detalle
  releído, con un aviso. En el listado queda "Anulado" y con el importe tachado.
- **Soporte** (solo manuales): tipo y tamaño se comprueban antes de subir (`supportProblem`). Subir y descargar tienen 60 s
  de plazo. El archivo no pasa por el store: la mutación lo descarga y devuelve `null`.
- **Conciliación bancaria** (`features/reconciliation`, ruta `/movements/reconciliation`): contrato en
  [`docs/bank-reconciliation.md`](../../../../../SaniGest-Seminario-2/docs/bank-reconciliation.md); mismo flag, permisos y mock que esta pantalla.
- **Mock autónomo**: sus `REC-9xxxxx` y `PAG-9xxxxx` no existen en otros módulos. Muestra "Datos de prueba" y "Consultar
  origen" deshabilitado. Fecha inyectable (`createMovementsHandlers({ now })`).
