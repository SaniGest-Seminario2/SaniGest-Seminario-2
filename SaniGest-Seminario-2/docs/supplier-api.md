# API de proveedores (Purchasing Service)

Alta, listado, ficha y edición de los proveedores de una empresa. Pantallas del frontend: `/suppliers`,
`/suppliers/new`, `/suppliers/{id}` y `/suppliers/{id}/edit`.

## Arquitectura

```text
Frontend ─▶ Gateway (REST, solo forma) ─gRPC─▶ Purchasing Service
                                                ├─ SupplierPolicy (documento y plazo de crédito)  sin red
                                                ├─ User Service    GetCurrentUser   → UUID actor  fuera de transacción
                                                ├─ Company Service CheckPermissions → SUPPLIERS_CREATE (fail-closed)
                                                └─ @Transactional INSERT en purchasing-db
```

- Servicio propio del dominio de compras (`services/purchasing-service`, HTTP 8087, gRPC 50054) con su base
  `sanigest_purchasing`. Contrato en `libraries/purchasing-contract` (`sanigest.purchasing.v1.SupplierService`).
- Mismo patrón que [customer-api.md](customer-api.md): los roles no se replican; cada operación pregunta a Company
  Service por el usuario del JWT. Si Company o User Service no responden, se deniega (503/504, nunca 201).
- Autorizar no sustituye el filtro: toda consulta incluye `company_id`.

## `POST /companies/{companyId}/suppliers`

Permiso: `SUPPLIERS_CREATE` (OWNER, ADMIN, PURCHASING_MANAGER; ver [company-rbac.md](company-rbac.md)).

| Campo (JSON) | Formulario | Obligatorio | Valores / reglas |
|---|---|---|---|
| `name` | Nombre comercial o razón social | Sí | ≤ 200 |
| `taxId` | RNC o cédula | Sí | Con o sin guiones. RNC (9) o cédula (11) con dígito verificador; se guarda solo con dígitos. Único por empresa |
| `contactName` | Persona de contacto | No | ≤ 150 |
| `phone` | Teléfono | Con `CREDIT`/`BOTH`, si falta `email` | 10 dígitos con área 809, 829 u 849; extranjero con `+` y código de país (máx. 20 caracteres) (igual que clientes) |
| `email` | Correo electrónico | No | ≤ 254; se guarda en minúsculas |
| `address` | Dirección | No | ≤ 300 |
| `supplyType` | Tipo de suministro | No | `BOTH` (productos y servicios, defecto), `PRODUCTS`, `SERVICES` |
| `category` | Categoría principal | Sí | `MATERIALS_AND_SUPPLIES`, `TECHNOLOGY_EQUIPMENT`, `MERCHANDISE`, `FOOD_AND_BEVERAGES`, `MAINTENANCE`, `PROFESSIONAL_SERVICES`, `OTHER` |
| `paymentTerm` | Condición de pago | No | `CASH` (contado, defecto), `CREDIT`, `BOTH` |
| `creditTermDays` | Plazo de crédito | Con `CREDIT`/`BOTH` | Entero `15`, `30`, `60` o `90`. Prohibido con `CASH` ("No aplica") |
| `status` | Estado del proveedor | No | `ACTIVE` (defecto), `INACTIVE` |
| `notes` | Observaciones | No | ≤ 1000 |

A crédito hace falta un teléfono o un correo. Si faltan los dos, el error llega en `phone`: `Con crédito, indica un
teléfono o un correo`. También se aplica al editar.

Los proveedores guardados antes de exigir documento y categoría siguen visibles y utilizables; al editarlos hay que
completarlos.

Cualquier otra propiedad es 400 (`campo: campo no permitido`). El actor (`createdBy`) sale del JWT.

La categoría es una lista fija por ahora. La administración de categorías por empresa y los productos/servicios
suministrados (secciones de la maqueta) quedan fuera de este endpoint.

```json
{
  "name": "Distribuidora Sol SRL",
  "taxId": "4-01-00755-1",
  "contactName": "Luis Gómez",
  "phone": "809-555-1234",
  "email": "compras@sol.do",
  "supplyType": "PRODUCTS",
  "category": "MATERIALS_AND_SUPPLIES",
  "paymentTerm": "CREDIT",
  "creditTermDays": 30
}
```

