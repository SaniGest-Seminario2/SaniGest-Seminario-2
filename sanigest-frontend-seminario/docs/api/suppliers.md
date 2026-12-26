# Proveedores: contrato (alta, listado, ficha y edición)

> **Estado.** Alta, listado, ficha y edición: **implementados** en purchasing-service y el gateway (ver
> `docs/supplier-api.md` del backend). Todo está detrás de `VITE_FEATURE_SUPPLIERS` (encendido por defecto).
> `src/mocks/suppliers.ts` simula el contrato en los tests y, con `VITE_MOCK_SUPPLIERS=true`, en el navegador.
> Si el backend cambia algo, actualizar este documento y `src/features/suppliers/model/types.ts` en el mismo PR.

Sigue las convenciones del backend: ruta bajo `/companies/{companyId}`, respuesta `ApiResponse`, autorización en
company-service por gRPC, documento normalizado (solo dígitos) y correos comparados en minúsculas.

## Endpoint

| Método | Ruta | Éxito | Permiso |
|---|---|---|---|
| `POST` | `/companies/{companyId}/suppliers` | 201 `"Proveedor registrado correctamente"` → `SupplierBody` | `SUPPLIERS_CREATE` |
| `POST` | `/companies/{companyId}/suppliers/import` | 200 → `{newCount, existingRows}`; ver `docs/supplier-api.md` del backend | `SUPPLIERS_CREATE` |

- **Permiso**: `SUPPLIERS_CREATE` (OWNER, ADMIN y PURCHASING_MANAGER en `CompanyRolePermissions`). El frontend lo
  consulta en `src/features/suppliers/model/suppliersAccess.ts` para mostrar la ruta y el menú.
- El alta **no es idempotente** y el frontend no la reintenta: tras un 504, repetirla puede devolver 409.
- El actor (`createdBy`) sale del JWT, nunca del cuerpo.

## Tipos

```ts
type SupplyType = 'PRODUCTS' | 'SERVICES' | 'BOTH';
type SupplierCategory = 'MATERIALS_AND_SUPPLIES' | 'TECHNOLOGY_EQUIPMENT' | 'MERCHANDISE'
  | 'FOOD_AND_BEVERAGES' | 'MAINTENANCE' | 'PROFESSIONAL_SERVICES' | 'OTHER';

type CreateSupplierRequest = {
  name: string;                       // obligatorio, ≤ 200 (nombre comercial o razón social)
  taxId?: string;                     // opcional; RNC (9) o cédula (11) con dígito verificador; solo dígitos; único por empresa
  contactName?: string;               // ≤ 150
  phone?: string;                     // mismo regex que clientes
  email?: string;                     // válido, ≤ 254, minúsculas
  address?: string;                   // ≤ 300
  supplyType?: SupplyType;            // defecto BOTH
  category?: SupplierCategory;        // opcional
  paymentTerm?: 'CASH' | 'CREDIT' | 'BOTH';   // defecto CASH
  creditTermDays?: 15 | 30 | 60 | 90; // obligatorio si paymentTerm ≠ CASH; prohibido si es CASH
  status?: 'ACTIVE' | 'INACTIVE';     // defecto ACTIVE
  notes?: string;                     // ≤ 1000
};

type SupplierBody = CreateSupplierRequest & {
  id: string;                         // UUID
  companyId: number;
  createdBy: string;                  // UUID interno del usuario (nunca el `sub` de Keycloak)
  createdAt: string | null;           // ISO-8601 UTC
  updatedAt: string | null;
};
```

- El cliente solo envía las propiedades con valor; el servidor rechaza las no permitidas (`campo: campo no
  permitido`) y aplica los valores por defecto. La respuesta los incluye ya resueltos.
- Teléfono: `^\+?\(?[0-9][0-9 ()-]{6,18}$` (igual que clientes).
- **Categoría**: lista fija por ahora. La administración de categorías ("+ Administrar categorías" de la maqueta)
  queda para después; cuando exista, `category` pasará a ser una referencia a la categoría de la empresa.
- Los productos y servicios suministrados (sección de la maqueta) quedan fuera de este contrato: dependen del
  catálogo.

## Errores

| Estado | Cuándo | `data` |
|---|---|---|
| 400 | Validación. `message: "Error de validación"` | `"campo: mensaje; ..."` (ver abajo) |
| 401 | Sin JWT o JWT inválido | `null` |
| 403 | Sin permiso, o la empresa/membresía no existe (mensaje único, no revela cuál) | `null` |
| 409 | Ya existe un proveedor con el mismo `taxId` en la empresa | `null` |
| 504 | Deadline del gateway. El frontend no reintenta y pide verificar antes de repetir | — |

Textos del 400 (los mismos que clientes donde aplica):

