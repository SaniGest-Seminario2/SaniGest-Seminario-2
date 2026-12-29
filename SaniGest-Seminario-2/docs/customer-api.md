# API de clientes (Customer Service)

Alta y edición de clientes de una empresa: formularios **Clientes → Nuevo cliente** y **Editar** del frontend.

## Arquitectura

```text
Frontend ─▶ Gateway (REST, solo forma) ─gRPC─▶ Customer Service
                                                ├─ CustomerPolicy (documento y comprobante)       sin red
                                                ├─ User Service    GetCurrentUser   → UUID actor  fuera de transacción
                                                ├─ Company Service CheckPermissions → CUSTOMERS_CREATE (fail-closed)
                                                └─ @Transactional INSERT en customer-db
```

- Servicio propio (`services/customer-service`, HTTP 8086, gRPC 50053) con su base `sanigest_customer`.
- Los roles y permisos **no** se replican: cada operación pregunta a Company Service (`CheckPermissions`) por el
  usuario del JWT. Sin caché; si Company o User Service no responden, se deniega (503/504, nunca 201).
- Autorizar no sustituye el filtro: toda consulta incluye `company_id`.

## `POST /companies/{companyId}/customers`

Permiso: `CUSTOMERS_CREATE` (OWNER, ADMIN, BILLER, SELLER; ver [company-rbac.md](company-rbac.md)).

| Campo (JSON) | Formulario | Obligatorio | Valores / reglas |
|---|---|---|---|
| `customerType` | Tipo de cliente | Sí | `INDIVIDUAL` (persona física), `LEGAL_ENTITY` (persona jurídica) |
| `fullName` | Nombre completo | Sí | ≤ 200 |
| `taxId` | Cédula o RNC | Según comprobante | Con o sin guiones. Física: cédula (11) o RNC (9); jurídica: RNC (9). Se valida el dígito verificador y se guarda solo con dígitos. Único por empresa |
| `primaryPhone` | Teléfono principal | Con `CREDIT`/`BOTH`, si falta `email` | 10 dígitos con área 809, 829 u 849; extranjero con `+` y código de país (máx. 20 caracteres) |
| `email` | Correo electrónico | Con `CREDIT`/`BOTH`, si falta `primaryPhone` | Se guarda en minúsculas |
| `secondaryPhone` | Teléfono alternativo | No | Como `primaryPhone` |
| `address` | Dirección | No | ≤ 300 |
| `province` / `municipality` | Provincia / Municipio | No | ≤ 100 |
| `country` | País | No | Por defecto `República Dominicana` |
| `fiscalReceiptType` | Comprobante habitual | No | `FINAL_CONSUMER` (B02, defecto), `TAX_CREDIT` (B01), `SPECIAL_REGIME` (B14), `GOVERNMENTAL` (B15). B01/B14/B15 exigen `taxId` |
| `paymentTerm` | Condición de pago | No | `CASH` (defecto), `CREDIT`, `BOTH` |
| `category` | Categoría | No | `REGULAR` (defecto), `FREQUENT`, `WHOLESALE`, `CORPORATE` |
| `status` | Estado | No | `ACTIVE` (defecto), `INACTIVE` |
| `notes` | Observaciones | No | ≤ 1000 |

A crédito hace falta un teléfono principal o un correo para poder cobrar. Si faltan los dos, el error llega en
`primaryPhone`: `Con crédito, indica un teléfono o un correo`.

Cualquier otra propiedad es 400 (`campo: campo no permitido`). El actor (`createdBy`) sale del JWT.

```json
{
  "customerType": "LEGAL_ENTITY",
  "fullName": "Distribuidora La Económica SRL",
  "taxId": "4-01-00755-1",
  "primaryPhone": "809-555-1234",
  "email": "compras@laeconomica.do",
  "fiscalReceiptType": "TAX_CREDIT",
  "paymentTerm": "CREDIT",
  "category": "WHOLESALE"
}
```

201 → `ApiResponse.success("Cliente registrado correctamente", cliente)`, con `id` (UUID), los campos normalizados,
`createdBy`, `createdAt`, `updatedAt` (ISO-8601 UTC) y `version`. Los opcionales sin valor son `null`.

