# API de productos y servicios (Catalog Service)

Listado, resumen, alta, ficha y edición de los artículos de una empresa. Pantallas del frontend: `/products`,
`/products/new`, `/products/{id}` y `/products/{id}/edit`.

## Arquitectura

```text
Frontend ─▶ Gateway (REST, solo forma) ─gRPC─▶ Catalog Service
                                                ├─ ProductPolicy (reglas entre campos)                sin red
                                                ├─ User Service       GetCurrentUser   → UUID actor   solo en el alta
                                                ├─ Company Service    CheckPermissions → PRODUCTS_*   fail-closed
                                                ├─ Purchasing Service GetSupplier      → proveedor principal
                                                └─ @Transactional en catalog-db
```

- Servicio propio (`services/catalog-service`, HTTP 8088, gRPC 50055) con su base `sanigest_catalog`. Contrato en
  `libraries/catalog-contract` (`sanigest.catalog.v1.ProductService`).
- Mismo patrón que [supplier-api.md](supplier-api.md): los roles no se replican; cada operación pregunta a Company
  Service por el usuario del JWT. Autorizar no sustituye el filtro: toda consulta incluye `company_id`.

| Método y ruta (`/companies/{companyId}`) | Permiso | Éxito |
|---|---|---|
| `GET /products` | `PRODUCTS_READ` | 200 "Artículos obtenidos" |
| `GET /products/summary` | `PRODUCTS_READ` | 200 "Resumen obtenido" |
| `POST /products` | `PRODUCTS_CREATE` | 201 "Artículo registrado correctamente" |
| `POST /products/import` | `PRODUCTS_CREATE` | 200 "Archivo comprobado" o "Importación completada" |
| `GET /products/{productId}` | `PRODUCTS_READ` | 200 "Artículo obtenido" |
| `GET /products/{productId}/stock-movements` | `INVENTORY_READ` | 200 "Movimientos obtenidos" |
| `POST /products/stock-adjustments` | `INVENTORY_MANAGE` | 201 "Existencias ajustadas" |
| `PUT /products/{productId}` | `PRODUCTS_UPDATE` | 200 "Artículo actualizado correctamente" |

`PRODUCTS_READ` lo tienen todos los roles; `PRODUCTS_CREATE` y `PRODUCTS_UPDATE`, OWNER, ADMIN y PURCHASING_MANAGER
([company-rbac.md](company-rbac.md)). Sin `PRODUCTS_COST_READ` (BILLER y CASHIER), `cost`, `grossProfit`, `grossMargin` y
`stockValue` llegan `null` en el listado y la ficha: se omiten en el servidor, no solo en la pantalla.

## Alta: `POST /products`

| Campo | Obligatorio | Valores / reglas |
|---|---|---|
| `type` | Sí | `PRODUCT`, `SERVICE` |
| `name` | Sí | ≤ 200 |
| `sku` | No | ≤ 50; letras sin acentos, números, punto, guion, guion bajo y barra. Único por empresa sin distinguir mayúsculas. Sin valor, lo genera el servicio (`PRO-007`, `SER-008`) |
| `category` | Sí | Producto: `OFFICE_SUPPLIES`, `TECHNOLOGY`, `MERCHANDISE`, `FOOD_AND_BEVERAGES`, `OTHER`. Servicio: `CONSULTING`, `MAINTENANCE`, `PROFESSIONAL_SERVICES`, `OTHER` |
| `barcode` | No | ≤ 50; letras sin acentos, números y guiones. Solo productos |
| `unit` | Sí | Producto: `UNIT`, `BOX`, `PACKAGE`, `POUND`, `KILOGRAM`, `LITER`, `METER`. Servicio: `SERVICE`, `HOUR`, `DAY`, `MONTH`, `PROJECT` |
| `description` | No | ≤ 1000 |
| `cost`, `price` | Sí | Texto decimal sin ITBIS, hasta 13 enteros y 2 decimales. `cost` ≥ 0; `price` > 0 |
| `taxRate` | Sí | `"18.00"`, `"16.00"` o `"0.00"` |
| `taxExempt` | No | `true` si está exento; exige `taxRate: "0.00"`. Sin valor = `false`: con tasa 0 es gravado al 0 % (exportaciones) |
| `trackInventory` | Sí | Booleano; siempre `false` en servicios |
| `initialStock` | No | Solo en el alta y con `trackInventory`. Texto decimal ≥ 0, hasta 12 enteros y 4 decimales. Sin valor = 0 |
| `minStock` | Con `trackInventory` | Texto decimal ≥ 0, hasta 12 enteros y 4 decimales |
| `maxStock` | No | Igual que `minStock`, y ≥ `minStock`. Solo con `trackInventory` |
| `location` | No | ≤ 150; solo con `trackInventory` |
| `mainSupplierId` | No | Proveedor de la misma empresa; puede estar inactivo |
| `status` | Sí | `ACTIVE`, `INACTIVE` |
| `availableForSale`, `availableForPurchase` | Sí | Booleanos |

