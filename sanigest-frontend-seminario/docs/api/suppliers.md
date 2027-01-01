# Suppliers: create, list, record and edit

Implemented in purchasing-service and the gateway, behind `VITE_FEATURE_SUPPLIERS` (on by default). `src/mocks/suppliers.ts` simulates it
in the tests and, with `VITE_MOCK_SUPPLIERS=true`, in the browser. If the backend changes something, update this file and
`src/types/suppliers.ts` in the same PR.

It follows the backend's conventions: route under `/companies/{companyId}`, `ApiResponse` response, authorization in company-service,
document stored as digits only and emails compared in lowercase.

## Endpoints

| Method | Route | Success | Permission |
|---|---|---|---|
| `POST` | `/companies/{companyId}/suppliers` | 201 → `SupplierBody` | `SUPPLIERS_CREATE` |
| `POST` | `/companies/{companyId}/suppliers/import` | 200 → `{newCount, existingRows}` | `SUPPLIERS_CREATE` |
| `GET` | `/companies/{companyId}/suppliers` | 200 → `Page<SupplierListItem>` | `SUPPLIERS_READ` |
| `GET` | `/companies/{companyId}/suppliers/{id}` | 200 → `SupplierDetail` | `SUPPLIERS_READ` |
| `PUT` | `/companies/{companyId}/suppliers/{id}` | 200 → `SupplierDetail`, updated | `SUPPLIERS_UPDATE` |

- **Permissions:** OWNER, ADMIN and PURCHASING_MANAGER create and update; ACCOUNTANT and VIEWER also read (`CompanyRolePermissions`). The
  frontend checks them in `src/hooks/access/suppliersAccess.ts` to show the route and the menu.
- Import: all the rows or none. `existingRows` are the positions, from 0, of the rows skipped because the supplier already existed.
- Creating is **not idempotent** and the frontend does not retry it: after a 504, repeating it may answer 409.
- Who creates it (`createdBy`) comes from the JWT, never from the body.

## Creating

```ts
type CreateSupplierRequest = {
  name: string;                       // required, ≤ 200 (trade name or legal name)
  taxId: string;                      // required; RNC (9) or cédula (11) with its check digit; digits only; unique per company
  contactName?: string;               // ≤ 150
  phone?: string;                     // same format as customers
  email?: string;                     // valid, ≤ 254, lowercase
  address?: string;                   // ≤ 300
  supplyType?: 'PRODUCTS' | 'SERVICES' | 'BOTH';   // BOTH by default
  category: 'MATERIALS_AND_SUPPLIES' | 'TECHNOLOGY_EQUIPMENT' | 'MERCHANDISE' | 'FOOD_AND_BEVERAGES'
    | 'MAINTENANCE' | 'PROFESSIONAL_SERVICES' | 'OTHER';   // required
  paymentTerm?: 'CASH' | 'CREDIT' | 'BOTH';        // CASH by default
  creditTermDays?: 15 | 30 | 60 | 90; // required if paymentTerm ≠ CASH; not allowed if it is CASH
  status?: 'ACTIVE' | 'INACTIVE';     // ACTIVE by default
  notes?: string;                     // ≤ 1000
};
```

- The client only sends the properties with a value. The server rejects unknown ones (`fieldNotAllowed`) and fills in the default values,
  which the response already includes.
- The document is required because the DGII's purchase report (606) asks for it.
- The category is a fixed list for now. Products supplied are not part of this contract: they belong to the catalog.

## Errors

| Status | When |
|---|---|
| 400 | Validation (see below) |
| 401 | Missing or invalid JWT |
| 403 | No permission, or the company or membership does not exist. It does not say which |
| 404 | The supplier does not exist in that company, or the `id` has an invalid format |
| 409 | Creating: another supplier of the company has the same `taxId`. Editing: that, **or** `version` is out of date |
| 503 / 504 | A service is not available or ran out of time. Reading can be retried; the frontend does not retry writing |

Codes of the 400, from the backend's `error-messages.properties`:

| Field | Codes |
|---|---|
| `name` | `required`, `maxCharacters` |
| `taxId` | `required`, `invalidTaxId` |
| `category` | `required` |
| `phone` | `invalidPhone`, and `contactRequiredForCredit` with `CREDIT` or `BOTH` if `email` is missing too |
| `email` | `invalidEmail` |
| `creditTermDays` | `requiredCreditTerm`, `creditTermNotAllowed`, `creditTermInvalid` |
| other texts | `maxCharacters` |

The frontend puts each one in its form field (`applyServerErrors`); those of unknown fields go in a general notice. When creating, the 409 is
shown in the document's field.

## List

| Parameter | Values | Default |
|---|---|---|
| `page` | 0–10000, starting at 0 | 0 |
| `size` | 1–100 | 20 |
| `q` | ≤ 100 characters. Name, contact and phone number, ignoring uppercase; the document if it is only digits (hyphens and spaces are ignored); the category's label, ignoring accents | none |
| `status` | `ACTIVE`, `INACTIVE` | all |
| `sort` | `name,asc` \| `createdAt,desc` | `name,asc` |

`outstandingBalance`, in the list and in the record, is what is owed to the supplier in recorded credit transactions. It is `null` without
permission to see accounts payable, and the screen shows "—".

## Editing (`PUT`)

- It replaces **every** editable field: an optional one that is not sent becomes empty. Those with a default value (`supplyType`,
  `paymentTerm`, `status`) take it if they are not sent.
- It validates with the same rules as creating. `version` is required and must be that of the last record read; each change raises it.
  Saving without changes does not.
- `id`, `companyId`, `createdBy`, `createdAt` and `outstandingBalance` cannot be changed.
- The gateway hides the reason for the 409: the screen asks for the record again and compares `version`. Keeping the supplier's own document
  is not a duplicate.
- The frontend does not retry: after a 504 it may have been saved, and repeating it would give 409 because of the version.

## Mock (MSW)

`src/mocks/suppliers.ts` keeps the whole record in memory, by `companyId`, and every operation uses it: a new supplier appears in the list
and has its record. It validates with the form's schema plus the rules of this contract, answers 409 if the `taxId` already exists in the
company and 401 without the `Authorization` header.

Each company always starts with the same data: 3 fixed rows and 25 more, with some inactive, and some without contact, phone number or
balance. Those balances only exist in the mock, to test the column.