| Campo | Mensaje |
|---|---|
| `name` | `Es obligatorio` · `Debe tener como máximo 200 caracteres` |
| `taxId` | `Debe ser una cédula (11 dígitos) o un RNC (9 dígitos) válido` |
| `phone` | `Debe ser un teléfono válido (10 dígitos con 809, 829 u 849, o internacional con + y código de país)` · `Con crédito, indica un teléfono o un correo` (con `CREDIT` o `BOTH`, si también falta `email`) |
| `email` | `Debe ser un correo electrónico válido` |
| `creditTermDays` | `Es obligatorio cuando la condición de pago es a crédito` · `No aplica cuando la condición de pago es de contado` · `Debe ser 15, 30, 60 o 90 días` · `Debe ser un número entero` (gateway) |
| otros textos | `Debe tener como máximo N caracteres` |

El frontend asigna cada campo del 400 al campo del formulario (`applyServerErrors`); los desconocidos se muestran en
un aviso general. El 409 se muestra en el campo del documento: "Ya existe un proveedor con este documento en la
empresa.".

## Listado: `GET /companies/{companyId}/suppliers`

Exige `SUPPLIERS_READ` (OWNER, ADMIN, PURCHASING_MANAGER, ACCOUNTANT, VIEWER). `200`, mensaje "Proveedores obtenidos".

| Parámetro | Valores | Por defecto |
|---|---|---|
| `page` | 0–10000 (base 0) | 0 |
| `size` | 1–100 | 20 |
| `q` | ≤ 100 caracteres. Nombre, contacto y teléfono (sin distinguir mayúsculas); documento si son solo dígitos (se ignoran guiones y espacios); etiqueta de la categoría (sin acentos). | — |
| `status` | `ACTIVE`, `INACTIVE` | todos |
| `sort` | `name,asc` \| `createdAt,desc` | `name,asc` |

`data` es `Page<SupplierListItem>` (`items`, `page`, `size`, `totalElements`, `totalPages`):

```ts
type SupplierListItem = {
  id: string
  name: string
  taxId: string | null
  contactName: string | null
  phone: string | null
  category: SupplierCategory | null
  paymentTerm: SupplierPaymentTerm
  status: SupplierStatus
  outstandingBalance: string | null // "21450.00"
}
```

`outstandingBalance` es lo que se le debe en operaciones a crédito registradas. Es `null` sin permiso para ver Cuentas por
pagar, y la pantalla muestra "—". Errores: `400` con `campo: mensaje; ...`, `401`, `403`, `404` (la pantalla muestra
"El listado de proveedores aún no está disponible."), `503`/`504` (lectura: se puede reintentar).

## Ficha y edición

| Método | Ruta | Éxito (200) | Permiso |
|---|---|---|---|
| `GET` | `/companies/{companyId}/suppliers/{id}` | `SupplierDetail` | `SUPPLIERS_READ` |
| `PUT` | `/companies/{companyId}/suppliers/{id}` | `SupplierDetail` actualizado | `SUPPLIERS_UPDATE` |

`SUPPLIERS_UPDATE` lo tienen los mismos roles que `SUPPLIERS_CREATE`; purchasing-service lo exige.

```ts
type SupplierDetail = SupplierBody & {
  version: number                    // bloqueo optimista
  outstandingBalance: string | null  // null sin permiso para ver Cuentas por pagar
}

type UpdateSupplierRequest = CreateSupplierRequest & { version: number }
```

- El `PUT` reemplaza **todos** los campos editables: un opcional que no se envía queda vacío. Los enumerados con valor
  por defecto (`supplyType`, `paymentTerm`, `status`) lo toman si no se envían.
- Valida con las mismas reglas que el alta. `version` es obligatoria (`Es obligatorio` · `Debe ser un número entero`) y
  debe ser la del último detalle leído; cada cambio la incrementa (guardar sin cambios, no).
- `id`, `companyId`, `createdBy`, `createdAt` y `outstandingBalance` no se pueden modificar.
- `404` si el proveedor no existe en esa empresa, también si el `id` tiene un formato inválido.
- `409` por documento de otro proveedor de la empresa **o** por `version` desactualizada. El gateway enmascara el
  motivo: la pantalla vuelve a pedir el detalle y compara `version`. Conservar el propio documento no es un duplicado.
- El frontend no reintenta: tras un 504 pudo guardarse, y repetirla daría 409 por la versión.

## Mock (MSW)

`src/mocks/suppliers.ts` (MSW en Node para los tests; en el navegador, con `VITE_MOCK_SUPPLIERS=true` y `npm run dev`) implementa este contrato en memoria, por `companyId`, con 400 ms de latencia: valida con el
mismo esquema que el formulario más las reglas propias del contrato, responde 409 si el `taxId` ya existe en la
empresa y 401 sin header `Authorization`.

Todas las operaciones usan la misma memoria, que guarda el detalle completo (un alta aparece en el listado y tiene ficha) con la misma búsqueda, filtro, orden y
paginación que el servidor. Cada empresa arranca con datos deterministas: las 3 filas de la maqueta (OfiCentro
Dominicana, Servicios Técnicos del Este, Comercial La Duarte) y 25 más, con inactivos, contactos y teléfonos vacíos y
saldos nulos. Esos saldos existen solo en el mock, para probar la columna.
