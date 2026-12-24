# Clientes: contrato propuesto (listado, resumen, ficha y edición)

> **Estado: parcial.** customer-service implementa el alta (`POST`), el listado (`GET .../customers`) y la ficha
> (`GET .../customers/{id}`, el mismo cuerpo que el alta: sin `version` ni `outstandingBalance`). Para esos dos
> endpoints manda `docs/invoice-api.md` del backend; este documento queda como contrato **propuesto** de lo que falta:
> el resumen (`GET .../customers/summary`), la edición (`PUT`), `version` y `creditTermDays`.
>
> Flags: `VITE_FEATURE_CUSTOMERS` (encendido por defecto) muestra el listado y la ficha contra el backend real.
> `VITE_FEATURE_CUSTOMERS_EDIT` (apagado) muestra "Editar", la ruta de edición y los indicadores; `VITE_MOCK_CUSTOMERS`
> también los enciende, porque con él todo el módulo es simulado. Sin ninguno de los dos no se mezclan datos reales con
> datos de prueba. `src/mocks/customers.ts` simula todo en los tests.
>
> **Filtros del listado en la URL**: `q`, `status` (`ACTIVE`, `INACTIVE`) y `page`, los mismos nombres que el API; no
> se perdió ninguno. `sort` no se expone en la pantalla (el servidor usa `name,asc`). La búsqueda distingue acentos
> ("vasquez" no encuentra "Vásquez"): limitación del backend, pendiente de una columna normalizada.
> Si algo cambia, actualizar este documento y `src/features/customers/model/types.ts` en el mismo PR.

Sigue las convenciones del backend: rutas bajo `/companies/{companyId}`, respuesta `ApiResponse`, autorización en
company-service por gRPC, documento normalizado (solo dígitos) y correo en minúsculas.

## Endpoints

| Método | Ruta | Éxito (200) | Permiso propuesto |
|---|---|---|---|
| `GET` | `/companies/{companyId}/customers` | `Page<CustomerListItem>` | `CUSTOMERS_READ` |
| `GET` | `/companies/{companyId}/customers/summary` | `CustomersSummary` | `CUSTOMERS_READ` |
| `GET` | `/companies/{companyId}/customers/{id}` | `CustomerDetail` | `CUSTOMERS_READ` |
| `PUT` | `/companies/{companyId}/customers/{id}` | `CustomerDetail` actualizado | `CUSTOMERS_UPDATE` |

`CUSTOMERS_READ` y `CUSTOMERS_UPDATE` ya existen en `CompanyPermission` de company-service y están asignados a los
roles; falta que customer-service los exija. `summary` es un segmento fijo: no debe interpretarse como `{id}`.

## Tipos

```ts
type CustomerListItem = {
  id: string
  customerType: 'INDIVIDUAL' | 'LEGAL_ENTITY'
  fullName: string
  taxId: string | null
  primaryPhone: string | null
  paymentTerm: 'CASH' | 'CREDIT' | 'BOTH'
  status: 'ACTIVE' | 'INACTIVE'
  outstandingBalance: string | null   // "84500.00"
}

type CustomersSummary = {             // toda la empresa, sin filtros
  totalCustomers: number
  activeCustomers: number
  customersWithBalance: number | null
  outstandingBalance: string | null
}

// `CustomerBody` es la respuesta del alta, que no cambia.
type CustomerDetail = Omit<CustomerBody, 'country'> & {
  country: string | null              // el PUT permite vaciarlo; el alta lo rellena
  version: number                     // bloqueo optimista
  outstandingBalance: string | null
}

type UpdateCustomerRequest = CreateCustomerRequest & { version: number }
```

`outstandingBalance` es siempre `null` en estas respuestas: el saldo sale de
`GET /companies/{companyId}/receivables/customer-balances?customerIds=a,b` (1 a 100 ids, `RECEIVABLES_READ`). Sin ese
permiso, la columna y el campo no se muestran.

Con `paymentTerm` `CREDIT` o `BOTH` hace falta `primaryPhone` o `email`; si faltan los dos, 400 en `primaryPhone`:
`Con crédito, indica un teléfono o un correo`.

## Listado

| Parámetro | Valores | Por defecto |
|---|---|---|
| `page` | 0–10000 (base 0) | 0 |
| `size` | 1–100 | 20 |
| `q` | ≤ 100 caracteres. Nombre, teléfono y correo, sin distinguir mayúsculas ni acentos; documento si son solo dígitos (se ignoran guiones y espacios). | — |
| `status` | `ACTIVE`, `INACTIVE` | todos |
| `sort` | `name,asc` \| `createdAt,desc` | `name,asc` |

## Edición (`PUT`)

- Reemplaza **todos** los campos editables: un opcional que no se envía queda vacío (`null`). Los enumerados que no se
  envían toman el valor por defecto del alta.
- Valida con las mismas reglas que el alta. `version` es obligatoria y debe ser la del último detalle leído; cada
  actualización la incrementa.
- `id`, `companyId`, `createdBy`, `createdAt` y `outstandingBalance` no se pueden modificar.
- El frontend no reintenta: tras un 504 pudo guardarse, y repetirla daría 409 por la versión.

## Errores

| Estado | Cuándo | `data` |
|---|---|---|
| 400 | Validación (`version` incluida: `Es obligatorio` · `Debe ser un número entero`) o parámetros del listado | `"campo: mensaje; ..."` |
| 401 | Sin JWT o JWT inválido | `null` |
| 403 | Sin permiso, o la empresa/membresía no existe | `null` |
| 404 | El cliente no existe en esa empresa (también si el `id` tiene un formato inválido) | `null` |
| 409 | `PUT`: documento de otro cliente de la empresa **o** `version` desactualizada | `null` |
| 504 | Deadline del gateway | — |

El gateway enmascara el motivo del 409. La pantalla vuelve a pedir el detalle y compara `version`: si cambió, otro
usuario lo modificó; si no, el documento está duplicado. Conservar el propio documento no es un duplicado.

## Mock (MSW)

`src/mocks/customers.ts` guarda en memoria el detalle completo, por `companyId`; el listado y el resumen se derivan de
él. Cada empresa arranca con las 3 filas de la maqueta y 25 más. Los saldos existen solo en el mock.

El `POST` **no** se simula: sigue yendo al backend real. Con el mock encendido, un cliente recién creado no aparece en el
listado y su ficha responde 404.