Lo que no aplica se rechaza (400), no se descarta. Cualquier otra propiedad es 400 (`campo: campo no permitido`).

```json
{
  "type": "PRODUCT", "name": "Cartucho de tinta", "category": "TECHNOLOGY", "unit": "UNIT",
  "cost": "850.00", "price": "1250.00", "taxRate": "18.00",
  "trackInventory": true, "initialStock": "3", "minStock": "5",
  "status": "ACTIVE", "availableForSale": true, "availableForPurchase": true
}
```

La respuesta es la ficha. **No es idempotente**: sin `sku`, repetir el alta tras un 504 duplica el artículo.

## Importación: `POST /products/import`

Registra de una vez lo que la empresa ya tiene en una hoja de cálculo. El `.xlsx` se lee y se comprueba en el navegador:
al servidor solo llegan filas, nunca el archivo.

- Permiso: `PRODUCTS_CREATE`. Cuerpo: `{"validateOnly": true, "rows": [ … ]}`, con entre 1 y 100 filas; cada una es el
  cuerpo del alta sin `mainSupplierId`.
- Con `validateOnly: true` comprueba sin registrar nada: es la revisión previa. Sin valor es `false`.
- **Todo o nada** por solicitud: con alguna fila inválida responde 400 y no registra ninguna. El detalle lleva la posición
  (base 0): `rows[3].taxId: mensaje; …`. Si hay muchas filas inválidas, solo las primeras.
- **Repetirla no duplica**: omite las filas que ya existen, sin modificarlas. Un artículo es el mismo si coincide el SKU o, cuando
  la fila no lo trae, el nombre (sin distinguir mayúsculas).
  Las importaciones de una empresa se ejecutan de una en una, así que reintentar tras un 504 es seguro.
- Las filas con SKU se registran antes que las demás, para que uno generado no ocupe el de otra fila. La existencia
  inicial queda en el historial, como en el alta.
- 200 → `{"newCount": 98, "existingRows": [4, 17]}`: las registradas (con `validateOnly`, las que se registrarían) y la
  posición de las omitidas.

La pantalla acepta archivos de hasta 2000 filas y 5 MB y los envía en lotes; si uno falla, los anteriores quedan
registrados y basta con volver a importar.

## Ficha: `GET /products/{productId}`

Los campos del alta (los opcionales sin valor son `null`), `id`, `companyId`, `version`, `createdBy`, `createdAt`,
`updatedAt` y los calculados por el servicio:

