# Configuración de empresa: contrato

> **Estado: implementado** en company-service y el gateway (ver `docs/company-settings.md` del backend). La pestaña
> *Empresa y equipo → Configuración* está encendida por defecto (`VITE_FEATURE_COMPANY_SETTINGS`) y consume la API real.
> Si el backend cambia algo, actualizar este documento y `src/features/company-settings/model/types.ts` en el mismo PR.

Sigue las convenciones del backend: ruta bajo `/companies/{companyId}`, respuesta `ApiResponse`, autorización en
company-service, dinero como `BigDecimal` con escala 2 y `HALF_UP`.

## Endpoints

| Método | Ruta | Éxito | Permiso propuesto |
|---|---|---|---|
| `GET` | `/companies/{companyId}/settings` | 200 `"Configuración obtenida"` → `CompanySettingsBody` | `COMPANY_SETTINGS_READ` |
| `PUT` | `/companies/{companyId}/settings` | 200 `"Configuración actualizada"` → `CompanySettingsBody` | `COMPANY_SETTINGS_UPDATE` |

- **Permisos**: `COMPANY_SETTINGS_READ` (OWNER, ADMIN, ACCOUNTANT) y `COMPANY_SETTINGS_UPDATE` (OWNER, ADMIN), en
  `CompanyRolePermissions`. El frontend los consulta en `settingsAccess.ts`; ACCOUNTANT ve la pantalla en solo lectura.
- **GET sin configuración guardada**: devolver los valores por defecto (ver abajo) con `version: 0` en vez de 404. El
  frontend interpreta un 404 como "la configuración aún no está disponible para esta empresa".
- El `PUT` reemplaza el documento completo: siempre lleva las 5 secciones.

### Errores

| Estado | Cuándo | `data` |
|---|---|---|
| 400 | Validación. `message: "Error de validación"` | `"general.quantityDecimals: Debe estar entre 0 y 4; finance.openingCash: No puede ser negativo"` (rutas anidadas con punto) |
| 401 | Sin JWT o JWT inválido | `null` |
| 403 | Sin permiso, o la empresa/membresía no existe (mensaje único, no revela cuál) | `null` |
| 409 | `version` no coincide con la guardada: otro usuario guardó antes | `null` |
| 504 | Deadline del gateway. El frontend no reintenta y vuelve a consultar con `GET` | — |

El frontend asigna cada `campo.anidado` del 400 al campo del formulario y abre la subpestaña del primero.

## `CompanySettingsBody`

```ts
type CompanySettingsBody = {
  companyId: number;
  version: number;                       // concurrencia optimista
  general: {
    language: 'es-DO';
    timezone: 'America/Santo_Domingo';
    fiscalYearStartMonth: 1 | 4 | 7 | 10;
    dateFormat: 'DD/MM/YYYY' | 'YYYY-MM-DD';
    quantityDecimals: 0 | 1 | 2 | 3 | 4; // el dinero siempre usa 2 decimales
  };
  fiscal: {
    itbisRate: string;                   // % como string decimal 0–100, hasta 2 decimales ('18.00'); exentos en el catálogo
    invoicingMode: 'UNSET' | 'ELECTRONIC' | 'TRADITIONAL';
    enabledReceiptTypes: Array<'B01' | 'B02' | 'B04' | 'B14' | 'B15'>; // puede estar vacía; sin repetidos
  };
  finance: {
    openingDate: string | null;          // fecha de negocio 'YYYY-MM-DD' (zona America/Santo_Domingo)
    openingCash: string;                 // dinero como string decimal con 2 decimales, ≥ 0
    openingPettyCash: string;
    openingBank: string;
    openingCardsReceivable: string;
    defaultCreditTermDays: number;       // entero 1–365
  };
  inventory: {
    mainWarehouseName: string;           // ≤ 100
    valuationMethod: 'UNSET' | 'WEIGHTED_AVERAGE' | 'FIFO';
    lowStockAlert: boolean;
    blockSalesWithoutStock: boolean;
  };
  documents: {
    invoiceDisplayName: string;          // ≤ 150; vacío = nombre comercial
    invoiceFooter: string;               // ≤ 300
    quotePrefix: string;                 // 1..10, [A-Z0-9-]
    receiptPrefix: string;               // 1..10, [A-Z0-9-]
    showLogo: boolean;
    showContact: boolean;
  };
  updatedAt: string | null;              // ISO-8601 UTC
  updatedBy: string | null;              // UUID interno del usuario (nunca el `sub` de Keycloak)
};
```

**Cuerpo del `PUT`**: `{ version, general, fiscal, finance, inventory, documents }`. `companyId` sale de la ruta;
`updatedAt` y `updatedBy` los asigna el servidor (el actor se obtiene del JWT).