| Situación | HTTP |
|---|---|
| Sin header `Authorization` | 401 (antes de leer el cuerpo) |
| Forma inválida, documento inválido o falta el documento para B01/B14/B15 | 400 `Error de validación`, `data: "campo: mensaje; ..."` |
| Sin membresía activa o sin `CUSTOMERS_CREATE` | 403 (mensaje único, no revela si la empresa existe) |
| Documento ya registrado en la empresa | 409 |
| Company/User Service caídos o lentos | 503 / 504 (no se reintenta: tras un 504 el alta pudo confirmarse; repetirla da 409) |

## `PUT /companies/{companyId}/customers/{customerId}`

Permiso: `CUSTOMERS_UPDATE` (OWNER, ADMIN, BILLER). Se conserva con la suscripción vencida, para poder corregir el cliente
de una factura que la DGII rechazó ([electronic-invoicing.md](electronic-invoicing.md)).

- Cuerpo: el del alta más `version` (obligatoria, la de la última ficha leída). Reemplaza todos los campos editables: un
  opcional que no se envía queda vacío o con su valor por defecto. Mismas reglas que el alta.
- 200 → `"Cliente actualizado correctamente"` y la ficha con la `version` nueva.
- 404 si no existe en la empresa. 409 si otra persona lo modificó antes o si el documento es de otro cliente.
- Las facturas ya emitidas conservan los datos con los que se emitieron.

## Importación: `POST /companies/{companyId}/customers/import`

Registra de una vez lo que la empresa ya tiene en una hoja de cálculo. El `.xlsx` se lee y se comprueba en el navegador:
al servidor solo llegan filas, nunca el archivo.

- Permiso: `CUSTOMERS_CREATE`. Cuerpo: `{"validateOnly": true, "rows": [ … ]}`, con entre 1 y 100 filas; cada una es el
  cuerpo del alta.
- Con `validateOnly: true` comprueba sin registrar nada: es la revisión previa. Sin valor es `false`.
- **Todo o nada** por solicitud: con alguna fila inválida responde 400 y no registra ninguna. El detalle lleva la posición
  (base 0): `rows[3].taxId: mensaje; …`. Si hay muchas filas inválidas, solo las primeras.
- **Repetirla no duplica**: omite las filas que ya existen, sin modificarlas. Un cliente es el mismo si coincide el documento o,
  cuando la fila no lo trae, el nombre (sin distinguir mayúsculas).
  Las importaciones de una empresa se ejecutan de una en una, así que reintentar tras un 504 es seguro.
- 200 → `{"newCount": 98, "existingRows": [4, 17]}`: las registradas (con `validateOnly`, las que se registrarían) y la
  posición de las omitidas.

La pantalla acepta archivos de hasta 2000 filas y 5 MB y los envía en lotes; si uno falla, los anteriores quedan
registrados y basta con volver a importar.

## Búsqueda interna: `FindCustomers`

RPC para otros servicios, sin ruta REST: hasta 100 documentos y 100 nombres (sin distinguir mayúsculas) → id, nombre y documento de
los que existen en la empresa, activos o no. Exige `CUSTOMERS_READ`. La usa billing-service al importar
[saldos iniciales](receivable-api.md#saldos-iniciales).

## Datos y seguridad

- Tabla `customers`; restricciones en `db/customers.sql`: índice único parcial `(company_id, tax_id)` cuando hay
  documento y `CHECK` de 9 u 11 dígitos.
- Datos personales: los mensajes del proto están marcados `SENSIBLE`; entidades y DTOs sobrescriben `toString()`; los
  logs solo llevan `companyId`, `customerId`, código y duración.
- Métricas: `sanigest.customer.operation{operation,outcome}` y `sanigest.customer.operation.duration`.
- Sin eventos Kafka por ahora: ningún servicio consume altas de clientes. Cuando facturación o CxC los necesite, se
  publicará `customer.customer.created` mediante outbox ([company-outbox.md](company-outbox.md)).

## Despliegue local

Añadir a `.env` `CUSTOMER_DB_PASSWORD` y `CUSTOMER_SERVICE_CLIENT_SECRET` (`openssl rand -hex 32`) y ejecutar
`docker compose up -d`. `keycloak-provisioner` crea el client scope `sanigest.customer.delegated`, el cliente
`sanigest-customer-service` y añade el scope al gateway; después hay que reiniciar el gateway (su token de servicio
cacheado no tiene aún la audiencia nueva, ≤ 15 min).
