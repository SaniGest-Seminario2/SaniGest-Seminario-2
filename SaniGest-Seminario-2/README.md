# SaniGest: backend

Microservices in Java 21, Spring Boot 4.1 and Spring Cloud 2025.1, as one Maven project with several modules, plus three services in
Python. The rules of each layer are in [CLAUDE.md](CLAUDE.md).

Every command in this file runs from `SaniGest-Seminario-2/`, unless it says otherwise.

- [Modules](#modules) · [Ports](#ports) · [Commands](#commands)
- Usual changes: [an error](#add-an-error) · [a contract](#change-a-grpc-contract) · [a table](#change-a-table) ·
  [an event](#publish-or-read-an-event) · [a Python service](#work-on-a-python-service) · [the assistant](#add-a-tool-to-the-assistant) ·
  [a PDF or Excel file](#ask-for-a-pdf-or-excel-file) · [Keycloak](#keycloak) · [configuration](#configuration)

## Modules

```
services/
  gateway-service        public REST API → gRPC
  user-service           users and internal identity
  company-service        companies, members, roles and permissions, invitations, settings, subscription
  customer-service       customers
  purchasing-service     suppliers, purchases, expenses and accounts payable
  catalog-service        products, services and inventory
  billing-service        invoices, tax receipts, cash register, collections and treasury
  notification-service   emails: reads events and sends by SMTP
  config-service         central configuration (reads config-data/)
  analytics-service      dashboard figures, from events (Python)
  assistant-service      answers questions about the company's data with AI (Python)
  document-service       turns data into PDF and Excel (Python)
libraries/
  *-contract             gRPC contracts (.proto)
  *-event-contract       Kafka events
  architecture-rules     tests that check where each class goes
  authorization          asks company-service for permissions, with a cache
  cache                  Redis
  errors                 ErrorCode, ServiceException and their conversion between gRPC and HTTP
  grpc-communication     gRPC server and clients
  http-response          ApiResponse, the format of every response, and the error codes
  kafka-messaging        publishing to and reading from Kafka
  outbox                 events saved in the same transaction as the change, and the audit of business documents
  paging                 pages of a list
  security               JWT validation in HTTP and gRPC
  validation             emails, currencies, RNC and cédula, languages
config-data/             YAML of each Java service
infrastructure/          Keycloak, demo data, local AI model, public entry point, AWS and Terraform
jmeter/                  API tests (README inside)
adr/                     why the main architecture decisions were made
```

## Ports

| Component | HTTP | gRPC |
|---|---|---|
| keycloak | **8080** | |
| config-service | **8081** | |
| gateway-service | **8082** | |
| company-service | 8083 | 50051 |
| user-service | 8084 | 50052 |
| notification-service | 8085 | |
| customer-service | 8086 | 50053 |
| purchasing-service | 8087 | 50054 |
| catalog-service | 8088 | 50055 |
| billing-service | 8089 | 50056 |
| analytics-service | 8091 | 50057 |
| assistant-service | 8092 | 50058 |
| document-service | 8095 | 50061 |
| mailpit | **8025** (SMTP 1025) | |
| kafka | **9092** | |
| redis | **6379** | |

Only the ones in bold can be reached from your machine. The rest are only open inside Docker, and their HTTP port only answers health
checks: everything goes through the gateway.

## Commands

```bash
cp .env.example .env                                      # then fill in the passwords and secrets
docker compose up -d                                      # infrastructure and services
docker compose up -d --build billing-service              # rebuild one service after changing it
docker compose down                                       # stop everything and keep the data

mvn -q install -DskipTests                                # compile everything
mvn clean test -pl services/company-service -am           # tests of one service and its libraries (needs Docker)
mvn clean test -pl services/company-service -am -Dtest=CompanyServiceTest -Dsurefire.failIfNoSpecifiedTests=false   # one class
```

`docker compose down -v` also deletes the databases. A password changed in `.env` afterwards does not change that of a database that
already exists.

## Add an error

A service never throws a text for the user. It throws a **code** with its data, and the application shows the text of its language file.

```java
errors.reject("notes", "maxCharacters(max=" + MAX_NOTES + ")");
throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "quantity: between(min=1|max=100)");
```

Data goes in parentheses as `name=value`, separated by `|`. Several errors are separated by `; `.

1. Throw the new code in the service.
2. Add it to `libraries/http-response/src/main/resources/error-messages.properties`, with its text in English. `{max}` is a piece of data.
3. Add it to `src/shared/i18n/es/server.ts` and `en/server.ts` in the frontend. The English text is the one from step 2.

`ErrorSourcesTest` and the frontend's `serverErrors.test.ts` fail if a step is missing.

Only errors 400, 415 and 429 need a code. The others say nothing else: the application has its own text for each status.

## Change a gRPC contract

1. Edit the `.proto` in `libraries/<name>-contract/src/main/proto`. Contracts only grow, with optional fields.
2. Generate the Java code:

   ```bash
   mvn -pl libraries/billing-contract install -DskipTests
   ```

3. In VS Code, run **Java: Clean Java Language Server Workspace** if it still does not see the new classes.
4. In the Python services that use it, run `python scripts/generate_grpc.py` again.

Each service says which callers may use each method, in `config-data/<service>.yml`. A new method called by another service has to be
added there.

If a gateway controller changes, `openapi.json` changes too: update it, and then run `npm run api:types` in the frontend.

## Change a table

Flyway applies `src/main/resources/db/migration/V<n>__<name>.sql` when the service starts. Hibernate only checks that the entities match:
if they do not, the service does not start.

1. Add the next migration in the same change as the entity.
2. Never edit a migration that is already merged: fix it with another one.

analytics-service follows the same rule, with `app/db/migrations/NNN_*.sql`.

## Publish or read an event

- Topics, with their partitions and retention, are in `compose.yml` (`kafka-init`). Add a new one there.
- Publish through `libraries/outbox`, in the same transaction as the change. Never straight to Kafka.
- Read with `subscribeRecords` of `libraries/kafka-messaging`. If the handler returns, the message is done; if it throws, it is tried
  again and only that partition waits. A message can arrive twice: ignore an `eventId` that was already processed.
- From your machine the broker is `localhost:9092`; from a container, `kafka:19092`. It has no password: it is for development only.

## Work on a Python service

Python 3.12. The same commands work for `analytics-service` and `assistant-service`:

```bash
cd services/analytics-service
python -m venv .venv
. .venv/bin/activate                 # on Windows, in PowerShell: .venv\Scripts\Activate.ps1
pip install -e ".[dev]"
python scripts/generate_grpc.py      # gRPC code, from libraries/*-contract
ruff check .
lint-imports                         # which layer may import from which (pyproject.toml)
pytest                               # the database tests need Docker; without it they are skipped
```

The environment variables of each service, with their default values, are in `app/config/settings.py`.

`document-service` needs Pango, which Windows does not have. Run its checks in the container, from `SaniGest-Seminario-2/`:

```bash
docker compose build document-service
docker compose run --rm --no-deps --user root -v "$PWD:/repo" -w /repo/services/document-service document-service \
  sh -c "pip install -q -e '.[dev]' && python scripts/generate_grpc.py && ruff check . && lint-imports && pytest"
```

In Git Bash, put `MSYS_NO_PATHCONV=1` before the second `docker compose`.

## Add a tool to the assistant

The assistant only reads, and only what the role of the person asking may see.

1. Add the gRPC method to `METHODS` in `app/clients/backends.py`, and to the callers allowed in `config-data/<service>.yml`.
   `test_read_only.py` compares both lists.
2. Add the tool to the file of its topic in `app/assistant/tools/`, with every permission the service requires and without personal data
   in the result. A new file is declared in `registry.py`.
3. Add its topic and suggested questions to `app/assistant/texts/catalog.py`, and their English to `english.py`.

Its tests need no key or network: the model is simulated. For real answers, set `ANTHROPIC_API_KEY` in `.env` and run
`docker compose up -d assistant-service`. That is a paid service; `.env.example` also explains how to use a free local model.

## Ask for a PDF or Excel file

document-service does not know users or roles: whoever calls it has already checked the permission, and sends only what that person may
see. The gateway uses it in `GET /companies/{companyId}/invoices/{invoiceId}/file?format=PDF|TICKET|XLSX`.

To call it from another service:

1. Add the service's client id to `DOCUMENT_ALLOWED_CALLERS`, and the scope `sanigest.document.internal` to its Keycloak client, in
   `infrastructure/keycloak/provision-realm.sh`.
2. Use `DocumentServiceClient` (`libraries/grpc-communication`) with the JSON described in
   `services/document-service/app/documents/data.py`. There is an example in `libraries/document-contract/samples/invoice.json`.

Limits: 5 MB of data, 200 pages and 30 seconds.

## Memory of each container

Measured on 2027-01-01 with the demo data: 10 minutes at rest and 10 minutes of JMeter with 20 users who list, sell and collect
(591 sales collected, no errors). In MB, the higher of two runs; the peak also covers loading the demo data. The limits are those of
`compose.prod.yml`: about the peak plus 25 %, so that nothing passes 80 % of its limit.

| Container | Rest | Peak | Limit | Peak / limit |
|---|---|---|---|---|
| billing-service | 564 | 594 | 768 | 77 % |
| company-service | 656 | 674 | 896 | 75 % |
| catalog-service | 502 | 507 | 640 | 79 % |
| purchasing-service | 497 | 504 | 640 | 79 % |
| customer-service | 435 | 464 | 640 | 72 % |
| user-service | 393 | 402 | 512 | 79 % |
| gateway-service | 388 | 400 | 512 | 78 % |
| notification-service | 372 | 374 | 512 | 73 % |
| config-service | 170 | 175 | 384 | 46 % |
| analytics-service | 65 | 79 | 256 | 31 % |
| assistant-service | 123 | 131 | 256 | 51 % |
| document-service | 147 | 161 | 1024 | 16 % |
| keycloak | 832 | 834 | 1152 | 72 % |
| kafka | 444 | 553 | 768 | 72 % |
| redis | 9 | 14 | 320 | 4 % |
| edge | 15 | 25 | 128 | 20 % |
| mailpit | 12 | 17 | 128 | 13 % |
| billing-db | 80 | 93 | 256 | 36 % |
| keycloak-db | 56 | 71 | 256 | 28 % |
| catalog-db | 65 | 70 | 256 | 27 % |
| purchasing-db | 62 | 68 | 256 | 27 % |
| customer-db | 57 | 67 | 256 | 26 % |
| company-db | 64 | 66 | 256 | 26 % |
| notification-db | 56 | 62 | 256 | 24 % |
| user-db | 56 | 57 | 256 | 22 % |
| analytics-db | 54 | 56 | 256 | 22 % |

- All of them together used about 6.2 GB at most, and the limits add up to about 11.6 GB, without the operating system.
- **A JVM needs much more than its heap.** At the end of the load each service was using at most about 110 MB of heap, and up to
  180 MB of metaspace besides threads and code. That is why the heap is 50 % of the limit: with 75 %, billing, company, catalog and purchasing reached
  their limit.
- Not measured: `document-service` making a PDF (its limit is for a report of 200 pages) and databases with a lot of data.

## Keycloak

Its console is at http://localhost:8080, with `KEYCLOAK_ADMIN_USERNAME` and `KEYCLOAK_ADMIN_PASSWORD` from `.env`. Choose the realm
`sanigest`.

- **Change the realm.** `realm-sanigest.json` is only read when the realm does not exist. To change one that does, edit
  `infrastructure/keycloak/provision-realm.sh`, which runs on every `docker compose up`. It can run many times and never deletes users:

  ```bash
  docker compose run --rm -e DRY_RUN=true keycloak-provisioner   # says what it would change
  docker compose run --rm keycloak-provisioner                   # changes it
  ```

- **Give access to the platform panel.** The person needs a verified email and two-step verification. In Git Bash, put
  `MSYS_NO_PATHCONV=1` before the command:

  ```bash
  docker compose run --rm --entrypoint /bin/bash -v ./infrastructure/keycloak:/opt/platform:ro \
    keycloak-provisioner /opt/platform/platform-admin.sh grant person@example.com
  ```

- **Change a text of the sign-in screens.** They are in `infrastructure/keycloak/themes/sanigest/login`: `messages/`, and `TEXTS` in
  `resources/js/sanigest.js`. Change both languages.

This setup is for development only: HTTP, and ports open only to your machine.

## Configuration

config-service serves the files of `config-data/`. To see what a service receives, open http://localhost:8081/gateway-service/default.
After changing a file, restart the service that uses it. To read them from Git instead, set `CONFIG_PROFILE=git`.

`config-data/` holds no secrets: they come from environment variables.

## REST API

The contract is [openapi.json](services/gateway-service/openapi.json). The gateway's tests check that the responses match it.