| Campo | Cálculo (2 decimales, HALF_UP) |
|---|---|
| `finalPrice` | `price` × (1 + ITBIS) |
| `grossProfit` | `price` − `cost`; puede ser negativo |
| `grossMargin` | Beneficio / precio × 100; `null` con precio 0 |
| `currentStock` | Existencias, sin ceros sobrantes; `null` sin control de inventario, igual que los dos siguientes |
| `stockStatus` | 0 → `OUT_OF_STOCK`; menor que el mínimo → `LOW`; igual → `AT_MINIMUM`; mayor → `AVAILABLE`. Sin mínimo se compara con 0 |
| `stockValue` | Existencias × costo |
| `mainSupplierName` | Nombre en Purchasing Service. `null` si no se pudo consultar: rol sin `SUPPLIERS_READ` (BILLER, CASHIER) o servicio caído. La ficha se muestra igual |

404 si no existe en esa empresa, si es de otra o si el id no es un UUID (no se distinguen).

## Edición: `PUT /products/{productId}`

Cuerpo: el del alta **sin** `initialStock` y con `version` (entero obligatorio, la de la última ficha leída).

- **Reemplaza** todos los campos editables: un opcional que no se envía queda vacío, y sin `sku` se genera otro.
- `type` no cambia. `trackInventory` no se desactiva mientras haya existencias; al activarlo se parte de 0.
- Las existencias no se editan aquí: cambian con los movimientos de inventario y los [ajustes](#ajustes-y-conteo-físico).
- La fila se bloquea (`FOR UPDATE`) y cada cambio incrementa `version`. Guardar sin cambios no escribe.
- `mainSupplierId` solo se comprueba si cambia: conservarlo no depende de Purchasing Service.

## Listado: `GET /products`

| Parámetro | Valores | Por defecto |
|---|---|---|
| `page`, `size` | 0–10000 (base 0); 1–100 | 0; 20 |
| `q` | ≤ 100. Nombre, SKU, código de barras o categoría en español, sin distinguir mayúsculas ni tildes. `%` y `_` son literales | — |
| `code` | ≤ 50. Código de barras o SKU **exacto**, sin distinguir mayúsculas: lo que envía el lector del punto de venta. Puede devolver varios, porque el código de barras no es único | — |
| `type`, `status` | Los del alta | todos |
| `stockStatus` | `AVAILABLE`, `AT_MINIMUM`, `LOW`, `OUT_OF_STOCK`. Excluye lo que no controla existencias | todos |
| `sort` | `name,asc`, `createdAt,desc` | `name,asc` |

`data` = `{items, page, size, totalElements, totalPages}`. Cada item: `id`, `sku`, `name`, `type`, `category`, `cost`,
`price`, `minStock`, `currentStock`, `stockStatus`, `status`.

`GET /products/summary` → `{total, products, services, lowOrOutOfStock}` de toda la empresa, sin filtros.
`lowOrOutOfStock` incluye los que están **en** el mínimo.

## Historial de existencias: `GET /products/{productId}/stock-movements`

Parámetros `page` y `size`, como en el listado. Del movimiento más reciente al más antiguo. `data` = `{items, page, size,
totalElements, totalPages}`. Cada item:

| Campo | Significado |
|---|---|
| `id` | Identificador del movimiento |
| `kind` | `INITIAL` (existencia inicial del alta), `OPENING` (existencias que ya tenía al activarse el historial), `PURCHASE` (compra registrada con recepción completa, o cada recepción posterior), `SALES_INVOICE` (factura emitida), `ADJUSTMENT` (ajuste o conteo físico) |
| `quantity` | Cantidad con signo: positiva si entra, negativa si sale |
| `stockAfter` | Existencias después del movimiento |
| `documentId`, `documentNumber` | Compra, factura o ajuste de origen; `null` en `INITIAL` y `OPENING` |
| `reason`, `notes` | Motivo y explicación de un ajuste; `null` en los demás |
| `occurredAt` | Instante ISO-8601 en UTC |

404 en los mismos casos que la ficha. Las compras y las facturas llegan por Kafka
([stock-movements.md](stock-movements.md)), así que pueden tardar unos segundos en aparecer.

## Ajustes y conteo físico

`POST /products/stock-adjustments`, con `Idempotency-Key` (UUID) obligatoria. Corrige un producto o registra un conteo de
varios. Todo o nada. Cada ajuste lleva su número por empresa (`AJU-000001`), guarda quién lo hizo y es inmutable: un error se
corrige con otro ajuste.

```json
{
  "reason": "DAMAGE", "notes": "Dos cajas mojadas",
  "lines": [{ "productId": "…", "expectedStock": "12", "countedStock": "10" }]
}
```

| Campo | Regla |
|---|---|
| `reason` | `COUNT` (conteo físico), `DAMAGE` (daño o vencimiento), `LOSS` (pérdida o robo) o `CORRECTION` (error de registro) |
| `notes` | ≤ 500. Obligatorio salvo en `COUNT` |
| `lines` | 1–200, sin productos repetidos; cada producto controla existencias |
| `expectedStock` | Las existencias que vio quien contó |
| `countedStock` | Las que hay: pasan a ser las del producto. Iguales solo en `COUNT`; menores en `DAMAGE` y `LOSS` |

Respuesta: `{ id, number, countedProducts, changedProducts, createdAt }`. Lo que coincide queda guardado como contado, sin
movimiento en el historial.

400 en `lines[i].countedStock`, sin registrar nada, si:

- las existencias ya no son `expectedStock`: se vendió o compró mientras se contaba, y escribir lo contado borraría ese movimiento;
- hay una factura del producto cuyo movimiento aún no llega (una [reserva](stock-movements.md#reserva-de-existencias-al-emitir)
  vigente): esas unidades se descontarían dos veces. Suele durar segundos; una reserva huérfana, hasta 24 h.

Un ajuste no cambia el estado de resultados ni los reportes de la DGII: la pérdida de mercancía no se registra como gasto.

## Errores

| Situación | HTTP |
|---|---|
| Sin header `Authorization` | 401 (antes de leer el cuerpo) |
| Forma o reglas incumplidas; `mainSupplierId` que no existe en la empresa | 400, `data: "campo: mensaje; ..."` |
| Sin membresía activa o sin el permiso | 403 (mensaje único) |
| No existe en la empresa | 404 |
| SKU repetido o `version` desactualizada (el gateway no revela cuál) | 409 |
| Company/User Service caídos o lentos; Purchasing Service, solo al asignar un proveedor | 503 / 504 |

## Datos y seguridad

- Tablas `products` y `product_sku_counters`; restricciones en `db/products.sql`: índice único `(company_id, lower(sku))`
  y `CHECK` con las mismas reglas que `ProductPolicy`.
- El SKU generado sale de un contador por empresa, común a productos y servicios, que se bloquea durante el alta: dos
  simultáneas no repiten número. Salta los SKU escritos a mano.
- `main_supplier_id` no tiene clave foránea (otra base). Los proveedores no se eliminan, así que no queda huérfano.
- Los logs llevan `companyId`, `productId`, código y duración; nunca costos ni precios.
- Métricas: `sanigest.catalog.operation{operation,outcome}` y `sanigest.catalog.operation.duration`.
- **Decimales de las cantidades**: el servicio admite 4. No aplica `general.quantityDecimals` de la empresa porque
  leerlo exige `COMPANY_SETTINGS_READ`, que PURCHASING_MANAGER no tiene; lo aplica el formulario.

## Despliegue local

Añadir a `.env` `CATALOG_DB_PASSWORD` y `CATALOG_SERVICE_CLIENT_SECRET` (`openssl rand -hex 32`) y ejecutar
`docker compose up -d --build catalog-service gateway-service`. `keycloak-provisioner` crea el client scope
`sanigest.catalog.delegated`, el cliente `sanigest-catalog-service` y añade el scope al gateway. Después hay que
reiniciar company-service, user-service y purchasing-service (leen su matriz de llamantes al arrancar).
