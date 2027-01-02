# Company settings

Implemented in company-service and the gateway. The screen is the *Configuración* tab of *Empresa y equipo*, on by default
(`VITE_FEATURE_COMPANY_SETTINGS`). If the backend changes something, update this file and `src/types/companySettings.ts` in the same PR.

It follows the backend's conventions: route under `/companies/{companyId}`, `ApiResponse` response, authorization in company-service.

## Endpoints

| Method | Route | Success | Permission |
|---|---|---|---|
| `GET` | `/companies/{companyId}/settings` | 200 → `CompanySettingsBody` | `COMPANY_SETTINGS_READ` |
| `PUT` | `/companies/{companyId}/settings` | 200 → `CompanySettingsBody` | `COMPANY_SETTINGS_UPDATE` |

- **Permissions:** OWNER, ADMIN and ACCOUNTANT read; OWNER and ADMIN update (`CompanyRolePermissions`). The frontend checks them in
  `src/hooks/access/settingsAccess.ts`. ACCOUNTANT sees the screen as read-only.
- **`GET` with nothing saved:** it returns the default values (see below) with `version: 0`, not a 404.
- The `PUT` replaces the whole document: it always carries the 5 sections.

### Errors

| Status | When |
|---|---|
| 400 | Validation. Each entry of `errors` has the field as a path with dots, for example `general.quantityDecimals` |
| 401 | Missing or invalid JWT |
| 403 | No permission, or the company or membership does not exist. It does not say which |
| 409 | `version` is not the saved one: another user saved first |
| 504 | The gateway ran out of time. The frontend does not retry: it asks again with `GET` |

The frontend puts each error of a 400 in its form field and opens the subtab of the first one.

## `CompanySettingsBody`

```ts
type CompanySettingsBody = {
  companyId: number;
  version: number;                       // optimistic concurrency
  general: {
    language: 'es-DO' | 'en-US';
    timezone: 'America/Santo_Domingo';
    fiscalYearStartMonth: 1 | 4 | 7 | 10;
    quantityDecimals: 0 | 1 | 2 | 3 | 4; // money always has 2 decimals
  };
  fiscal: {
    itbisRate: string;                   // '18.00' | '16.00' | '0.00'; exempt is set on each product
    invoicingMode: 'UNSET' | 'ELECTRONIC' | 'TRADITIONAL';
    enabledReceiptTypes: Array<'B01' | 'B02' | 'B14' | 'B15'>; // empty = all; no repeats
  };
  finance: {
    defaultCreditTermDays: number;       // whole number, 1–365
  };
  inventory: {
    lowStockAlert: boolean;
    allowNegativeStock: boolean;         // sell more than there is; optional in the PUT (false)
    expiryAlertDays: number[];           // days before a lot expires; up to 5, from highest to lowest; empty = no alert
  };
  documents: {
    invoiceDisplayName: string;          // ≤ 150; empty = trade name
    invoiceFooter: string;               // ≤ 300
    quotePrefix: string;                 // 1..10, [A-Z0-9-]
    receiptPrefix: string;               // 1..10, [A-Z0-9-]
    showContact: boolean;                // the company's email on printed documents
    emailInvoiceOnIssue: boolean;
  };
  updatedAt: string | null;              // ISO-8601 UTC
  updatedBy: string | null;              // internal UUID of the user, never Keycloak's `sub`
};
```

**Body of the `PUT`:** `{ version, general, fiscal, finance, inventory, documents }`. `companyId` comes from the route. The server sets
`updatedAt` and `updatedBy`; the person comes from the JWT.

### Validation rules

The codes are those of the backend's `error-messages.properties`.

| Field | Rule | Code |
|---|---|---|
| `version` | whole number ≥ 0, required | `required` |
| `general.fiscalYearStartMonth` | 1, 4, 7 or 10 | `fiscalYearStart` |
| `general.quantityDecimals` | 0..4 | `between` |
| `fiscal.itbisRate` | 18, 16 or 0 | `itbisRate` |
| `fiscal.enabledReceiptTypes` | only B01, B02, B14 and B15, no repeats; may be empty | `receiptTypesRepeated` if repeated |
| `finance.defaultCreditTermDays` | whole number, 1..365 | `wholeNumberBetween` |
| `inventory.expiryAlertDays` | up to 5, each a whole number 1..365; repeats are merged; may be empty | `alertDays` |
| `documents.invoiceDisplayName` | ≤ 150 | `maxCharacters` |
| `documents.invoiceFooter` | ≤ 300 | `maxCharacters` |
| `documents.quotePrefix`, `receiptPrefix` | 1..10, `^[A-Z0-9-]+$` | `required`, `maxCharacters`, `invalidPrefix` |

**NCF ranges:** `enabledReceiptTypes` only turns the types on. The authorized ranges and their expiry dates are another resource.

## Default values

The same in the backend and in the mock:

```json
{
  "general": { "language": "es-DO", "timezone": "America/Santo_Domingo", "fiscalYearStartMonth": 1, "quantityDecimals": 2 },
  "fiscal": { "itbisRate": "18.00", "invoicingMode": "UNSET", "enabledReceiptTypes": [] },
  "finance": { "defaultCreditTermDays": 30 },
  "inventory": { "lowStockAlert": true, "allowNegativeStock": false, "expiryAlertDays": [30, 15, 7] },
  "documents": { "invoiceDisplayName": "Mi Empresa", "invoiceFooter": "Gracias por su compra.", "quotePrefix": "COT-",
                 "receiptPrefix": "REC-", "showContact": true, "emailInvoiceOnIssue": false }
}
```

`invoiceDisplayName` is the company's name, and `language` that of its country.

**How the screen edits it:** the ITBIS rate is a list (18 %, 16 % and 0 %) and the tax receipts are checkboxes. An error in
`fiscal.enabledReceiptTypes` or `fiscal.enabledReceiptTypes.N` goes to the group of checkboxes.

## Concurrency

Optimistic, with `version`. A `PUT` with a version other than the saved one answers 409 and applies nothing. If it is applied, the version
goes up by 1 and the response brings the new one. The frontend offers to load the current version, which discards the local changes, or to
keep editing.
