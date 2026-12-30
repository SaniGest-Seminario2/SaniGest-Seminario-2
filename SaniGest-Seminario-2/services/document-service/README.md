# Document Service

Python (FastAPI) service that turns data into a PDF or an Excel file. It has no database, calls no other service and knows neither users nor roles: whoever asks for a document has already checked the permission and sends only what that user may see.

- **gRPC (50061):** `sanigest.document.v1.DocumentService` ([contract](../../libraries/document-contract/src/main/proto/document.proto)). Only for the services in `DOCUMENT_ALLOWED_CALLERS`, with their own credential. No user token: some documents are made without a user.
- **HTTP (8095):** `/health/liveness` and `/health/readiness`.

| Template | PDF, letter size | PDF, 80 mm ticket | Excel |
|---|---|---|---|
| `INVOICE` | Yes | Yes | Yes |
| `QUOTE`, `PURCHASE_ORDER`, `STATEMENT`, `REPORT_TABLE` | Yes | No | Yes |

Today only invoices are requested, by the gateway: `GET /companies/{companyId}/invoices/{invoiceId}/file?format=PDF|TICKET|XLSX`.

## Structure

```
app/
├── documents/   # what each template expects (data.py), its texts, and the conversion into a common Document
├── rendering/   # Document → PDF (letter.html, ticket.html), → Excel; worker.py: each one in its own process
├── grpc/        # server and servicer; generated/ = generated code (not versioned)
├── security/    # validation of the calling service's JWT
└── config/ · api/
```

## Rules

- **Limits:** 5 MB of data, 200 pages and 30 seconds, including the wait for its turn. An invoice takes less than a second; a report of 200 pages, about 20 seconds and 800 MB.
- **The data is text, never code.** HTML is escaped, and in Excel a text that starts with `=`, `+`, `-` or `@` is not a formula. The templates cannot load anything from outside: the logo travels inside the data.
- **Languages:** Spanish and English. The official names (NCF, ITBIS, RNC, type of receipt) are the same in both, and the gateway always asks for tax invoices in Spanish.

## Use it from another service

1. Add its client id to `DOCUMENT_ALLOWED_CALLERS`, and the scope `sanigest.document.internal` to its Keycloak client (`infrastructure/keycloak/provision-realm.sh`).
2. Call it with `DocumentServiceClient` (`libraries/grpc-communication`) and the JSON described in `app/documents/data.py`. Example: [invoice.json](../../libraries/document-contract/samples/invoice.json).

## Tests

WeasyPrint needs Pango, which Windows does not have: run them in the container. From `SaniGest-Seminario-2/`:

```bash
docker compose build document-service
docker compose run --rm --no-deps --user root -v "$PWD:/repo" -w /repo/services/document-service document-service \
  sh -c "pip install -q -e '.[dev]' && python scripts/generate_grpc.py && ruff check . && lint-imports && pytest"
```