201 → `ApiResponse.success("Proveedor registrado correctamente", proveedor)`, con `id` (UUID), los campos
normalizados, `createdBy`, `createdAt` y `updatedAt` (ISO-8601 UTC). Los opcionales sin valor son `null` (también
`creditTermDays` con contado).

| Situación | HTTP |
|---|---|
| Sin header `Authorization` | 401 (antes de leer el cuerpo) |
| Forma inválida, documento inválido o regla del plazo incumplida | 400 `Error de validación`, `data: "campo: mensaje; ..."` |
| Sin membresía activa o sin `SUPPLIERS_CREATE` | 403 (mensaje único, no revela si la empresa existe) |
| Documento ya registrado en la empresa | 409 |
| Company/User Service caídos o lentos | 503 / 504 (no se reintenta: tras un 504 el alta pudo confirmarse; repetirla da 409) |

Mensajes del plazo: `creditTermDays: Es obligatorio cuando la condición de pago es a crédito`,
`creditTermDays: No aplica cuando la condición de pago es de contado`, `creditTermDays: Debe ser 15, 30, 60 o 90 días`
y, en el gateway, `creditTermDays: Debe ser un número entero`.

## Importación: `POST /companies/{companyId}/suppliers/import`

Registra de una vez lo que la empresa ya tiene en una hoja de cálculo. El `.xlsx` se lee y se comprueba en el navegador:
al servidor solo llegan filas, nunca el archivo.

- Permiso: `SUPPLIERS_CREATE`. Cuerpo: `{"validateOnly": true, "rows": [ … ]}`, con entre 1 y 100 filas; cada una es el
  cuerpo del alta.
- Con `validateOnly: true` comprueba sin registrar nada: es la revisión previa. Sin valor es `false`.
- **Todo o nada** por solicitud: con alguna fila inválida responde 400 y no registra ninguna. El detalle lleva la posición
  (base 0): `rows[3].taxId: mensaje; …`. Si hay muchas filas inválidas, solo las primeras.
- **Repetirla no duplica**: omite los proveedores cuyo documento ya existe en la empresa, sin modificarlos. Las
  importaciones de una empresa se ejecutan de una en una, así que reintentar tras un 504 es seguro.
- 200 → `{"newCount": 98, "existingRows": [4, 17]}`: los registrados (con `validateOnly`, los que se registrarían) y la
  posición de los omitidos.

La pantalla acepta archivos de hasta 2000 filas y 5 MB y los envía en lotes; si uno falla, los anteriores quedan
registrados y basta con volver a importar. En el archivo, una categoría vacía es "Otros".

## `GET /companies/{companyId}/suppliers`

Listado paginado. Exige `SUPPLIERS_READ` (OWNER, ADMIN, PURCHASING_MANAGER, ACCOUNTANT, VIEWER). Respuesta `200`, mensaje "Proveedores obtenidos".

| Parámetro | Valores | Por defecto |
|---|---|---|
| `page` | 0–10000 (base 0) | 0 |
| `size` | 1–100 | 20 |
| `q` | ≤ 100 caracteres. Busca (sin distinguir mayúsculas) en nombre, contacto y teléfono; en el documento si son solo dígitos (se ignoran guiones y espacios); y en la etiqueta en español de la categoría (sin acentos). `%` y `_` son literales. | — |
| `status` | `ACTIVE`, `INACTIVE` | todos |
| `sort` | `name,asc`, `createdAt,desc` | `name,asc` |

`data` = `{items, page, size, totalElements, totalPages}`. Cada item: `id`, `name`, `taxId`, `contactName`, `phone`, `category`, `paymentTerm`, `status`, `outstandingBalance`. Los opcionales vacíos son `null`.

`outstandingBalance` (cadena con 2 decimales) es la suma de los saldos de sus registros a crédito en
[Cuentas por pagar](payable-api.md): sube al registrar una operación a crédito y baja con cada pago. Los borradores y las
operaciones de contado no cuentan. Es `"0.00"` si no se le debe nada, y `null` si el usuario no tiene `PAYABLES_READ` o no
puede leer ningún tipo de registro. Solo suma los tipos que puede leer (`PURCHASES_READ`, `EXPENSES_READ`).