### Reglas de validación

| Campo | Regla | Mensaje que usa el frontend |
|---|---|---|
| `version` | entero ≥ 0, obligatorio | `Es obligatorio` |
| `general.fiscalYearStartMonth` | 1, 4, 7 o 10 | `Selecciona una opción válida` |
| `general.quantityDecimals` | 0..4 | `Debe estar entre 0 y 4` |
| `fiscal.itbisRate` | `^\d{1,3}(\.\d{1,2})?$` y ≤ 100 | `Debe estar entre 0 y 100, con hasta 2 decimales` |
| `fiscal.enabledReceiptTypes` | solo B01, B02, B04, B14, B15; sin repetidos; vacía permitida | `Valores permitidos: B01, B02, B04, B14, B15` / `No repitas comprobantes` |
| `finance.defaultCreditTermDays` | entero 1..365 | `Debe ser un número entero entre 1 y 365` |
| `finance.openingDate` | fecha de calendario válida o `null` | `Debe ser una fecha válida` |
| `finance.opening*` | `^\d{1,13}\.\d{2}$` (cabe en `NUMERIC(15,2)`), ≥ 0 | `No puede ser negativo` / `Debe ser un monto válido con 2 decimales` |
| `inventory.mainWarehouseName` | 1..100 tras `trim` | `Es obligatorio` / `Debe tener como máximo 100 caracteres` |
| `documents.invoiceDisplayName` | ≤ 150 | `Debe tener como máximo 150 caracteres` |
| `documents.invoiceFooter` | ≤ 300 | `Debe tener como máximo 300 caracteres` |
| `documents.quotePrefix`, `receiptPrefix` | 1..10, `^[A-Z0-9-]+$` | `Solo letras mayúsculas, números y guion` |

**Dinero**: viaja como **string** (`"1234.50"`), nunca como `number`, para no perder precisión. El backend lo lee como
`BigDecimal` y responde 400 si trae más de 2 decimales (no redondea en silencio).

**Rangos de NCF**: `enabledReceiptTypes` solo habilita los tipos; los rangos autorizados y sus vencimientos se
administran en otro recurso.

## Valores por defecto

Los de la maqueta (`data/empresa.js`, objeto `configuracion`), que también usa el mock:

```json
{
  "general": { "language": "es-DO", "timezone": "America/Santo_Domingo", "fiscalYearStartMonth": 1,
               "dateFormat": "DD/MM/YYYY", "quantityDecimals": 2 },
  "fiscal": { "itbisRate": "18.00", "invoicingMode": "UNSET", "enabledReceiptTypes": [] },
  "finance": { "openingDate": null, "openingCash": "0.00", "openingPettyCash": "0.00", "openingBank": "0.00",
               "openingCardsReceivable": "0.00", "defaultCreditTermDays": 30 },
  "inventory": { "mainWarehouseName": "Almacén general", "valuationMethod": "UNSET", "lowStockAlert": true,
                 "blockSalesWithoutStock": true },
  "documents": { "invoiceDisplayName": "Mi Empresa", "invoiceFooter": "Gracias por su compra.", "quotePrefix": "COT-",
                 "receiptPrefix": "REC-", "showLogo": true, "showContact": true }
}
```

(Por defecto `invoiceDisplayName` es el nombre de la empresa, en el backend y en el mock.)

**Cómo lo edita la pantalla** (no cambia el contrato): la tasa de ITBIS es un input numérico (`18` → `"18.00"` al
enviar) y los comprobantes un texto libre (`"b01 b02,B01"` → `["B01","B02"]`; al cargar se muestran unidos con `", "`).
Si el backend rechaza un tipo, puede informarlo como `fiscal.enabledReceiptTypes` o `fiscal.enabledReceiptTypes.N`;
el primero se asigna al campo de texto.

## Concurrencia

Optimista con `version` (por ejemplo `@Version` de JPA). El `PUT` con una versión distinta de la guardada responde 409
sin aplicar nada; si se aplica, la versión aumenta en 1 y la respuesta trae la nueva. El frontend ofrece "Cargar la
versión actual" (descarta los cambios locales) o "Seguir editando".

## Sugerencias para la implementación

- Autorizar y guardar en la misma transacción (`CompanyAuthorizationService.requirePermission`).
- Si otros servicios (facturación, inventario) necesitan la configuración, consultarla por gRPC o publicar
  `company.settings.updated` vía outbox; no cachearla donde afecte NCF.
- Escrituras sin reintento automático: tras un 504 el frontend vuelve a consultar con `GET`.
