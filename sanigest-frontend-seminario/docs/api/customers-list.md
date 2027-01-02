# Customers: list, record and edit

Implemented in customer-service and the gateway: creating (`POST`), the list, the record (`GET` by id) and editing (`PUT`). Still
**proposed**: the summary (`GET .../customers/summary`), which only exists in the mock.

If something changes, update this file and `src/types/customers.ts` in the same PR.

- `VITE_FEATURE_CUSTOMERS` (on by default) shows the list, the record and editing against the real backend.
- `VITE_MOCK_CUSTOMERS` simulates the module and also shows the summary's indicators. The tests use the same mock,
  `src/mocks/customers.ts`.

It follows the backend's conventions: routes under `/companies/{companyId}`, `ApiResponse` response, authorization in company-service,
document stored as digits only and email in lowercase.

## Endpoints

| Method | Route | Success (200) | Permission |
|---|---|---|---|
| `GET` | `/companies/{companyId}/customers` | `Page<CustomerListItem>` | `CUSTOMERS_READ` |
| `GET` | `/companies/{companyId}/customers/summary` | `CustomersSummary` (proposed) | `CUSTOMERS_READ` |
| `GET` | `/companies/{companyId}/customers/{id}` | `CustomerDetail` | `CUSTOMERS_READ` |
| `PUT` | `/companies/{companyId}/customers/{id}` | `CustomerDetail`, updated | `CUSTOMERS_UPDATE` |

`summary` is a fixed segment: it is never read as an `{id}`.

## Types

`CustomerListItem`, `CustomerDetail` and `UpdateCustomerRequest` are in `src/types/customers.ts`. The proposed one is:

```ts
type CustomersSummary = {             // the whole company, without filters
  totalCustomers: number
  activeCustomers: number
  customersWithBalance: number | null
  outstandingBalance: string | null
}
```

`outstandingBalance` is always `null` in the list, and the record does not have it. The balance comes from
`GET /companies/{companyId}/receivables/customer-balances?customerIds=a,b` (1 to 100 ids, `RECEIVABLES_READ`). Without that permission, the
column and the field are not shown.

With `paymentTerm` `CREDIT` or `BOTH`, `primaryPhone` or `email` is needed. If both are missing, 400 in `primaryPhone`
(`contactRequiredForCredit`).

## List

| Parameter | Values | Default |
|---|---|---|
| `page` | 0–10000, starting at 0 | 0 |
| `size` | 1–100 | 20 |
| `q` | ≤ 100 characters. Name, phone number and email, ignoring uppercase; the document if it is only digits (hyphens and spaces are ignored) | none |
| `status` | `ACTIVE`, `INACTIVE` | all |
| `sort` | `name,asc` \| `createdAt,desc` | `name,asc` |

- The address of the screen keeps `q`, `status` and `page`, with the same names as the API. `sort` is not offered.
- The search distinguishes accents: "vasquez" does not find "Vásquez".

## Editing (`PUT`)

- It replaces **every** editable field: an optional one that is not sent becomes empty (`null`). Lists of values that are not sent take the
  default of a new customer.
- It validates with the same rules as creating. `version` is required and must be that of the last record read; each update raises it.
- `id`, `companyId`, `createdBy` and `createdAt` cannot be changed.
- The frontend does not retry: after a 504 it may have been saved, and repeating it would give 409 because of the version.

## Errors

| Status | When |
|---|---|
| 400 | Validation, including `version`, or parameters of the list |
| 401 | Missing or invalid JWT |
| 403 | No permission, or the company or membership does not exist |
| 404 | The customer does not exist in that company, or the `id` has an invalid format |
| 409 | `PUT`: the document belongs to another customer of the company, **or** `version` is out of date |
| 504 | The gateway ran out of time |

The gateway hides the reason for the 409. The screen asks for the record again and compares `version`: if it changed, another user edited it;
if not, the document is duplicated. Keeping the customer's own document is not a duplicate.

## Mock (MSW)

`src/mocks/customers.ts` keeps the whole record in memory, by `companyId`. The list and the summary are derived from it. Each company
starts with 3 fixed rows and 25 more. Balances only exist in the mock.

`POST` is **not** simulated: it still goes to the real backend. With the mock on, a customer just created does not appear in the list and its
record answers 404.