Errores: `400` parámetros inválidos, `401`, `403` sin permiso (mensaje único), `503`/`504`. Es una lectura: se puede reintentar.

## `GET /companies/{companyId}/suppliers/{supplierId}`

Ficha. Exige `SUPPLIERS_READ`. Respuesta `200`, mensaje "Proveedor obtenido". `data` = los campos de la respuesta del alta
más:

| Campo | Significado |
|---|---|
| `version` | Versión para el bloqueo optimista (0 al crearlo). Se devuelve tal cual en el `PUT` |
| `outstandingBalance` | Igual que en el listado |

`404` si el proveedor no existe en esa empresa, si es de otra o si el id no es un UUID (no se distinguen). Resto de
errores: `401`, `403`, `503`/`504`. Es una lectura: se puede reintentar.

## `PUT /companies/{companyId}/suppliers/{supplierId}`

Exige `SUPPLIERS_UPDATE` (OWNER, ADMIN, PURCHASING_MANAGER). Cuerpo: el del alta, con las mismas reglas, más `version`
(entero obligatorio). Respuesta `200`, mensaje "Proveedor actualizado correctamente", con la ficha ya actualizada.

- **Reemplaza** todos los campos editables: un opcional que no se envía queda vacío; `supplyType`, `paymentTerm` y
  `status` toman su valor por defecto. `id`, `companyId`, `createdBy` y `createdAt` no cambian (enviarlos es 400).
- Cada cambio incrementa `version`. Guardar sin cambios responde `200` con la misma versión y no escribe.
- La fila se bloquea (`FOR UPDATE`) durante la edición: de dos simultáneas con la misma versión solo se guarda una.
- No se resuelve el actor en User Service: todavía no se guarda quién editó.

| Situación | HTTP |
|---|---|
| Forma o reglas incumplidas (`version: Es obligatorio`, `version: Debe ser un número entero`, y las del alta) | 400 |
| Sin membresía activa o sin `SUPPLIERS_UPDATE` | 403 |
| No existe en la empresa o id mal formado | 404 |
| `version` desactualizada, o documento de **otro** proveedor de la empresa (conservar el propio es válido) | 409 |
| Dependencias caídas o lentas | 503 / 504 (no se reintenta: pudo guardarse, y repetirla da 409) |

El gateway no revela el motivo del 409: el cliente vuelve a pedir la ficha y compara `version`.

## Datos y seguridad

- Tabla `suppliers`; restricciones en `db/suppliers.sql`: índice único parcial `(company_id, tax_id)` cuando hay
  documento, `CHECK` de 9 u 11 dígitos y `CHECK` del plazo según la condición de pago (misma regla que
  `SupplierPolicy`).
- Datos de contacto: los mensajes del proto están marcados `SENSIBLE`; entidad, comando y DTO sobrescriben
  `toString()`; los logs solo llevan `companyId`, `supplierId`, código y duración.
- Métricas: `sanigest.purchasing.operation{operation,outcome}` y `sanigest.purchasing.operation.duration`.
- Sin eventos Kafka por ahora: ningún servicio consume altas de proveedores. Cuando compras o CxP los necesite, se
  publicará `purchasing.supplier.created` mediante outbox ([company-outbox.md](company-outbox.md)).

## Despliegue local

Añadir a `.env` `PURCHASING_DB_PASSWORD` y `PURCHASING_SERVICE_CLIENT_SECRET` (`openssl rand -hex 32`) y ejecutar
`docker compose up -d --build purchasing-service gateway-service`. `keycloak-provisioner` crea el client scope
`sanigest.purchasing.delegated`, el cliente `sanigest-purchasing-service` y añade el scope al gateway. Después hay que
reiniciar company-service y user-service (leen su matriz de llamantes al arrancar) y el gateway si ya estaba en marcha
(su token de servicio cacheado no tiene aún la audiencia nueva, ≤ 15 min).
