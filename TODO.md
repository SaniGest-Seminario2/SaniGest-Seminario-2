# SaniGest TODO

Updated 2026-12-30. This is the work plan for building SaniGest into a complete ERP for Dominican SMEs: a solid accounting core, built-in tax compliance, and modules that feed each other. It is written so that an agent can pick a task and build it without guessing.

The previous plan, with everything already finished, is in git: `git show b735a5de:TODO.md`.

**Contents**

1. [How to work with this file](#1-how-to-work-with-this-file)
2. [Architecture](#2-architecture)
3. [What exists and what is missing](#3-what-exists-and-what-is-missing)
4. [Decisions](#4-decisions), including [languages](#languages) and [technology per service](#technology-per-service)
5. [Reference: the full business flow](#5-reference-the-full-business-flow)
6. [Reference: chart of accounts and posting rules](#6-reference-chart-of-accounts-and-posting-rules)
7. [Tasks by phase](#7-tasks-by-phase)
8. [Parallel track: environments, paperwork and production](#8-parallel-track-environments-paperwork-and-production)
9. [Later: other countries](#9-later-other-countries)

---

## 1. How to work with this file

### Picking a task

- If the user names a task (`ACC-03`), do that one. If they say "continue with the TODO", take the first unchecked task in section 7 whose **Needs** are all checked.
- Phases are in dependency order. Section 8 runs in parallel and mostly needs the user.
- **Detail comes before code.** Phases 0 to 3 are fully specified. Later phases say what and why, but their technical detail would be out of date by then. Before coding a task of phase 4 or later, read the current code and write in this file, in the task itself: tables and fields, states and who changes them, routes, permissions by role, screens, error cases, limits, events, and examples with figures for the tests. Commit that as the first commit of the branch. If a business decision comes up, ask the user before coding.
- What starts with **Today** describes the code on the date it was written. Confirm it before relying on it.
- One task is one branch (`feat/<area>`) and one pull request to `main`. Split an **L** task into several PRs along its bullet points and check each bullet when it is merged.
- Before coding, read the code of the service you will change and confirm that the task is still accurate. If it is not, fix this file in the same PR.
- Check the box in the same PR that finishes the work. Add a sub-bullet for anything left out.
- Size: **S** up to about 10 files, **M** one service plus its screen, **L** several services.

### When to stop and ask the user

- The task needs a decision marked **Open** in section 4.
- It would spend money, deploy, turn on AWS, or contact a third party.
- It would delete data or files that the task does not mention.
- An official document contradicts this file. For tax rules, the DGII document wins: implement it and correct this file.

Anything else: choose the most conventional option, write it down in the PR, and continue.

### Definition of done

Every task must meet all of these. The tasks below do not repeat them.

- [ ] **Multi-tenant:** every table has `company_id`, every query filters by it, and a test proves that company A cannot read or change company B's data.
- [ ] **Authorization:** the service checks the permission through company-service (`CheckPermissions`) and denies if it cannot. A new permission goes into `CompanyPermission` and is assigned role by role in `CompanyRolePermissions`, including `ALLOWED_WHEN_READ_ONLY` if it applies.
- [ ] **Domain rules** live in `policy/` classes with no Spring, network or database, and have unit tests. The gateway validates only the shape of the request.
- [ ] **Remote calls stay outside the transaction** (`*Facade` calls, then `*Service` with `@Transactional`).
- [ ] **Idempotency:** writes that create documents take an `Idempotency-Key`. Kafka consumers deduplicate by `eventId`.
- [ ] **Events** are written with `libraries/outbox` in the same transaction as the change. Contracts are only extended with nullable fields; a breaking change is a new version.
- [ ] **Closed months:** anything dated in a closed month is rejected (`ClosedMonths`).
- [ ] **Money** is `BigDecimal` with 2 decimals, `HALF_UP`; quantities have up to 4 decimals. JSON and events carry both as decimal text, never as floating point.
- [ ] **Posted or issued documents are immutable.** They are corrected with a note, a reversal or a void, never by editing.
- [ ] **Errors** have a fixed code in `error-messages.properties` and a translation in the frontend's `server` module.
- [ ] **Two languages:** everything a person sees exists in Spanish and English and follows the rules in [Languages](#languages): screens, errors, emails, notifications, PDF, Excel and seeded names. Test each new screen in both. Code, comments, tests, logs and `.md` files are in English.
- [ ] **Frontend:** a `VITE_FEATURE_*` flag for a new module, a guard and an entry in `layouts/modules.ts` if it has a menu; loading, empty and error states; works at phone width.
- [ ] **Demo data:** `infrastructure/dev-seed/plan.py` produces realistic data for the new feature. Never fix demo data by hand in a database.
- [ ] **Tests:** unit tests for policies, Testcontainers integration tests for services, Vitest for screens. Run Vitest from PowerShell, not Git Bash: `npx vitest run --maxWorkers=6`.
- [ ] **Docs explain, they never decide.** No code, test, script or build may read a `.md` file or any documentation. The source of truth is code, a contract (`.proto`, event) or a data table. Explain a rule in a comment next to the code, and how to use something in the README of the backend or the frontend: there are no `.md` files inside `src/`, `services/`, `libraries/` or `infrastructure/`.

### Checklist to add a new microservice

Choose the stack in [Technology per service](#technology-per-service). Copy the closest existing service (`purchasing-service` for Java, `analytics-service` for Python) and touch all of these:

- `services/<name>/` with its `Dockerfile`, and its line in the ports table of the backend's README; `pom.xml` (modules) if it is Java, or its own area in `.github/scripts/plan/changed-areas.sh` and `ci.yml` if it is not
- `libraries/<name>-contract` (proto) and `libraries/<name>-event-contract` if it publishes events
- `libraries/grpc-communication`: the reusable client
- `config-data/<name>.yml` and the allowed callers in the YAML of the services it calls
- `compose.yml` (service, its own database, volume, topics in `kafka-init`), `compose.dev.yml`, `compose.override.yml`, `compose.prod.yml` (`mem_limit`), `.env.example`
- `infrastructure/keycloak/provision-realm.sh`: confidential client, audience and scopes
- `infrastructure/aws/remote-deploy.sh` and `.github/images.json`
- `gateway-service`: gRPC client configuration and controllers
- `services/gateway-service/src/test/.../e2e/E2EStack.java`

Next free ports (confirm in `compose.yml`): accounting 8093 / gRPC 50059, payroll 8094 / 50060.

---

## 2. Architecture

### Principles

- **One operation, recorded once.** The user registers a sale and everything else (stock, receivable, journal entry, tax data, dashboard) follows from its event. No screen may ask for the same data twice.
- **Each bounded context owns its data.** A service never reads another service's database. It asks by gRPC when it needs an answer now, and listens to events when it can be eventually consistent.
- **Producers publish business facts, not accounting.** Billing says "sale recorded"; only accounting-service knows debits and credits. Its posting rules translate one into the other.
- **Do not split without a reason.** A new context starts as its own package inside the closest service, with its own tables, gRPC service and no imports across the boundary except through an interface. It becomes a separate service when it has a different lifecycle, security level or load.

### Context map

| Bounded context | Lives in | Owns | State |
|---|---|---|---|
| Identity | user-service + Keycloak | Users, sessions, credentials | Exists |
| Company and administration | company-service | Companies, members, roles, settings, subscription, month closing, tax filings, **module switches, approval rules, branches, audit log** | Exists; bold is new |
| Customers (CRM) | customer-service | Customers, **contacts, follow-ups, credit limit, opportunities** | Exists; bold is new |
| Catalog | catalog-service | Products, services, **categories, variants, price lists** | Exists; bold is new |
| Inventory | catalog-service, package `inventory` | Stock, movements, reservations, counts, **warehouses, lots, serials, transfers, valued Kardex** | Partial |
| Sales and billing | billing-service | Quotes, **sales orders**, invoices, notes, NCF/e-CF, recurring invoices, sales tax reports | Exists; bold is new |
| Receivables | billing-service | Balances, collections, reminders, **promises to pay, statements** | Exists; bold is new |
| Treasury | billing-service | Cash shifts, money accounts, movements, reconciliation, **liquidity forecast** | Exists; bold is new |
| Purchasing | purchasing-service | Suppliers, **requests, orders**, receptions, supplier invoices and notes, withholdings, 606 | Exists; bold is new |
| Payables and expenses | purchasing-service | Balances, payments, expenses, **payment scheduling, recurring expenses, reimbursements** | Exists; bold is new |
| Accounting | **accounting-service** (new) | Chart of accounts, journal, ledger, posting rules, fiscal years, financial statements | Missing |
| Fixed assets | accounting-service, package `assets` | Assets, depreciation, disposals | Missing |
| Budgets and cost centers | accounting-service, package `budget` | Budgets, cost centers, budget vs. actual | Missing |
| HR and payroll | **payroll-service** (new) | Employees, contracts, attendance, leave, payroll, TSS, IR-3, severance | Missing |
| Documents | **document-service** | PDF and Excel rendering, **files, versions, retention** | Exists; bold is new |
| Notifications | notification-service | Emails, **in-app notifications, preferences** | Partial |
| Analytics | analytics-service | Dashboard read models, forecast, alerts | Exists |
| Assistant | assistant-service | Questions over company data | Exists |

```
Browser ─REST─▶ gateway ─gRPC─▶ services ─outbox─▶ Kafka ─▶ catalog (stock) ─▶ Kafka (valued movements)
                                                     ├────▶ accounting (journal, ledger, statements)
                                                     ├────▶ analytics (dashboard)
                                                     ├────▶ billing (supplier payments as money movements)
                                                     └────▶ notification (emails, in-app)
```

### Event catalog

Kafka keys are always `companyId`, except email topics, which use the document id.

| Topic | Producer | Consumers | State |
|---|---|---|---|
| `billing.sales.v1` (`billing.sale.recorded`, `billing.sale.credited`) | billing | analytics, **accounting** | Exists; extended in `FND-02` |
| `billing.customer-payments.v1` (`billing.customer-payment.registered`) | billing | accounting | Published since `FND-02`; no consumer yet |
| `billing.money-movements.v1` (`billing.money-movement.recorded`, `.voided`) | billing | accounting | Published since `FND-02`; no consumer yet |
| `purchasing.purchases.v1` (`purchasing.purchase.recorded`, `purchasing.supplier-note.recorded`) | purchasing | analytics, **accounting** | Exists; extended in `FND-02` |
| `purchasing.supplier-payments.v1` (`purchasing.supplier-payment.registered`, `purchasing.supplier-note.settled`) | purchasing | billing, **accounting** | Exists; extended in `FND-02` |
| `inventory.stock-movements.v1` | billing, purchasing | catalog | Exists; extended in `INV-02` |
| `inventory.valued-movements.v1` (`inventory.stock.valued`) | catalog | accounting | Published since `INV-02`; no consumer yet |
| `catalog.product-costs.v1` | catalog | analytics | Exists |
| `payroll.runs.v1` (`payroll.posted`, `payroll.paid`) | payroll | accounting, billing | New, `PAY-06` |
| `audit.events.v1` (`audit.document.recorded`) | all | company | Since `FND-04`: published by billing, purchasing, catalog and customer; consumed by company |
| `notifications.requests.v1` | all | notification | New, `NOT-01` |

---

## 3. What exists and what is missing

✅ done · 🟡 partial · ❌ missing. Do not rebuild what is ✅.

| Module | ✅ Exists | Missing → task |
|---|---|---|
| **A. CRM** | Personal and business customers, RNC/cédula, phones, email, address, category, status, purchase history, open invoices, Excel import | Credit limit → `CRM-01`; contacts and addresses, follow-ups → `CRM-02`; opportunities → `OPT-02` |
| **B. Products** | Products, services, SKU, barcode, cost, price, margin, unit, taxed/exempt/0 %, active/inactive, min/max stock, import, own categories, subcategories and brands | Variants → `PRD-02`; price lists → `PRD-03`; unit conversions → `PRD-04` |
| **C. Sales** | Quotes, invoices, credit notes, collection receipts, discounts, cash and credit, payment methods, recurring invoices, printing, email, POS | Sales orders → `SAL-01`; debit notes → `SAL-02`; email a quote and draft notices → `SAL-03` |
| **D. Purchasing** | Suppliers, supplier invoices, partial receptions, credit and debit notes, received e-CF, history | Requests and orders → `PUR-01`, `PUR-02`; landed cost → `PUR-03`; reorder → `PUR-04` |
| **E. Inventory** | Stock per product, reservations, counts, adjustments, low-stock alert, quantity history | Warehouses and transfers → `INV-01`, `INV-03`; valued Kardex → `INV-02`; lots, expiry, serials → `INV-04`, `INV-05` |
| **F. Receivables** | Balances, partial and full payments, due dates, aging, manual and automatic reminders, opening balances | One payment for several invoices and advances → `AR-01`; customer statement → `AR-02`; overdue management → `AR-03` |
| **G. Payables** | Balances, partial and full payments, due dates, aging, notes, withholdings, history | Free credit days, payment schedule and batches → `AP-01`, `AP-02` |
| **H, I. Accounting** | Month closing | Everything else → phase 3 |
| **J. Reconciliation** | Import, suggested matches, one-to-many matching, undo | Statement balance and reconciliation report → `TRE-01`; real bank files → `TRE-02` |
| **K. Cash and banks** | Money accounts, starting balances, shifts, cash count, transfers, income and expenses, cash flow | Liquidity forecast → `TRE-03`; deposits and checks → `TRE-04` |
| **L. Expenses, budgets** | Expenses with fixed categories, taxes and withholding | Own categories, attachments, recurring, reimbursements → `EXP-01` to `EXP-03`; approvals → `APR-01`; cost centers and budgets → `BUD-01`, `BUD-02` |
| **M. Taxes** | RNC, NCF, simulated e-CF, ITBIS, withholdings, 606, 607, 608, IT-1 draft, filings log | 609, IR-17, IR-2, IR-1 → phase 8; IR-3 → `PAY-07`; real e-CF → `ECF-*` |
| **N. Payroll and HR** | — | Everything → phase 9 |
| **O. Fixed assets** | Asset purchases (type `ASSET`) | Register, depreciation, disposal → `AST-*` |
| **P. Reports** | Income statement, cash flow, aging, sales, 606/607/608/IT-1 | Balance sheet, trial balance, journal, ledger, valued stock, expenses by category → `ACC-07`, `REP-01` |
| **Extra modules** | POS, multi-company | The rest → phase 11 |
| **Security** | Keycloak login, password recovery, RBAC with 8 roles, tenant isolation, MFA for platform admins | MFA for companies → `SEC-01`; custom roles → `SEC-02` |
| **Audit** | Company, member, settings, closing and tax-filing actions; business documents with each value before and after; screen with filters and history of each record | Salaries hidden in the log → `PAY-01` |
| **Documents, API, backups** | Attachment on manual movements | `DOC-*`, `API-*`, section 8 |

---

## 4. Decisions

### Made

| # | Decision | Why |
|---|---|---|
| [D1](SaniGest-Seminario-2/adr/0001-new-services-and-inventory-in-catalog.md) | New services: accounting, payroll and document. Inventory stays inside catalog-service as a separate package | Product lists filter and sort by stock, so splitting now would add a call or a copy to every list. Payroll is separate because its data is the most sensitive |
| [D2](SaniGest-Seminario-2/adr/0002-no-tax-service.md) | No separate tax-service for now. Each report is computed where its documents live; the gateway combines them, as the IT-1 already does | It works, and the rules are Dominican only. Review when a second country is chosen |
| [D3](SaniGest-Seminario-2/adr/0003-moving-average-per-company-and-product.md) | Inventory valuation: **perpetual moving average per company and product**, the same in all warehouses | Simple to explain, and transfers between warehouses do not change cost |
| [D4](SaniGest-Seminario-2/adr/0004-financial-statements-only-in-accounting.md) | Only accounting-service computes financial statements once `ACC-07` ships. Analytics keeps the dashboard | Two sources for the same profit figure would disagree |
| [D5](SaniGest-Seminario-2/adr/0005-one-authority-for-closed-months.md) | company-service stays the only authority for closed months. accounting-service adds fiscal years, not a second month closing | One closing date for every service |
| D6 | Tax rules follow the DGII documents without waiting for an accountant. A different treatment requested by a company's accountant applies to that company only | User's rule. PDFs and XSDs are in `C:\Users\devjo\OneDrive\Documentos\dgii` |
| D7 | Rates, brackets, caps and minimum wages are rows with `valid_from`, never constants. Each document stores the rate it used | A legal change must be data, not a deployment |
| D8 | Accounting starts on a date chosen by the company, with an opening entry. Older documents are not posted | There are no customers yet, and it avoids a historical backfill |
| D9 | Reference screenshots define content and layout, not brand. Reuse SaniGest's own components and colors | Consistency, and other products' designs are not ours |
| D10 | Two languages: Spanish for Spanish-speaking countries, English for all others | User's decision. See [Languages](#languages) |
| D11 | Java for transactional services, Python for data, files and AI. No rewrite of what already works | See [Technology per service](#technology-per-service) |
| D12 | Keep Keycloak for sign-in; do not move to Amazon Cognito. Roles and permissions stay in company-service with either one | A person can be OWNER of one company and CASHIER in another, which Cognito does not solve either. Keycloak runs on a laptop, in the end-to-end tests and on a customer's own server; Cognito does not, and it does not export passwords. Review if operating Keycloak takes real time every month |
| D13 | Real emails go out through **Amazon SES, over standard SMTP**. Resend is plan B if AWS delays or rejects the account. Dev stays on Mailpit until there is a domain | Chosen by the user on 2026-12-30. SaniGest already runs on AWS and SES charges per email. With SMTP, changing provider is configuration, not code. See `OPS-04` |

### Open: ask the user

- [ ] **O1. Server size.** Measured (`STK-02`): the containers use about 6.2 GB together and their limits add up to about 11.6 GB, so they do not fit on the 8 GB machine. Accounting and payroll are still to be added. *Recommended: move to 16 GB, before the next deployment.* It blocks deploying phase 3, not building it.
- [ ] **O2. Plans.** Which modules are Pro only? *Recommended: accounting and taxes in both plans; payroll, budgets, approvals, several warehouses and branches in Pro.* Until decided, everything new is in both.
- [ ] **O3. Prices** of the plans: the current ones (RD$1,500 and RD$3,500) are provisional.
- [ ] **O4. Accountant review.** A certified public accountant (CPA) should check the default chart of accounts, posting rules and payroll once phases 3 and 9 work, and before the first customer. It does not block development (D6).
- [ ] **O5. Phase order.** Phases 5 to 9 can be reordered if a prospect needs one sooner. Phases 1 to 3 cannot.

### Languages

**Rule:** Spanish for Spanish-speaking countries and English for every other country. For now there are only these two, but the system must accept more: a new language is new files, with no change in the code of the services.

- **The company's country decides**, never the browser (`navigator.language` and `Accept-Language` are not used). Spanish: AR, BO, CL, CO, CR, CU, DO, EC, ES, GQ, GT, HN, MX, NI, PA, PE, PR, PY, SV, UY, VE. Any other code: English.
- Language is not tax support. Only the Dominican Republic can register until another country is opened (section 9), but nothing new may assume Spanish.

| What | Language |
|---|---|
| Screens and errors | The user's. Starts as the company's; each user can change it in Mi perfil |
| Before signing in | Spanish, until sign-up asks for the country |
| Internal emails, notifications, reports, PDF and Excel | The reader's; the company's if there is no known reader |
| Documents for customers and suppliers (invoice, quote, order, statement, reminder) | The company's |
| Tax documents and DGII files, and official terms (NCF, e-CF, ITBIS, RNC) | The language the tax authority requires. In the Dominican Republic, always Spanish |
| Payslips and labor documents | The company's |
| Data written by the user (products, notes, accounts they renamed) | As written, never translated |
| Names created by the system (accounts, categories, roles, movement types) | Stored as a **stable code** and translated when shown. If the company renames one, its text is shown |
| Assistant | The user's |

- **A company can change its language** in its settings (user's decision, 2026-12-31). Everything changes: screens, errors, emails and documents, for everyone who has not chosen their own language in Mi perfil. What is stored in the database stays as it was written.
- **No service writes text for people in its code.** An error is a code with its data (`maxCharacters(max=150)`); an email or a document takes its text from a file per language. `ErrorSourcesTest` fails if there is a Spanish text in the Java code.
- Never store a translated label as data, compare by it or put it in an event. Send the code.
- A sentence with data is one key with variables, never joined pieces. Leave room in the design: Spanish is usually longer.
- Dates stay `DD/MM/YYYY` and amounts `1,234.50` in both languages, as today. Review this when another country opens.

### Technology per service

**Rule:** use the best tool for the job, but count its whole cost. Java and Python already have authentication between services, gRPC, Kafka, tests, Docker and CI solved here. A third backend language would have to build all of that again, so it needs a measured reason and the user's approval.

| Service | Stack | Why |
|---|---|---|
| Existing Java services | Stay in Java 21 / Spring Boot | They work and are tested. A rewrite adds risk and no feature |
| analytics, assistant | Stay in Python / FastAPI | Best libraries for data and AI, and half the memory limit of a JVM here |
| **accounting-service** | **Java / Spring Boot + PostgreSQL** | Double entry needs strict transactions, exact decimals and locks; it reuses `outbox`, `security` and `ClosedMonths` |
| **payroll-service** | **Java / Spring Boot + PostgreSQL** | Same reasons, plus versioned legal rules with strong types |
| **document-service** | **Python / FastAPI + S3** (compatible container locally) | HTML to PDF (WeasyPrint), Excel (openpyxl) and file inspection are simpler. It reuses the security and gRPC code of analytics. Large files go straight to S3 with signed links |
| Demand forecast, planning, anomalies | Python, inside analytics-service | pandas and statistics libraries, without a new service |
| Projects, work orders, production | Java | Transactional, tied to stock and accounting. Complex planning, if ever needed, in Python (OR-Tools) |
| E-commerce connectors | Python | Mostly calls and mapping to external APIs, with little memory |
| Public API and webhooks | Existing gateway (Spring WebFlux) | It already handles REST, limits and security |
| Live notifications | Server-Sent Events from the gateway | One direction is enough; WebSocket is not needed |
| Web, portals, mobile | React + TypeScript. Portals are a separate build; phone and offline POS as a PWA with IndexedDB | One team, shared components. A native app only if the PWA is not enough |

| Infrastructure | Choice |
|---|---|
| Databases | PostgreSQL for all, the ledger included. No NoSQL: the data is relational and must balance |
| Search | PostgreSQL (`pg_trgm`, full text). Elasticsearch only if measurements demand it |
| Cache | Redis, already in place. Never the only copy of anything |
| Events | Kafka, already in place |
| Service discovery | DNS: each service has a fixed name and its callers receive it in `*_GRPC_TARGET`. No discovery server; do not add Eureka back. ECS and Kubernetes also work with DNS names |
| Several copies of a service | gRPC keeps one connection open, so all calls would go to one copy. Before running two copies: a DNS name that returns every address, and `round_robin` in the gRPC client |
| Where it runs, logs and alerts | See [Infrastructure path](#infrastructure-path) |

Other languages, judged by the result and not by how long they take (there is no rush to launch):

| Option | What it would really add | Decision |
|---|---|---|
| **Go** | Much less memory and instant startup. Worth it for very high traffic or many small services; SaniGest has neither | No. Review if one service has a measured bottleneck that Java cannot solve |
| **Node/NestJS** | Same language as the frontend. JavaScript has no native decimal type, a risk in a system about money | No |
| **.NET** | Native `decimal` and a very good platform, equal to Java for this | No: a sidestep, not an improvement |
| **Kotlin** | Shorter code and null safety on the same JVM | No: mixing two styles in the same services costs more than it gives |
| **GraalVM native** | Java with less memory and faster startup; slower builds and trouble with some libraries | Only if `STK-02` shows it is needed |

What does improve the result is better tooling around the current languages. None of it exists in the project yet: Flyway (`STK-03`), architecture tests (`STK-04`), property-based tests (`STK-05`), types generated from the API (`STK-06`), traces (`STK-07`) and browser tests (`STK-08`).

### Infrastructure path

Each step has a condition. Do not take a step before its condition is met: every one costs money and work every month. Turning anything on in AWS needs the user's permission.

| Step | Condition to take it | What it includes |
|---|---|---|
| **1. One server** (today) | None | One EC2 with Docker Compose |
| **2. Ready for customers** | Before the first customer, when the user says so | The same EC2 with Docker Compose, PostgreSQL on Amazon RDS with automatic backups, and logs, metrics and alerts (`OPS-01`) |
| **3. ECS Fargate** | An outage costs customers money, or one server is no longer enough after measuring | Several copies of each service and deployments without downtime. Needs step 2 and a decision on where Kafka and Keycloak run |
| **4. Kubernetes** | At least one: a large customer requires installing it on their own servers; more than one cloud is needed; or someone is dedicated to operating it | EKS or the customer's cluster. The EKS control plane alone costs about 73 USD per month, before any machine |

Other AWS services, reviewed on 2026-12-30 (prices are approximate: confirm them on the AWS page before contracting):

| Service | Recommendation | Why |
|---|---|---|
| **RDS** (PostgreSQL) | Yes, in step 2 | Automatic backups, which do not exist today, and it frees memory on the server. One instance with one database per service: about 28 USD per month for a `db.t4g.small` with 30 GB, without a standby copy |
| **API Gateway** | No | It does not replace `gateway-service`, which translates REST to gRPC, checks the session, limits requests and combines reports. It would add a cost and a hop |
| **ElastiCache** (Redis) | Not before step 3 | Redis is only a cache here: if it goes down, the application keeps working. A shared cache makes sense with several copies of each service. From about 9 USD per month |

Logs, metrics and traces, chosen by the user on 2026-12-30:

| Service | What for | When |
|---|---|---|
| **CloudWatch** | Logs, metrics and alarms of the application | Step 2 (`OPS-01`) |
| **CloudTrail** | Who did what in the AWS account. It sees nothing of what happens inside SaniGest: that is `FND-04` | Step 2 (`OPS-02`) |
| **X-Ray** | Following one operation across services | After `OPS-01`, not urgent (`OPS-03`) |

- Why: one person operates this and the server's memory is almost full. These run outside the server, so they keep working when it goes down.
- The code uses OpenTelemetry (`STK-07`), never the X-Ray SDK. Changing tools later is then configuration, not code.
- **Grafana + Loki + Prometheus** is the alternative if the CloudWatch bill grows too much, or if a customer requires installing SaniGest on their own servers.
- **ELK** (Elasticsearch, Logstash, Kibana): no. Only if there is a need for advanced text search over a very large volume of logs. It takes several GB of memory only for logs.

What to do from now on so that later steps are cheap: configuration only through environment variables, no files on the container's disk, health endpoints in every service, and logs to standard output.

---

## 5. Reference: the full business flow

This is the acceptance scenario of the whole ERP. `FND-05` automates it, and each phase extends it.

| # | User action | Automatic effects | Task that completes it |
|---|---|---|---|
| 1 | Approves a purchase order for 20 laptops | None in stock or accounting: an order is a commitment | `PUR-02` |
| 2 | Receives the 20 laptops | Stock +20, Kardex entry with cost, journal entry | `INV-02`, `ACC-04` |
| 3 | Records the supplier's invoice on credit | Payable, deductible ITBIS, 606 line, journal entry | `ACC-04` |
| 4 | Sells 2 laptops and 2 mice on credit | Reserves stock and checks the credit limit before issuing | `CRM-01` |
| 5 | Issues the invoice | NCF or e-NCF, 607 line or e-CF, email to the customer | Exists |
| 6 | — | Stock −2 and −2, cost of sales at moving average | `INV-02` |
| 7 | — | Receivable with its due date | Exists |
| 8 | — | Entries for sale and cost, both balanced | `ACC-04` |
| 9 | Opens the IT-1 at month end | ITBIS charged, deductible and withheld already filled in | Exists |
| 10 | Opens the reports | Income statement, balance sheet and dashboard updated | `ACC-07` |

### Golden figures

Use these exact numbers in tests.

| Case | Input | Expected |
|---|---|---|
| Invoice | 2 laptops at 45,000 and 2 mice at 900, ITBIS 18 % | Subtotal 91,800.00; ITBIS 16,524.00; total 108,324.00 |
| Margin | Laptop: cost 35,000, price 45,000 | Profit 10,000.00; margin 22.22 % |
| Stock by warehouse | Laptop: A 30, B 15. Sell 3 from A | A 27, B 15, total 42 |
| Moving average | 30 laptops at 35,000, then 20 at 36,000. Sell 3 | Average 35,400.00; cost of sales 106,200.00; 47 left worth 1,663,800.00 |
| Collection | Invoice of 100,000 at 30 days. Pays 40,000, then 60,000 | Balance 60,000 and `PARTIAL`; then 0 and `PAID` |
| Credit limit | Limit 100,000, balance 25,000 | Available 75,000. An invoice of 80,000 on credit is stopped |
| Payable | Purchase of 150,000 on 2026-12-01 at 45 days | Due 2027-01-15 |
| Cash sale entry | Computer at 45,000 + 8,100 ITBIS, paid in cash | Debit Caja 53,100; credit Ventas 45,000; credit ITBIS por pagar 8,100 |
| Reconciliation | Books 250,000; bank 245,000; deposit in transit 4,500; unrecorded fee 500 | Both sides reconcile at 249,500 |
| Liquidity | Popular 500,000; Banreservas 250,000; petty cash 25,000 | Available 775,000 |
| Budget | Transport: budget 20,000, actual 25,000 | Over by 5,000; 125 % used |
| Depreciation | Computer 60,000, 5 years, straight line, no residual value | 12,000 a year; 1,000 a month |
| Income statement | Income 500,000; costs 200,000; operating expenses 150,000 | Gross profit 300,000; operating profit 150,000 |

---

## 6. Reference: chart of accounts and posting rules

### Default chart of accounts

Copied to each company, which can then adapt it. Only accounts without children accept entries. The user's original codes are kept; the additions are needed so that every existing document has an account.

| Code | Name (Spanish; English is seeded too) | Notes |
|---|---|---|
| **1** | **Activos** | |
| 1.1 | Activos corrientes | |
| 1.1.01 | Caja | One child per money account of type `CASH` |
| 1.1.02 | Banco | One child per money account of type `BANK` |
| 1.1.03 | Cuentas por cobrar | Control account: must equal billing's receivables |
| 1.1.04 | Inventario | Control account: must equal the valued Kardex |
| 1.1.05 | ITBIS adelantado en compras | Deductible ITBIS |
| 1.1.06 | Mercancía por recibir | Clearing between supplier invoice and reception |
| 1.1.07 | Tarjetas por liquidar | One child per money account of type `CARD` |
| 1.1.08 | ISR retenido por clientes | |
| 1.1.09 | ITBIS retenido por clientes | |
| 1.1.10 | Anticipos y préstamos a empleados | |
| 1.1.11 | Anticipos a proveedores | |
| 1.2 | Activos no corrientes | |
| 1.2.01 | Mobiliario | |
| 1.2.02 | Equipos informáticos | |
| 1.2.03 | Maquinaria | |
| 1.2.04 | Vehículos | |
| 1.2.05 | Otros activos fijos | |
| 1.2.90 | Depreciación acumulada | Credit balance; one child per asset category |
| **2** | **Pasivos** | |
| 2.1 | Cuentas por pagar | |
| 2.1.01 | Proveedores | Control account: must equal purchasing's payables |
| 2.1.02 | Propina legal por pagar | |
| 2.1.03 | Sueldos por pagar | |
| 2.1.04 | Anticipos de clientes | |
| 2.1.05 | Reembolsos a empleados por pagar | |
| 2.2 | Préstamos | |
| 2.3 | Impuestos por pagar | |
| 2.3.01 | ITBIS por pagar | Charged on sales |
| 2.3.02 | ISR retenido a terceros | IR-17 |
| 2.3.03 | ITBIS retenido a terceros | |
| 2.3.04 | ISR retenido a empleados | IR-3 |
| 2.3.05 | TSS e INFOTEP por pagar | |
| 2.3.06 | Selectivo y otros impuestos por pagar | |
| 2.3.07 | ISR de la empresa por pagar | |
| 2.4 | Provisiones laborales | Christmas salary, vacation |
| **3** | **Patrimonio** | |
| 3.1 | Capital social | |
| 3.2 | Resultados acumulados | |
| 3.3 | Resultado del ejercicio | Computed; posted only at fiscal closing |
| 3.4 | Retiros de socios | |
| 3.9 | Ajuste por saldos iniciales | Must be zero after the opening entry |
| **4** | **Ingresos** | |
| 4.1 | Ventas | Children: Ventas, Descuentos, Devoluciones |
| 4.2 | Prestación de servicios | |
| 4.3 | Otros ingresos | Interest, gain on asset disposal |
| **5** | **Costos** | |
| 5.1 | Costo de mercancías vendidas | |
| 5.2 | Diferencias y ajustes de inventario | Losses, counts, price differences |
| **6** | **Gastos** | |
| 6.1 | Gastos administrativos | Salaries, employer contributions, professional fees |
| 6.2 | Gastos operativos | Rent, electricity, telecom, transport, maintenance, advertising, depreciation, bad debt |
| 6.3 | Gastos financieros | Bank fees, interest |

### Default posting rules

| Fact | Debit | Credit |
|---|---|---|
| Sale, cash | Money account, total | 4.1 / 4.2 net; 2.3.01 ITBIS; 2.1.02 tip; 2.3.06 other taxes |
| Sale, credit | 1.1.03 total | Same as above |
| Cost of a sale | 5.1 | 1.1.04 |
| Customer credit note | 4.1 Devoluciones; 2.3.01 the ITBIS credited (none after 30 days) | 1.1.03 for the balance reduced; money account for the cash refunded |
| Goods returned by the customer | 1.1.04 at the original cost of sale | 5.1 |
| Collection | Money account, cash received; 1.1.08 and 1.1.09 for what was withheld | 1.1.03 full amount |
| Goods purchase, supplier invoice | 1.1.06 net + non-deductible taxes; 1.1.05 deductible ITBIS | 2.1.01 total |
| Reception of goods | 1.1.04 | 1.1.06 |
| Expense | 6.x by category, including non-deductible taxes; 1.1.05 | 2.1.01 total |
| Asset purchase | 1.2.x by category; 1.1.05 | 2.1.01 total |
| Supplier payment, and cash purchase | 2.1.01 full amount | Money account, cash paid; 2.3.02 and 2.3.03 for what was withheld |
| Supplier credit note, goods returned | 2.1.01 | 1.1.04 at moving average; 1.1.05; difference to 5.2 |
| Supplier credit note, price only | 2.1.01 | 5.2 for goods, or the expense/asset account; 1.1.05 |
| Supplier debit note | 5.2 for goods, or the expense/asset account; 1.1.05 | 2.1.01 |
| Cash shift short / over (`TRE-04`) | 6.2 / money account | Money account / 4.3 |
| Stock loss / surplus | 5.2 / 1.1.04 | 1.1.04 / 5.2 |
| Transfer between money accounts | Destination account | Source account |
| Manual income or expense | Money account / account of the category | Account of the category / money account |
| Tax payment ("Pago de impuestos") | The 2.3.x account the user selects | Money account |
| Depreciation | 6.2 Depreciación | 1.2.90 |
| Payroll | 6.1 gross salaries; 6.1 employer contributions | 2.1.03 net; 2.3.04; 2.3.05 employee + employer; 1.1.10 loan installments |

- The money of a supplier note (`purchasing.supplier-note.settled`) also goes against 2.1.01: refunded by the supplier, debit money account and credit 2.1.01; paid for a debit note, the opposite.
- A cash purchase goes through 2.1.01 on purpose: the purchase event credits it and the payment event clears it. Posting the money from both events would duplicate it.
- Worked example with withholding: fees of 11,800.00 (10,000.00 + 1,800.00 ITBIS). Payment: debit 2.1.01 for 11,800.00; credit bank 8,500.00, 2.3.02 for 1,500.00 and 2.3.03 for 1,800.00.

---

## 7. Tasks by phase

### Phase 0. Repair the base

- [x] **FIX-01 · No code depends on documentation** · S
  - The assistant tests read the role matrix from `docs/company-rbac.md`. They now read it from `CompanyRolePermissions.java`, the code that authorizes, and the special case for that file is gone from `changed-areas.sh`.
  - `docs/` was deleted on purpose and does not come back.
- [x] **FIX-04 · Remove references to the deleted `docs/`** · S
  - About 300 comments and several READMEs still cite files that no longer exist. Remove the citation; if the comment does not make sense without it, write the reason in the comment itself.
  - `sanigest-frontend-seminario/docs/` still exists: leave its references alone.
  - Done. Each citation was removed or now points to the code or contract that decides. Three migrations of analytics-service (`003`, `004` and `006`) keep theirs: an applied migration is not edited.
  - Done when: `git grep "docs/"` finds no path to a missing file.
- [x] **FIX-02 · Translate the remaining Spanish `.md` files to English** · S
  - Done. The READMEs, `docs/i18n.md` and `docs/api/*.md` are in English, and the diagram of the root README shows every service of `compose.yml`.
  - The guides inside `src/`, `services/`, `libraries/` and `infrastructure/` were deleted instead: what was worth keeping is in the README of the backend, and what was pending, in [Small pending items](#small-pending-items).
  - The JMeter plans, their script and its options still have Spanish names.
  - Done when: no `.md` file of the repository is in Spanish, the commands in each README work when copied, and the diagram shows every service of `compose.yml`.
- [x] **FIX-03 · Finish the English interface** · S
  - Done. English is on by default, so every image is built with it. Every screen was opened with the 8 roles and, as owner, at phone width.
  - The initial money accounts were stored with their name in Spanish: now they are a code, as the main warehouse, and each reader sees them in their language.
  - The platform area, which asks for a second factor, was not opened by hand: `companyEnglish.test.tsx` checks it in English.
  - Done when: every screen has been opened in English with each of the 8 roles, no Spanish text remains except data and official terms, and the flag is on in every environment.

### Phase 1. Foundations for connected modules

- [x] **FND-01 · Architecture decision records** · S · Needs: none
  - One short ADR for each of D1 to D5 (context, decision, consequences), in `SaniGest-Seminario-2/adr/0001-….md`. They explain; no code reads them.
  - Done when: the five files exist in English and section 4 links to them.
- [x] **LNG-00 · Errors without a language in the services** · M · all services, frontend
  - The services threw the error in Spanish, and the gateway recognized the sentence to find its code. Now they throw the code with its data, and the texts are only in the language files. What nobody sees on screen (403, 404 and 409, successes and startup errors) is in English.
- [x] **LNG-02 · System names as codes** · M · billing-service, catalog-service, purchasing-service, frontend · Needs: none
  - **Movements:** they store the codes below, plus one per expense and asset category of the purchases and the sales ones (`CUSTOMER_PAYMENT`, `CASH_SALE`, `CUSTOMER_REFUND`, `GOODS_PURCHASE`…, enum `MovementCategory`). The sentences nobody wrote ("Cobro de FAC-1") are a code and a number (`conceptCode`, `sourceNumber`). The names are in `texts/<list>_<language>.properties` of each service (`LanguageTexts`): the CSV and the search use them, and a frontend test requires them to be those of the screens.
  - **Notice that the DGII does not answer:** the code `NOT_RESPONDING`. What the DGII writes stays as it arrives.
  - **Author:** who has no name appears with their email. The rows that already say "Usuario" stay.
  - **Footer:** a company starts with the one of its country's language (`texts/documents_<language>.properties`).
  - **Country of a customer:** its ISO 3166-1 alpha-2 code. The migration recognizes the names in Spanish and English and stops with the ones it does not know.
  - **Codes for movements:** income `OWNER_CONTRIBUTION` (Aportación de socios), `LOAN_RECEIVED` (Préstamo recibido), `BANK_INTEREST` (Intereses bancarios), `OTHER_INCOME` (Otros ingresos); expense `OWNER_WITHDRAWAL` (Retiro de socios), `LOAN_REPAYMENT` (Amortización de préstamo), `BANK_FEES` (Comisiones bancarias), `TAX_PAYMENT` (Pago de impuestos), `OTHER_EXPENSE` (Otros egresos).
  - **Migration:** one `UPDATE` per value in both tables; then a CHECK with the codes. A text that is not in the list must stop the migration and be reported, not become "other".
  - Search finds a category by its name in either language, without accents.
  - Required before `FND-02`, `PRD-01`, `ACC-02` and `EXP-01`.
  - Done when: no table or event holds a translated category, cash flow gives the same totals before and after the migration, and searching "comisiones" and "bank fees" finds the same movements.
- [x] **FND-02 · Events with everything accounting needs** · L · billing-service, purchasing-service, analytics-service · Needs: LNG-02
  - **Today** (checked in the code on 2026-12-30): the envelope is `eventId`, `eventType`, `eventVersion`, `occurredAt`, `aggregateType`, `aggregateId`, `data`. Amounts are decimal text with 2 decimals and dates are `yyyy-MM-dd`.
  - `billing.sale.recorded`: add `paymentMethod`, `accountId` (both null on credit), `legalTip`, `selectiveTax`, `otherTaxes`; per line `itbisRate`, `itbisExempt`.
  - `billing.sale.credited`: add `balanceReduced`, `refunded`, `refundMethod`, `refundAccountId`, `restocked`, `itbisExcluded` (note issued after 30 days), `legalTip`, `selectiveTax`, `otherTaxes`; per line `itemType`. `balanceReduced + refunded` is the total, except on an invoice where the customer withheld taxes: that money never came in, so it is not refunded, and the rest up to the total is the withheld part.
  - New `billing.customer-payment.registered`, also for what the cash register collects, on `billing.customer-payments.v1`: `paymentId`, `companyId`, `number`, `invoiceId`, `invoiceNumber`, `customerId`, `paymentDate`, `amount` (what the balance goes down), `isrWithheld`, `itbisWithheld`, `received` (= amount − withheld), `method`, `accountId`, `createdBy`. When everything was withheld, `method` and `accountId` are null and `received` is `0.00`.
    - Done, 1 of 3 (sales, credit notes and customer payments): the three bullets above.
  - New `billing.money-movement.recorded` and `billing.money-movement.voided` on `billing.money-movements.v1`: `movementId`, `companyId`, `number`, `type`, `category` (code, from `LNG-02`), `date`, `amount`, `accountId`, `destinationAccountId`, `method`, `createdBy`, and `taxType` when the category is `TAX_PAYMENT` (`ITBIS`, `IR17`, `IR3`, `TSS`, `ISR`, `OTHER`; the form asks for it). No concept, party or notes: they are free text. Only manual movements; collections, cash sales and refunds already travel in their own events.
    - Done, 3 of 3. Tax payments from before the form asked for the tax have no `taxType`: accounting sends them to pending.
  - `purchasing.purchase.recorded`: add `itbisDeductible` (= itbis − itbisToCost), `itbisProportional` (part of the deductible one that is decided when filing), `itbisToCost`, `selectiveTax`, `otherTaxes`, `legalTip`. Keep `extraCost` for analytics.
  - `purchasing.supplier-note.recorded`: add `itbisDeductible`, `goodsReturned`, `assetCategory`.
  - `purchasing.supplier-payment.registered` and `purchasing.supplier-note.settled`: add `isrWithheld`, `itbisWithheld`, `gross`. **`amount` is the money that left the account, already without what was withheld** (`getPaidOut()`; in a cash purchase, total − withholding), so `gross = amount + isrWithheld + itbisWithheld`. Do not change its meaning: billing uses it as the movement's amount.
    - Done, 2 of 3 (purchases): the last three bullets. A supplier payment withheld in full is rejected, so it never arrives with amount zero.
  - **Rules:** every new field is nullable and goes at the end of the record; keep the current `eventId` derivation; do not raise `eventVersion`. Old events mean "unknown", not zero: accounting sends them to pending if they matter.
  - **Topics:** the two new ones go in `kafka-init` with 3 partitions, key `companyId` and 30 days. `purchasing.supplier-payments.v1` stays at 7 days because it carries names; accounting must not store or log them.
  - **Order:** deploy consumers first (analytics, billing), then producers. Check that the Python consumer ignores unknown fields.
  - **Edge cases to test:** invoice with only services; mixed 18 %, 0 % and exempt lines; credit note with part balance and part refund; payment fully withheld; cash purchase with withholding; expense with ITBIS to cost; an event from before this task.
  - Done when: a contract test builds every row of the posting table in section 6 from one event, without calling another service, and an event stored before the change still deserializes in every consumer.
    - `PostingTableContractTest` (billing-service) covers every row with a published event. Cash shifts, depreciation and payroll add theirs with `TRE-04`, `AST-02` and `PAY-06`.
    - Goods returned to a supplier are two entries, one per event: the note goes against 5.2 and the stock leaves 1.1.04 against 5.2, which keeps the difference.
- [x] **FND-03 · Modules that each company turns on or off** · M · company-service, gateway, frontend · Needs: none
  - **Data:** `company_modules (company_id, module, enabled, updated_by, updated_at)`, key `(company_id, module)`. No row means the default of the module.
  - **Modules:** always on: `CUSTOMERS`, `PRODUCTS`, `SALES`, `PURCHASES`, `CASH_AND_BANKS`, `TAXES`, `REPORTS`. Switchable: `POS`, `WAREHOUSES`, `ACCOUNTING`, `FIXED_ASSETS`, `BUDGETS`, `APPROVALS`, `PAYROLL`, `ASSISTANT` and those of phase 11. `FIXED_ASSETS` and `BUDGETS` need `ACCOUNTING`: turning on one turns on what it needs, and turning off `ACCOUNTING` warns about them.
  - **Rule:** a class `CompanyModulePermissions` in `policy/` says which permissions belong to each module. `GetMyPermissions` and `CheckPermissions` remove those of disabled modules, so every service obeys without changes. A permission shared by two modules stays while one is on. A module with no permission of its own (`POS`) only hides its screen.
  - Accounting keeps consuming events while the module is off, so turning it on later has no gaps.
  - **API:** `GET /companies/{companyId}/modules` (list with `module`, `enabled`, `locked`, `plan`) and `PUT /companies/{companyId}/modules/{module}` with `{enabled}`. Permissions: `COMPANY_SETTINGS_READ` and `COMPANY_SETTINGS_UPDATE`. Errors: always-on module, module not in the plan (O2). Audit it.
  - **Suggestions in onboarding** by `EconomicActivity`: `COMERCIO` → POS, warehouses; `SERVICIOS` → neither; `MANUFACTURA` → warehouses, assets; `OTRO` → none. Accounting always suggested. The user decides.
  - **Screen:** Empresa → Módulos (`/team/modules`): cards with name, what it does, switch and plan. The menu in `layouts/modules.ts` reads it.
  - Turning a module off hides it and never deletes data; the confirmation says so.
  - Done: `CompanyModule` holds the defaults and what each module needs, and O2 is still open, so every module is in both plans. `ACCOUNTING`, `FIXED_ASSETS`, `BUDGETS`, `APPROVALS` and `PAYROLL` start off and the screen does not offer them: the task that builds one gives it its permissions in `CompanyModulePermissions` and its texts in `constants/company.ts`, and adds it to sign-up.
  - Done: the assistant had no permission of its own, so `ASSISTANT_USE` was added (every role, also in read-only). `POS` and `WAREHOUSES` share theirs with sales and products: turning them off hides their screens (`RequireModule`), not their routes in the API.
  - Checked with `ASSISTANT`, the only switchable module that exists with a service: off, its routes answer 403 to the owner. `ACC-01` repeats it with `ACCOUNTING`.
  - Done when: with `ACCOUNTING` off, its menu disappears, its routes answer 403 with any role, and turning it on again shows the same data plus what happened meanwhile.
- [x] **FND-04 · Audit log of business documents** · L · all services · Needs: none
  - **Today:** `audit_events` in company-service is insert-only, with triggers, but only covers company, members, settings, closings and filings.
  - **Library** `libraries/audit-event-contract` with `DocumentAuditedEvent` and a helper that compares two snapshots and returns only what changed. Every service writes it with `libraries/outbox`, in the same transaction.
  - **Event** `audit.document.recorded` on `audit.events.v1` (key `companyId`, 7 days): `companyId`, `actorUserId` (null = system), `action`, `documentType`, `documentId`, `documentNumber`, `occurredAt`, `reason`, `changes: [{field, before, after}]`. `field` is a stable code, never a label. At most 50 changes and 500 characters per value.
  - **Actions:** `CREATED`, `UPDATED`, `DELETED`, `ISSUED`, `CREDITED`, `PAID`, `VOIDED`, `APPROVED`, `REJECTED`, `AUTHORIZED`, `EXPORTED`.
  - **Data:** `document_audit_events` in company-service, with the same triggers as `audit_events`, unique `event_id`, and indexes by `(company_id, occurred_at desc)` and `(company_id, document_type, document_id)`.
  - **Record at least:** drafts edited or deleted; documents issued; notes; payments; voids; changes of price, cost and credit limit; stock adjustments; supplier and customer tax id; bank account changes. Company actions already in `audit_events` appear in the same list, read from their table, not copied.
  - **Privacy:** never passwords, tokens or full bank data (last 4 digits). Emails and phones: only that they changed. Salaries only to those with `PAYROLL_READ`.
  - **API:** `GET /companies/{companyId}/audit?from&to&actorUserId&documentType&documentId&action&page&size` (newest first, 50 per page, 100 maximum, range up to 366 days). New permission `AUDIT_READ` for OWNER, ADMIN and ACCOUNTANT, also in read-only. Names of people are looked up when reading; a removed user still shows.
  - **Screens:** Empresa → Auditoría (`/team/audit`) with those filters and detail before/after, and a "Historial" tab on invoices, quotes, purchases, products, customers and suppliers.
  - **Edge cases:** saving without changes records nothing; a duplicate event records nothing; two edits in the same second keep their order.
  - Done, 1 of 4 (the base): the contract with `DocumentSnapshot` (compares, hides and masks), the table, the consumer with its quarantine, `AUDIT_READ` and `GET …/audit`. Also `omittedChanges`, so that a change over the 50 is counted and not lost in silence. Without days the query reads the last year, or everything when it asks for one document.
  - Done, 2 of 4 (sales and collections): `DocumentAuditWriter` in `libraries/outbox` records the event in the transaction and ignores an edit without changes; each service only adds its snapshots and an outbox, as `AuditSnapshotMapper` and `DocumentAuditOutbox` do in billing-service. Invoices, opening balances, quotes, recurring invoices, credit notes, payments, manual movements and money accounts.
  - Done, 3 of 4 (purchasing, catalog and customer): purchases, expenses, assets and opening balances, supplier notes and payments, suppliers; products, stock adjustments, transfers and warehouses; customers. customer-service has its own outbox now. The text of a line and the optional amounts are in the contract (`LineDescription`, `DocumentSnapshot.withLine`).
  - For the screens: a reception is an `UPDATED` of its purchase, and a revaluation or a change of limits in a warehouse, one of its product. Besides `lines`, there are `received.<productId>` and `returned.<productId>`; a purchased line without a product is `lines.<description>`. In an adjustment, before is what the system said and after what was counted, without the lines that match. Customers and suppliers go by their name, cut at 60 characters.
  - Not recorded: the answer to a received e-CF, which has no document type of its own, and the credit limit, which does not exist until `CRM-01`.
  - For the screens: an operation that touches two documents leaves a record in each (a payment, in the receipt and in the invoice, as `PAID` with its balance before and after). A line of a document is one field, `lines.<productId>`, with its text `product | quantity x price | -discount% | +ITBIS% | lot, serials`; accounts and warehouses travel as their id (`paymentAccountId`, `warehouseId`) and the screen puts their name.
  - Done, 4 of 4 (the screens): the `audit` module of the frontend. `changeTexts.ts` puts the name of each field and value; a test reads the services' snapshots and fails if a field has no name. In a product, the tab with the stock movements is now called "Movimientos", because "Historial" is the same tab in the six records. Printing an invoice, a quote or a supplier prints the record, whichever tab is open.
  - Salaries: `PAY-01` decides how the log hides them from whoever lacks `PAYROLL_READ`; until then no document has one.
  - Done when: changing a **draft** invoice from RD$50,000 to RD$45,000 shows who, when, before and after; an **issued** invoice cannot be edited and its change appears as a credit note; a CASHIER gets 403; and `UPDATE` or `DELETE` on the table fails in the database.
- [x] **LNG-01 · Company country and initial language** · M · company-service, user-service, frontend · Needs: none
  - **Data:** `companies.country char(2) NOT NULL`, ISO 3166-1 alpha-2. Existing ones are `DO`. It cannot change once the company has documents.
  - **Rule:** one pure function `languageOf(country)` in `libraries/validation`, with the list in [Languages](#languages); any other or unknown code gives `en-US`. The values stay `es-DO` and `en-US`, those already used by `general.language`.
  - It sets the company's `general.language` on creation. Changing it later changes the application for every member who has not chosen a language; a choice made by the user always wins. For that, `users.locale` must be able to say "not chosen": today it always has a value.
  - **API:** `country` in `POST /companies` (required, only `DO` accepted for now, with its own error code) and in the company response.
  - **Screen:** sign-up shows the country first, with only the Dominican Republic available; province, RNC and tax fields depend on it. Read-only in Empresa.
  - Done: the language is not stored on creation: it is that of the country until the company saves another one. `users.locale` was already nullable, so user-service needed no migration; `locale: null` goes back to the company's. The frontend gets it in `language` of `GET /users/me/companies`.
  - Done when: a test gives Spanish for each of the 21 listed countries and English for US, BR, HT, FR and an unknown code; and changing one's own language does not affect other users.
- [x] **LNG-03 · Documents and emails by language** · M · notification-service, billing-service, frontend · Needs: LNG-01
  - The texts of the emails that are not in the templates are in one file per language: `texts/emails_<language>.properties` (notification-service) and `texts/subscriptions_<language>.properties` (company-service). `LanguageTexts` does not load if a language lacks a text or its data (`{company}`).
  - What goes to a customer uses the company's language, except the documents with an NCF, which follow the tax authority. For Dominican companies nothing changes.
  - `billing.invoice.issued` and `billing.collection.reminder` carry a nullable `language`; without it, Spanish.
  - On paper: quotes, cash receipts, purchases and movements in the company's language; invoices and credit notes in Spanish (`usePrintTranslator`).
  - `EmailTemplatesTest` fails if an email template exists in only one language or uses different variables in each.
  - Done when: a company in English sends a reminder entirely in English, a Dominican one sends exactly the same as before, and an NCF invoice stays in Spanish in both.
- [x] **STK-01 · Remove Eureka** · S
  - Done on 2026-12-30: the service, its client dependency and settings, the `depends_on` entries, the image and the CI references. Also the gateway's load balancer dependency, which nothing used. The whole stack starts and the end-to-end tests pass without it.
- [x] **STK-02 · Measure memory** · S · Needs: STK-01
  - Measure each container (`docker stats`, JVM heap and non-heap) after 10 minutes at rest and during 10 minutes of JMeter: 20 users who list, sell and collect. Use the demo data and the limits of `compose.prod.yml`.
  - Set each limit to the peak plus 25 %. Only if that is not enough, try one service as a GraalVM native image and compare memory, startup and build time before deciding.
  - Done when: a table in `SaniGest-Seminario-2/README.md` shows rest, peak and limit of each container, none passes 80 % of its limit, and O1 is updated with the result.
  - Done on 2027-01-01: the table is in the README. Four services reached their limit, so the limits went up and the heap went down from 75 % to 50 % of the limit. GraalVM is not needed. Still to check: the final limits on the server, because the runs used slightly different ones.
- [x] **STK-03 · Versioned migrations with Flyway** · M · all Java services · Needs: none
  - **Today:** Hibernate changes the tables at startup (`ddl-auto=update`) and `resources/db/*.sql` repeats on every start. Nobody can review or reproduce a change, and Hibernate never removes or converts anything. A ledger needs better.
  - **How:** migrations in `resources/db/migration/V1__baseline.sql`, `V2__….sql`. `V1` is the real schema (`pg_dump --schema-only`) of a database that already ran the current version, scripts included. Use `baselineOnMigrate` with version 1 for databases that exist, and `ddl-auto=validate` always.
  - `libraries/outbox` has its own `sanigest-outbox.sql`: each service copies it into its own migration.
  - **Order:** customer-service (one script), then user, notification, catalog, purchasing, company and billing. One PR per service. New services start with Flyway.
  - **Progress:** [x] customer · [x] user · [x] notification · [x] catalog · [x] purchasing · [x] company · [x] billing.
  - `customer-service` is the model: `V1__baseline.sql`, `before-flyway.sql` (frozen dump with rows) and `SchemaMigrationTest`. In the frozen dump write the enum CHECKs with `IN (...)`: PostgreSQL stores the text of a reloaded dump in another form, and the comparison would fail.
  - A merged migration is never edited: a mistake is fixed with another one. A migration that rewrites a large table says how long it takes.
  - Done when: for each service, a test creates the database from zero, another upgrades one with data without losing rows, both end with the same schema, and the service does not start if the schema does not match.
- [x] **STK-04 · Architecture tests** · S · Needs: none
  - ArchUnit in every Java service: `policy` does not depend on Spring, JPA, repositories or clients; `entity` classes do not appear in `grpc` signatures; controllers of the gateway do not call each other; `*Facade` does not open transactions; and `inventory`, `assets` and `budget` are only used through their interface (this is what keeps D1 true).
  - An equivalent import rule in the Python services (import-linter).
  - Existing violations: fix them if they are few; otherwise freeze them in a list that can only shrink.
  - Done when: adding a repository import to a `policy` class makes the build fail in CI.
  - Done: the Java rules are in `libraries/architecture-rules` and each service runs them with its `ArchitectureTest`; the Python ones are in each `pyproject.toml` and CI runs `lint-imports`. The violations were fixed: there is no list of frozen ones.
  - For INV-01, FND-06 and ACC-01: the rest of the service only sees what is directly in the package `inventory`, `assets` or `budget`, and there only interfaces, records, enums and exceptions can be public. The implementation goes in subpackages.
- [x] **STK-05 · Property-based tests for money** · S · Needs: none
  - jqwik in Java and Hypothesis in Python. They try thousands of random cases and find roundings that a hand-written example misses.
  - Properties: every entry balances; invoice lines add up to the total; several partial credit notes add up exactly to the invoice; a balance is never negative; Kardex quantity × average equals its value within rounding, and zero units are worth zero; repeating or reordering duplicate events does not change the result.
  - Start with `InvoiceCalculator`, `SaleTaxes.credited`, `PurchaseTaxes.ofNote` and payments. Then apply to `INV-02`, `ACC-04`, `AST-02` and `PAY-04`.
  - Done when: each property runs at least 1,000 cases in CI in under 30 seconds per service, and a failure prints the seed to repeat it.
  - Done: `MoneyPropertiesTest` in billing and purchasing, and `test_event_properties.py` in analytics. They found that several partial notes of a supplier did not add up to the ITBIS the invoice had taken to cost or left subject to proportionality (606, IT-1 and analytics); `PurchaseTaxes.ofNote` is fixed.
  - Still to come, each with its task: Kardex with `INV-02`, balanced entries with `ACC-04`, and those of `AST-02` and `PAY-04`.
- [x] **STK-06 · Frontend types generated from the API** · M · gateway, frontend · Needs: none
  - The gateway publishes its OpenAPI document at build time (not in production without a session) and the frontend generates its types from it; today they are written by hand in each feature.
  - Migrate feature by feature, starting with customers. The generated file is committed and never edited by hand.
  - It is also the base of `API-01`.
  - Done when: renaming a field in the gateway without regenerating makes CI fail, and no feature has hand-written response types.
  - Done: `openapi.json` in the gateway comes from the controllers and their `@Returns`, and `schema.d.ts` in the frontend comes from it. `OpenApiDocumentTest` and a CI step fail if either is out of date, and every controller test checks the real response against the document. The gateway serves nothing new.
  - After changing a response: `mvn test -pl services/gateway-service -Dtest=OpenApiDocumentTest -Dopenapi.write=true`, and then `npm run api:types` in the frontend.
  - Still to come, with `API-01`: the request bodies (the document only says that they are an object). `CustomersSummary` stays hand-written because the gateway does not have that endpoint.
- [ ] **STK-07 · Traces across services** · M · Needs: STK-02
  - OpenTelemetry from the gateway through gRPC, the outbox and Kafka, so that one sale can be followed to its journal entry. The outbox row stores the trace context, because it is published later and from another thread.
  - Local viewer as an optional Compose profile, off by default. No personal data or amounts in traces: ids and codes only.
  - No vendor library in the code: where traces go is configuration. In production they go to X-Ray (`OPS-03`).
  - Done when: issuing one invoice gives a single trace with gateway, billing, catalog's reservation, the outbox, Kafka and catalog's consumer; and with the exporter unavailable, sales continue without delay.
- [x] **STK-08 · Browser tests** · M · frontend · Needs: none
  - Playwright for the operations that can never fail: sell, collect, buy, pay, issue a note and close the shift. In Spanish and English, on desktop (1366 px) and phone width (390 px).
  - They run against the full stack with the demo data, in their own workflow. Select by role and visible name, not by CSS class.
  - Done when: the 6 operations pass in the 4 combinations, 3 times in a row without retries, and a failure uploads video and trace.
  - Done: `sanigest-frontend-seminario/browser-tests` (its README explains how to run them) and the workflow `browser-tests.yml`: every night, by hand and on the pull requests that touch them. They have their own user and company, which `dev-seed` creates with `DEV_SEED_HISTORY=false`.
- [x] **FND-06 · document-service: PDF and Excel** · M · new service, gateway · Needs: STK-04
  - First part of the service, in Python, with the new microservice checklist. No storage yet (`DOC-01`).
  - **gRPC** `RenderDocument(company_id, template, language, format, data_json)` → stream of bytes with name and content type. Only internal services can call it. Templates: `invoice`, `quote`, `purchase-order`, `statement`, `report-table`. Limits: 5 MB of data, 200 pages, 30 seconds.
  - Whoever owns the data checks the permission and sends only what that role may see: this service does not know roles.
  - Templates in both languages, with the company's logo and data. The invoice printed today from the browser is the visual reference. Page numbers, repeated table headers, letter size and 80 mm ticket.
  - Excel: amounts as numbers and dates as dates, not text; a value that starts with `=`, `+`, `-` or `@` is written as text (formula injection).
  - Escape all data in templates and do not let a template load external addresses or local files.
  - Done when: the "Invoice" golden case comes out as PDF and `.xlsx` in both languages with total 108,324.00, a customer named `<script>` prints as text, and an external image in the data is not requested.
  - Done: `services/document-service` (the backend's README explains how to call it) and `GET /companies/{companyId}/invoices/{invoiceId}/file?format=PDF|TICKET|XLSX` in the gateway. Tax invoices are always requested in Spanish.
  - Still to come: the download buttons on the invoice screen, and the company's logo, which SaniGest does not store yet: the templates already accept it.
- [x] **FND-05 · Automated end-to-end scenario** · M · Needs: none
  - Extend `SaniGestFullStackE2ETest` with the flow in section 5 and the golden figures that already apply: invoice, collection, 606, 607 and IT-1. It needs purchasing, catalog, billing and customer in `E2EStack` and in `e2e.yml`; today it only starts user, company, notification and gateway.
  - Watch the time: today it takes 6 to 7 minutes and its limit in CI is 45.
  - Every later phase adds its own assertions to this test.
  - Done when: steps 3 to 7 and 9 of section 5 pass with the golden figures, and a wrong amount makes it fail with a message that says which step.
  - Done: `BusinessFlow` holds the steps and the figures, and `SaniGestFullStackE2ETest` runs them after its 21 scenarios. To run only the flow, with the images built: `mvn test -pl services/gateway-service "-Dtest=SaniGestFullStackE2ETest#flow*" -Dsanigest.e2e.images=true`. If a step fails, the following ones are skipped.
  - It also covers the ITBIS that the customer withholds (30 %: 4,957.20), the invoice's email and the 606 and 607 files. It invoices with a traditional NCF: an e-CF does not go in the 607.
  - The "Payable" golden case is not here: today the due date is typed by the user, so there is nothing to calculate.

### Phase 2. Inventory and catalog

- [x] **INV-01 · Inventory package and warehouses** · L · catalog-service, billing-service, purchasing-service, frontend · Needs: STK-03, STK-04
  - **Today:** one stock per product in `products.current_stock`, with `min_stock`, `max_stock` and `location` in the same row; reservations by product; `purchases.warehouse` is free text.
  - Move stock, movements, reservations and adjustments to the package `inventory`, with its own `InventoryService` in the proto. Keep the old RPCs until their callers move. Split it in PRs: package, tables and migration, events and callers, screens.
    - Done, 1 of 4 (package): `InventoryService` is in `inventory.proto` and answers the four stock operations; the ones in `ProductService` forward to it. The gateway and billing still call the old ones: they move in part 3, which also removes the old ones.
    - Done, 2 of 4 (tables and migration): `V2__warehouses.sql` in catalog-service. Everything goes to the default warehouse until part 3 brings `warehouseId`. `StockLevels` is the only code that changes units, and leaves `products.current_stock` as their sum. Different from the data below: `reserved` is not stored, because it would be wrong as soon as a reservation expires (it is the sum of the current ones); `branch_id` waits for `OPT-01`, which creates the branches; and `stock_adjustments` also gets `warehouse_id`. A warehouse without `name` is the system one: the screen translates it.
    - Done, 3a (warehouses in the API): the operations below for warehouses and stock by warehouse; `warehouseId` in adjustments, in the reservation and in each line of the movement event; and the stock operations of `ProductService` are gone. With a single warehouse, the minimum, maximum and location of the product's record are the same data as those of the warehouse; with several, each warehouse has its own and those of the record are for the total.
    - Done, 3b (documents): invoices, purchases, receptions and supplier returns accept `warehouseId`, check it with `GetWarehouse` (it only needs `PRODUCTS_READ`) and store the one used also when it is the default one, which can change. A credit note returns the goods to the warehouse of its invoice. A reception or a supplier return that does not say it uses the purchase's. Quotes and recurring invoices do not carry it: their invoice says it, or uses the default one.
    - Done, 3c (negative stock): `inventory.allowNegativeStock` in the settings of Company Service, off by default. It travels with the permissions, and in each movement event as `allowNegative`, so the consumer does not have to ask. No constraint can tell companies apart: `V3__negative_stock.sql` removes them and `StockMovementService` stops the others at zero.
    - Done, 4 of 4 (screens): Existencias and Almacenes, and the warehouse in invoices, POS, purchases, receptions, supplier returns, counts, adjustments and the history. The field only appears with two or more active warehouses. The POS remembers the last one used in that browser. `GET …/inventory/levels` also takes `productId`, and `allProducts` to list with 0 what has never been in the warehouse: counts need it. The demo company has a second warehouse, "Sucursal Naco".
  - **Data:** `warehouses (id, company_id, code, name, address, branch_id null, active, is_default, version)`, unique code and name per company, exactly one default. `stock_levels (company_id, product_id, warehouse_id, on_hand, reserved, min_stock, max_stock, location, version)`, key `(product_id, warehouse_id)`. `stock_reservations` and `stock_movements` get `warehouse_id`.
  - `products.current_stock` stays as the total, updated in the same transaction, because lists filter and sort by it.
  - **Migration:** each company gets "Almacén principal" (code `ALM-01`, system name translated) with its current stock, minimum, maximum and location; past movements and reservations point to it.
  - **Rules:** the default warehouse cannot be deactivated; one with stock or reservations cannot either; one with movements is never deleted. Available = on hand − reservations that have not expired. Lock rows ordered by product and warehouse to avoid deadlocks.
  - Sales, POS, credit notes, receptions, supplier returns and counts carry a `warehouseId`; empty means the default one. A credit note returns goods to the warehouse they left from. Old text in `purchases.warehouse` is kept as a note, not matched by guessing.
  - "Never sell more than available" stays on by default, with today's message of what is missing. A company setting `inventory.allowNegativeStock` lets it continue; then `ck_products_inventory` and the clamping to zero must stop applying to that company (see `INV-02`).
  - **API:** `GET/POST /companies/{companyId}/warehouses`, `PUT …/warehouses/{id}`, `GET …/inventory/levels?warehouseId&query&stockStatus&page&size`, `PUT …/inventory/levels/{productId}/{warehouseId}` (minimum, maximum, location). `stock-adjustments` accepts `warehouseId`.
  - **Permissions:** the existing `INVENTORY_READ` and `INVENTORY_MANAGE`.
  - **Screens:** Inventario → Existencias (`/inventory`), by product and by warehouse, and Almacenes (`/inventory/warehouses`). With a single warehouse, forms do not show the field.
  - **Tests:** two simultaneous sales of the last unit; sale from B with stock only in A; expired reservation; event from before this task (no warehouse); company A using a warehouse of company B.
  - Done when: the "Stock by warehouse" golden case passes, two simultaneous sales cannot sell the same unit, and for every product of the demo data the sum by warehouse equals the total before and after the migration.
- [x] **INV-02 · Valued Kardex with moving average** · L · catalog-service, billing-service, purchasing-service · Needs: INV-01, FND-02
  - **Today:** `stock_movements` stores quantity and stock after, without cost. If more goes out than there is, `StockMovementService` leaves the stock at 0 but stores the full quantity, so the history does not add up: fix it here.
  - In four PRs: event, valuation, API and revaluation, screen. It does not wait for `FND-02`: what the Kardex needs from billing and purchasing travels in its own event.
    - Done, 1 of 4 (event): `documentDate`, `partId` and `partNumber`, and in each purchase line `cost`, the amount of all its units to the cent, **instead of `unitCost`**: a rounded unit cost does not add up to the invoice when the quantity is large or arrives in several receptions. `PurchaseCosts` splits it, and the parts always add up to the net amount plus the taxes that are not recovered. The unit cost is `cost / quantity`. A null cost means unknown, as in the events from before.
    - Done, 2 of 4 (valuation): `V4__stock_valuation.sql`, the pure rule `InventoryValue` and `StockLedger`, the only way in which units move. The exit is `value × quantity out / quantity`, which is the average without rounding it first: with the rounded one a large quantity could leave a negative value. What went out beyond the stock is stored as what really moved, plus `missing`, which the history shows with a warning; the old rows are repaired. **Existing stock** gets a `REVALUATION` without units per warehouse, not an opening: the units are already in the history, and it must add up. The difference of what was owed is stored in `cost_difference`, for `ACC`. `TRANSFER_*` arrive with `INV-03`.
    - Done, 3 of 4 (API and revaluation): `V5__stock_revaluations.sql`, `inventory.stock.valued`, `KardexReader`, `StockRevaluationService`. The Kardex goes by business date, so its balances are added up when reading; those stored are in order of arrival. `kind` hides rows without changing the balances. **With one warehouse the balance has no value**: the average is of the whole company. The CSV also requires `REPORTS_EXPORT`, like the others. Products to complete: `GET …/products?withoutCost=true` (stock worth 0.00). The event carries `costDifference`, for 5.2. What there already was in `V4` is not published: `ACC` takes its opening from `products.inventory_value`.
    - Done, 4 of 4 (screen): Kardex tab of the product with filters by date, warehouse and kind, CSV, and "Corregir valor" for who can manage the stock and see the costs. Filter "Costo" in the list of products, for those to complete. The demo data includes one revaluation.
  - **Event** `inventory.stock.movement` on `inventory.stock-movements.v1`: add `documentDate` (accounting needs it; today only `occurredAt` travels), `partId` and `partNumber` (the reception or note), and per line `warehouseId` and, for purchases, `unitCost` = (net of the line + its share of non-deductible taxes) / quantity. The share is by net amount, and the last line takes the rounding.
  - **Data:** per product `inventory_value numeric(18,2)` and `average_cost numeric(18,6)`; per movement `unit_cost`, `value`, `quantity_after`, `value_after`, `average_after`, `document_date`, `part_id`, `warehouse_id`.
  - **Calculation**, with the product row locked and in order of arrival:
    - Entry: value += quantity × unit cost. Average = value / quantity.
    - Exit: value of the exit = round(quantity × average, 2). If the quantity reaches zero, the exit takes all the remaining value, so zero units are always worth 0.00.
    - Customer return: at the unit cost of the exit of that same sale and product. Supplier return: at the current average.
    - A late document never recalculates what was already posted: it applies at its arrival, and its date is kept.
  - **Kinds:** `INITIAL`, `OPENING`, `PURCHASE`, `SALE`, `CUSTOMER_RETURN`, `SUPPLIER_RETURN`, `ADJUSTMENT`, `TRANSFER_OUT`, `TRANSFER_IN`, `REVALUATION`. Today returns are stored as `SALES_INVOICE` with a positive quantity and `PURCHASE` with a negative one: reclassify them by sign, and rename `SALES_INVOICE` to `SALE`.
  - **More out than in stock:** without permission for negative stock, record as moved only what there was, plus a visible alert with the missing quantity to be corrected with a count. With permission, the balance goes negative at the last average, and when an entry arrives the difference between its cost and that average, for the units owed, goes to 5.2.
  - **Publish** `inventory.stock.valued` on the new `inventory.valued-movements.v1` (3 partitions, key `companyId`, 30 days): movement id, kind, document and part (type, id, number), `documentDate`, and per line product, quantity, unit cost and value. One event per document, with the same transaction as the movement.
  - **Existing stock:** opening movement at the cost in the product record. Products without cost are listed for the user to complete before turning on accounting.
  - Editing the cost in the product record no longer revalues stock. Revaluation is its own action with a reason: `POST …/inventory/revaluations`, `INVENTORY_MANAGE` and `PRODUCTS_COST_READ`, audited.
  - **API:** `GET …/products/{productId}/kardex?from&to&warehouseId&kind&page&size`, with the opening balance of the range, and `/export` in CSV.
  - **Screen:** Kardex tab of the product: date, document (link), entry, exit, balance, unit cost, value. Hide costs without `PRODUCTS_COST_READ`, also in the CSV.
  - **Second golden case (rounding):** 3 units bought for 100.00 in total, sold one by one: exits of 33.33, 33.34 and 33.33; final value 0.00.
  - Done when: the "Moving average" golden case and the rounding one pass, redelivering or repeating an event changes nothing, and for every product the sum of its movements equals its stock and its value.
- [x] **INV-03 · Transfers between warehouses** · M · Needs: INV-02
  - In two PRs: API and screen.
    - Done, 1 of 2 (API): `V6__stock_transfers.sql`, `StockTransferService`. `products.current_stock` = its warehouses + `in_transit`. A transfer's movements are worth 0.00, so the history still adds up to the value, and the company's Kardex shows them without changing its balance. **What is lost goes back to the source and leaves with a `LOSS` adjustment there**: transfers always add up to zero, and only the loss is published for `ACC`. Each action carries the `version` that whoever does it saw. A warehouse with something on the way cannot be deactivated.
    - Done, 2 of 2 (screen): Inventario → Transferencias, for who can manage the stock; those who only read reach it from Existencias. Sending is done from the page of a saved draft, not from the form. A draft may ask for more than there is, with a warning: sending it is what checks it. The product shows what is in transit, and its history links to the transfer.
  - **Data:** `stock_transfers (id, company_id, number, from_warehouse_id, to_warehouse_id, status, notes, sent_at, sent_by, received_at, version)` with lines (product, sent, received). Number `TRA-000001`.
  - **States:** `DRAFT` → `IN_TRANSIT` → `RECEIVED`, or `CANCELLED` before sending. Sending takes the goods out of the source; each reception puts them in the destination. Partial reception keeps it `IN_TRANSIT`; closing it with something missing requires a reason and creates an adjustment.
  - Goods in transit belong to no warehouse but still count in the company's quantity and value (D3), and cannot be sold. No journal entry, except for what was lost.
  - **API:** `GET/POST …/inventory/transfers`, `GET/PUT …/{id}`, `POST …/{id}/send`, `/receive`, `/close`, `/cancel`, with `Idempotency-Key`. `INVENTORY_MANAGE`.
  - **Screen:** Inventario → Transferencias: list by state, form that shows what is available in the source, and reception with "todo llegó".
  - Done when: from A 30 and B 15, sending 10 and receiving 8 leaves A 20, B 23 and 2 in transit; closing leaves a loss of 2 at average cost; and the company's value only changes by that loss.
- [x] **INV-04 · Lots and expiry dates** · M · Needs: INV-02
  - **Data:** `products.tracking` (`NONE`, `LOT`, `SERIAL`), and `stock_lots (id, company_id, product_id, warehouse_id, lot, expires_on, on_hand)`, unique by product, warehouse and lot. Tracking cannot change while there is stock.
  - Receptions ask for lot and expiry. Exits propose the lot that expires first (FEFO) and the user can change it; the POS takes it alone. The sum of the lots always equals the level of the warehouse. Cost stays by product, not by lot.
  - Block the sale of expired lots (company's date, not the server's). Taking them out is an adjustment with reason `EXPIRED`.
  - Alert 30, 15 and 7 days before expiry, configurable; until `NOT-01` exists, in the dashboard alerts.
  - Done, 1 of 4 (catalog-service and API): `V7__stock_lots.sql`. `StockLedger` moves the lots together with the units: FEFO, the lots that the reservation set aside, and what a document took goes back to its lots. Counts and adjustments go lot by lot, with the reason `EXPIRED`; `GET …/inventory/lots`; and the lots of each movement in the history. Different from the data above: the expiry date is in `product_lots`, because it belongs to the lot and not to each warehouse; what enters without a lot goes to the lot `''`, so that a purchase that already happened is never rejected; and `SERIAL` waits for `INV-05`.
  - Done, 2 of 4 (services and API): a reception has a line per lot, with its expiry date, and a purchase with products by lot cannot be recorded as already received; a line of an invoice or of a transfer can choose its lot (`V5__line_lots.sql` in billing, `V3__reception_lots.sql` in purchasing, `V8__stock_transfer_lots.sql` in catalog). The reservation takes the chosen lots first and rejects an expired one; a credit note goes back to the lot of its line. A supplier note does not choose: what is returned leaves from the lots the purchase brought.
  - Done, 3 of 4 (screens): "Control by lot" in the product, the list of lots with its expiry filter (`/inventory/lots`), receptions with a row per lot, counts and adjustments lot by lot, the lot of a line in invoices and transfers, and the lots of each movement in the history. The levels of `GET …/inventory/levels` say the `tracking` of the product. The POS does not ask: what expires first leaves.
  - Done, 4 of 4: the days before expiry are in the company settings (`V4__expiry_alert_days.sql` in company-service: 30, 15 and 7 by default, up to 5, empty for none). The dashboard has a card with the lots that expired or are about to, stronger the closer the date, only when there are any. The demo data has two products by lot, with a lot for each warning and one expired.
  - Done when: with lots that expire in March and May, a sale takes March first; an expired lot cannot be sold or reserved; and a return goes back to its lot.
- [x] **INV-05 · Serial numbers** · M · Needs: INV-02, INV-04
  - **Data:** `stock_serials (company_id, product_id, serial, status, warehouse_id, purchase_id, sale_id, customer_id, warranty_until)`, unique by company and product. States `IN_STOCK`, `SOLD`, `RETURNED_TO_SUPPLIER`, `LOST`.
  - Quantities are whole numbers, and the number of serials must match the quantity. Accept scanner and pasted list. The invoice prints them.
  - Search a serial: `GET …/inventory/serials?query=`, with its purchase, sale, customer and warranty.
  - Done, 1 of 4 (catalog and API): `products.tracking` accepts `SERIAL`, with `warranty_months`; a serial is a lot of a single unit, so it uses the stock, the reservations and the history of the lots, and `stock_serials` (`V9__stock_serials.sql`) follows its movements. `GET …/inventory/serials`, and counts serial by serial. The stock event carries the customer.
  - Done, 2 of 4 (documents and API): the lines of receptions, invoices, credit notes, supplier notes and transfers carry `serials`, one for each unit (`V6__line_serials.sql` in billing, `V4__line_serials.sql` in purchasing, `V10__stock_transfer_serials.sql` in catalog). A reception rejects one that is already in stock; an issued invoice reserves the ones it says, so none is sold twice; a credit note brings back the ones of its line; and a supplier note takes the ones the purchase brought. A purchase with serialized products cannot be recorded as already received.
  - Done, 3 of 4 (screens): "Tracking" in the product (only the quantity, by lot or by serial number) with the months of warranty, and one field for all of them that takes a scanner, a pasted list or a click on the ones in stock. Receptions, invoices, the POS (scanning the serial adds that unit), credit notes, supplier notes, transfers, adjustments and counts; the serials of each document and movement; and `/inventory/serials`, which leads to the purchase, the sale, the customer and the warranty.
  - Done, 4 of 4 (printing and demo data): the serials of each line on the receipt of the browser and in the three files of document-service (letter, ticket and Excel). The demo company buys five laptops and sells two.
  - Done when: a laptop's serial leads to its purchase, sale, customer and warranty; the same serial cannot be sold twice; and a credit note makes it available again.
- [x] **PRD-01 · Categories, subcategories and brands per company** · M · catalog-service, frontend · Needs: LNG-02, STK-03
  - **Data:** `product_categories (id, company_id, system_code null, name null, parent_id, kind PRODUCT|SERVICE|BOTH, income_account_id, inventory_account_id, cost_account_id, active, version)`, two levels at most, unique name per parent without accents or case. `product_brands (id, company_id, name, active)`. `products.category_id` and `brand_id` replace the enum.
  - A category with `system_code` and without `name` is translated; when renamed, `name` wins. Seed the 8 of today (`OFFICE_SUPPLIES` … `OTHER`) for each company and map every product.
  - Default accounts are ids of accounting-service, without a foreign key, and are used by `ACC-03`.
  - A category in use is deactivated, not deleted; its children go with it after a warning.
  - `billing.sale.recorded`, `purchasing.purchase.recorded` and `inventory.stock.valued` carry `categoryId` per line (nullable), taken when the document is recorded.
  - **API:** `GET/POST …/product-categories`, `PUT …/{id}`, and the same for `product-brands`. `PRODUCTS_READ` and `PRODUCTS_UPDATE`. Keep the old enum in the proto as deprecated until the frontend and assistant move.
  - Excel import accepts the name in either language and offers to create the missing ones in the preview. Keep the assistant working.
  - Done when: every product keeps an equivalent category after migrating, the import creates "Laptops" under "Tecnología", and two companies can have different trees.
  - Done: the three parts, with the screen Productos → Categorías y marcas (`/products/categories`). Companies created after the migration get the system's categories the first time they are used, with ids derived from the company.
  - The API carries `categoryId` and `brandId` instead of `category`. The assistant never read the category, so the old enum of the proto has no readers left and can be removed.
  - Left for later: the three account columns exist but the API does not show them until `ACC-02` and `ACC-03`, and changes to a category or a brand are not in the audit log; changes to an item's category and brand are.
- [x] **PRD-02 · Product variants** · L · Needs: PRD-01, INV-01
  - A parent product defines up to 3 attributes (size, color) with their values; each variant is a sellable product (`parent_id`, `attributes jsonb`) with its own SKU, barcode, price, cost and stock. The parent has no stock and cannot be sold or bought.
  - Generate combinations in bulk (maximum 100), choosing which ones; price and cost inherited and editable. Unique by parent and combination.
  - Lists group variants under their parent ("5 variantes"); search by SKU or barcode goes straight to the variant. Reports can add up by parent.
  - A normal product can become the parent of variants only without stock or documents.
  - Done when: a T-shirt with 3 sizes and 2 colors creates 6 products, selling one lowers only its stock, and the parent never appears in the POS as sellable.
  - Done, with the screen `/products/:id/variants/new` and the tab "Variantes" of the item.
  - `billing.sale.recorded` carries `parentId` and `parentName` per line (nullable), taken when the document is saved. The best sellers of the dashboard add up by parent with "Agrupar variantes"; variants sold before that stay apart.
  - Left for later: the assistant ("productos más vendidos") still answers by variant.
  - Category, brand, unit, tax, description and supplier are copied from the parent when creating a variant; changing them later in the parent does not change its variants. Its name and its deactivation do reach them.
- [x] **PRD-03 · Price lists** · M · catalog-service, billing-service · Needs: PRD-01
  - **Data:** `price_lists (id, company_id, name, active, valid_from, valid_to)`; `price_list_items (list_id, product_id or category_id, fixed_price or percent, min_quantity)`; assignment to a customer or a customer category.
  - **Which price applies**, in this order: list of the customer, list of the category, base price. Inside a list: product before category, then the largest `min_quantity` reached. Dates by the document's date. Never add up two lists.
  - A pure function in `policy/`, with an RPC `ResolvePrices(customer, date, lines)` used by invoices, quotes, recurring invoices and POS, so the four agree.
  - The document stores the resulting price and which list gave it; changing a list does not touch documents already created.
  - Changing a price by hand requires the new permission `PRICES_OVERRIDE` (OWNER, ADMIN, BILLER) and leaves an audit entry with both prices. Warn when selling below cost, only to those with `PRODUCTS_COST_READ`.
  - **Screens:** Productos → Listas de precios, with Excel import, and the list in the customer record.
  - Done when: a customer with −10 % from 10 units pays 45,000 for 9 laptops and 40,500 each for 10, the POS and the invoice give the same price, and a SELLER cannot change it.
  - Done: the lists, their screen `/products/price-lists`, the list in the customer record, and one resolution (`SalePricePolicy`) for invoices, quotes, recurring invoices and POS. The line stores the price and the list.
  - Done: a price set by hand in invoices, quotes and recurring invoices (`ManualPricePolicy`). The line keeps the price it replaces and the audit log has both. A SELLER can edit and issue a draft that already has one, but not set another.
  - Done: the below-cost warning in those forms and in the POS, and the Excel import, where a price for the same thing from the same quantity replaces the one of the list.
  - Left out: setting a price by hand in the POS, which shows its prices with ITBIS.
  - A price for an item with variants applies to all of them, and a price for a category to its subcategories. The quantity of each item adds up in the whole document.
- [x] **PRD-04 · Unit conversions** · S · Needs: INV-02
  - **Data:** `product_units (product_id, unit, factor numeric(16,6), barcode, for_purchase, for_sale)`; the base unit has factor 1. Several barcodes per product, each with its unit; a barcode belongs to one product of the company.
  - Stock, Kardex and reservations are always in the base unit. Documents store the unit, its quantity and the factor used; changing a factor does not alter the past. Cost per base unit = cost of the box / factor.
  - Done when: buying 2 boxes of 12 at 1,200.00 each adds 24 units at 100.00, selling 1 box subtracts 12, and scanning the box and the unit give different quantities.
  - Done: the other units in the item record, the unit in the lines of invoices, quotes, recurring invoices and purchases, and the POS, which tells the box from the unit by their barcode. Costs, prices and price lists are those of the item's own unit; a box costs and is worth its factor times more.
  - A unit has one size per item: boxes of 12 and of 24 of the same item need two units (`BOX` and `PACKAGE`).
  - Barcodes that were already repeated stay as they are until somebody changes them.
  - Left out: other units in the product import. Receipts of goods, returns to suppliers, adjustments, transfers and the minimum quantities of a price list are in the item's own unit. Crediting part of a box is written as a fraction of it (`0.0833` is 1 of 12).

### Phase 3. Accounting

All its routes hang from `/companies/{companyId}/accounting`, and its screens from `/accounting` (menu group "Contabilidad", flag `VITE_FEATURE_ACCOUNTING`). Amounts are `numeric(18,2)` in DOP.

- [ ] **ACC-01 · Create accounting-service** · M · Needs: FND-02, FND-03, STK-03, STK-04
  - Follow the new microservice checklist (Java, HTTP 8093, gRPC 50059, database `sanigest_accounting`, `mem_limit` 512m). Flyway from the first migration.
  - **Permissions:** `ACCOUNTING_READ` (OWNER, ADMIN, ACCOUNTANT, VIEWER; also in read-only), `ACCOUNTING_MANAGE` (OWNER, ADMIN, ACCOUNTANT) and `ACCOUNTING_CLOSE_YEAR` (OWNER, ADMIN, ACCOUNTANT). Add them to the frontend's permission type and to the `ACCOUNTING` module.
  - **Data:** `accounting_settings (company_id, start_date null, status NOT_STARTED|OPENING|ACTIVE, version)`.
  - **gRPC services:** `AccountService`, `PostingRuleService`, `JournalService`, `StatementService`. **Consumer:** one group `sanigest-accounting-service-v1`, with an inbox (`processed_events`) and a quarantine, like billing's `SupplierPaymentConsumer`.
  - Done when: the service starts with the stack, answers its health check and `GET …/accounting/settings` through the gateway, rejects a user of another company, and appears in CI, in the images and in both E2E stacks.
- [ ] **ACC-02 · Chart of accounts** · M · Needs: ACC-01, LNG-02
  - **Data:** `accounts (id, company_id, code varchar(20), system_code null, name null, type, normal_balance, parent_id, accepts_entries, control null, active, version)`. `type`: `ASSET`, `LIABILITY`, `EQUITY`, `INCOME`, `COST`, `EXPENSE`. `control`: `RECEIVABLES`, `INVENTORY`, `PAYABLES`, `GOODS_TO_RECEIVE`, `MONEY`. Unique `(company_id, code)` and `(company_id, system_code)`.
  - **Seed** the chart in section 6 when the module is first turned on, once per company. Names are translated by `system_code`; if the company renames one, `name` wins. Normal balance: debit for assets, costs and expenses; credit for the rest; 1.2.90, returns, discounts and 3.4 are the opposite of their group.
  - **Rules:** the code starts with its parent's code; a child has its parent's type; at most 5 levels; only accounts without children accept entries; an account with entries cannot be deleted, change type or get children; one used by a posting rule cannot be deactivated; `control` accounts reject manual entries.
  - **API:** `GET …/accounts?query&type&includeInactive&withBalances&date`, `POST`, `PUT …/{id}`, `POST …/import` (Excel, with preview and errors by row, like customers). Each error has its code.
  - **Screen:** Contabilidad → Catálogo de cuentas: tree with search by code or name, balances, and inactive accounts hidden by default.
  - Done when: a new company has every account of section 6 in both languages, turning the module off and on does not duplicate them, and each rule above has a test that fails without it.
- [ ] **ACC-03 · Posting rules per company** · M · Needs: ACC-02, PRD-01
  - **Data:** `account_mappings (id, company_id, concept, key null, account_id, valid_from timestamptz, created_by)`. Rows are never edited: a change is a new row, and an entry uses the one in force when it is posted.
  - **Concepts:** `MONEY_ACCOUNT` (key: its id), `RECEIVABLES`, `PAYABLES`, `INVENTORY`, `GOODS_TO_RECEIVE`, `SALES_PRODUCT`, `SALES_SERVICE`, `SALES_RETURNS`, `COST_OF_SALES` (key: product category), `INVENTORY_DIFFERENCE`, `EXPENSE` (key: expense category), `ASSET` (key: asset category), `ITBIS_SALES`, `ITBIS_PURCHASES`, `LEGAL_TIP`, `OTHER_SALES_TAXES`, `ISR_WITHHELD_BY_CUSTOMERS`, `ITBIS_WITHHELD_BY_CUSTOMERS`, `ISR_WITHHELD_TO_OTHERS`, `ITBIS_WITHHELD_TO_OTHERS`, `MOVEMENT_CATEGORY` (key: code of `LNG-02`).
  - **Lookup:** exact key, then parent category, then the concept without key. Nothing found: `ACCOUNT_NOT_MAPPED`, and the event waits (`ACC-04`).
  - **Defaults for today's data:** expenses `ELECTRICITY`, `RENT`, `TELECOM`, `TRANSPORT`, `MAINTENANCE`, `ADVERTISING` to their account in 6.2, `PROFESSIONAL_SERVICES` to 6.1 and `OTHER` to 6.2; assets `FURNITURE` 1.2.01, `IT_EQUIPMENT` 1.2.02, `MACHINERY` 1.2.03, `VEHICLES` 1.2.04, `OTHER` 1.2.05; movements `OWNER_CONTRIBUTION` 3.1, `OWNER_WITHDRAWAL` 3.4, `LOAN_RECEIVED` and `LOAN_REPAYMENT` 2.2, `BANK_INTEREST` and `OTHER_INCOME` 4.3, `BANK_FEES` 6.3, `OTHER_EXPENSE` 6.2.
  - `TAX_PAYMENT` has no default: billing asks which tax is being paid (ITBIS, IR-17, IR-3, TSS, ISR, other) and sends it in the event as `taxType`.
  - **New money accounts:** when an event brings an unknown one, create its child account under 1.1.01, 1.1.02 or 1.1.07 by type, asking billing by gRPC outside the transaction.
  - **API:** `GET …/posting-rules` (with what is unmapped) and `PUT …/posting-rules` (list of changes). `ACCOUNTING_READ` and `ACCOUNTING_MANAGE`. Audited.
  - **Screen:** Contabilidad → Configuración: by group (dinero, ventas, compras, gastos, impuestos), with a warning for anything unmapped.
  - Done when: a new company posts every document of the demo data without touching the configuration, and changing the account of "Alquiler" affects only later entries.
- [ ] **ACC-04 · Automatic journal entries** · L · Needs: ACC-03, INV-02
  - **Data:**
    - `journal_entries (id, company_id, number, entry_date, kind, status, description_code, description_params jsonb, description null, origin_type, origin_id, origin_number, rule, event_id, reverses_id null, created_by null, posted_at, version)`. `kind`: `AUTOMATIC`, `MANUAL`, `REVERSAL`, `OPENING`, `CLOSING`. `status`: `DRAFT`, `POSTED`.
    - `journal_lines (entry_id, position, account_id, debit, credit, cost_center_id null, third_party_type null, third_party_id null, memo null)`. Third parties by id only, never the name.
    - `pending_postings (id, company_id, event_id, event_type, origin_type, origin_id, origin_number, document_date, payload jsonb, reason, attempts, created_at, resolved_at)`. Remove the names, reference and notes of supplier payments before storing.
  - **Invariants, in the aggregate and in the database:** debits equal credits (deferred trigger at commit), at least two lines, each line has either a debit or a credit greater than zero, and accounts belong to the company. A trigger rejects `UPDATE` and `DELETE` of anything posted.
  - **Numbering:** `ASI-000001` per company, without gaps, taken in the same transaction as the entry.
  - **Date:** the document's, not the day it was processed: `issueDate`, `creditDate`, `paymentDate`, `documentDate`, `noteDate`, `date`.
  - **Amounts:** one line per account, adding up the document's lines. If rounding leaves a difference of up to 0.05 it goes to the largest line; a larger one is an error and goes to pending.
  - **Events and rules:** consume the 6 topics of the posting table. Unique key `(company_id, origin_type, origin_id, rule)` besides the `eventId`. The order between topics is not guaranteed: every rule must work without having seen another event.
  - **Pending:** reasons `ACCOUNT_NOT_MAPPED`, `MISSING_DATA` (old event), `MONTH_CLOSED`, `UNBALANCED`. It never stops the topic, is never dropped and never goes to a random account. Changing a rule retries on its own; there is also a button.
  - **To decide:** the account for the part of a credit note that the customer had withheld (`total − balanceReduced − refunded`): it was debited to 1.1.08 or 1.1.09 on collection, and the event does not say how it splits between them. The same with a supplier credit note on a document with withholdings: the supplier returns only what it received, and the rest stays in 2.1.01 against 2.3.02 and 2.3.03.
  - Voiding a manual movement creates its reversal with the date of the movement (a movement of a closed month cannot be voided).
  - Ignore events dated before the company's `start_date`, and all of them while it has not started; count them so that the user sees how many.
  - **API:** `GET …/entries?from&to&accountId&originType&originId&kind&query&page&size`, `GET …/entries/{id}`, `GET …/pending`, `POST …/pending/{id}/retry`, `POST …/pending/retry-all`.
  - **Screens:** Contabilidad → Asientos (list and detail with link to its document), Pendientes de contabilizar with a count in the menu, and an "Asiento" tab in invoices, collections, purchases, payments and movements for those with `ACCOUNTING_READ`.
  - **Examples that must be tests**, besides the golden ones:
    - Credit note of 11,800 (10,000 + 1,800 ITBIS) on an invoice with a balance of 5,000: debit returns 10,000 and ITBIS 1,800; credit receivables 5,000 and bank 6,800.
    - Collection of 11,800 with ISR 1,000 and ITBIS 540 withheld: debit bank 10,260, 1.1.08 for 1,000 and 1.1.09 for 540; credit receivables 11,800.
    - Expense of 1,000 with ITBIS 180 taken to cost, paid in cash: debit expense 1,180, credit payables 1,180; then debit payables 1,180, credit cash 1,180.
  - Done when: the "Cash sale entry" golden case passes, every row in section 6 has a test, replaying the whole topic creates no duplicates, and after loading the demo data there is nothing pending and total debits equal total credits.
- [ ] **ACC-05 · Manual entries, reversals and opening entry** · M · Needs: ACC-04
  - **Manual entries:** `DRAFT` → `POSTED`. An unbalanced one can be saved as a draft but not posted; a draft has no number and can be deleted. Control accounts are rejected. Reason or description required. Templates saved by company (lines without amounts). Attachments with the limits of `movement_supports` (5 MB, PDF, PNG or JPEG) until `DOC-01`.
  - **Reversal:** an opposite entry with its own date and a reason, linked in both directions. An entry can be reversed only once, and a reversal cannot be reversed. An automatic entry is reversed by correcting its document, not by hand; the message says which document.
  - **Opening wizard**, 4 steps: start date (first day of a month, not closed); balances proposed on that date from money accounts, receivables, payables and valued stock, read by gRPC; the user completes assets, loans and equity; review and post. What is missing goes to 3.9, which must end at zero: warn, with the option to send it to 3.2.
  - After posting the opening, the company becomes `ACTIVE` and the events already received since that date are posted. Undoing it is allowed while there is no closed month: it reverses everything and starts again.
  - **API:** `POST …/entries`, `PUT …/entries/{id}`, `POST …/entries/{id}/post`, `POST …/entries/{id}/reverse`, `DELETE …/entries/{id}` (drafts), `GET/POST …/opening`. All with `ACCOUNTING_MANAGE`, `Idempotency-Key` and `version`.
  - Done when: the opening of the demo company leaves 3.9 at zero and its control accounts equal to each service; reversing an entry leaves both accounts as before; and posting an unbalanced entry fails in the service and in the database.
- [ ] **ACC-06 · Periods and fiscal year closing** · M · Needs: ACC-05
  - **Months:** use company-service's month closing (D5), through `ClosedMonths`. Before closing, `GET …/closing-checklist?month=` returns each check with its state and link: pending postings, drafts of the month, unreconciled bank lines, depreciation, payroll, control accounts that do not match.
  - Only pending postings block the closing; the rest are warnings. If accounting does not answer, the month is not closed: say why and let the user retry. Companies without the module close as today.
  - An event that arrives for a month already closed waits in pending with `MONTH_CLOSED`: the accountant reopens the month or posts it in the first open day with a note.
  - **Year:** `fiscal_years (company_id, starts_on, ends_on, status OPEN|CLOSED, closing_entry_id, closed_by, reopened_reason)`, by `fiscalYearStartMonth` (1, 4, 7 or 10). Closing requires all its months closed; it creates one `CLOSING` entry on the last day that leaves groups 4, 5 and 6 at zero against 3.2. It is the only entry allowed in a closed month.
  - It can be undone with a reason while the next year is still open; undoing it creates the opposite entry.
  - Statements of that year exclude the `CLOSING` entry; otherwise the income statement would be zero.
  - **API:** `GET …/fiscal-years`, `POST …/fiscal-years/{startsOn}/close`, `/reopen`. `ACCOUNTING_CLOSE_YEAR`.
  - Done when: after closing a year, the balance sheet does not change by a cent, the income statement still shows its figures, groups 4 to 6 start the new year at zero, and closing with something pending is rejected.
- [ ] **ACC-07 · Ledger and financial statements** · L · accounting-service, frontend · Needs: ACC-04, FND-06
  - **Reports:** libro diario, libro mayor (opening balance, movements and running balance by account), balance de comprobación (opening, debits, credits, closing), balance general at a date, estado de resultados and estado de flujo de efectivo.
  - **Income statement:** income (4) − costs (5) = gross profit; − operating expenses (6.1, 6.2) = operating profit; − financial (6.3) + other income (4.3) = result.
  - **Balance sheet:** includes the current year's result as 3.3, computed, without waiting for the closing.
  - **Cash flow:** direct method: lines of money accounts classified by the account on the other side: operating (4, 5, 6, 1.1, 2.1, 2.3), investing (1.2), financing (2.2, 3). Transfers between money accounts do not appear. Its total equals the change of 1.1.01 + 1.1.02 + 1.1.07.
  - Compare with the previous period and year. Drill down from any figure to its entries and from there to the document. Accounts at zero hidden by default.
  - Export to PDF and Excel; the export shows company, RNC, period, date and "Borrador" if the period has something pending.
  - **API:** `GET …/reports/journal`, `/ledger`, `/trial-balance`, `/balance-sheet`, `/income-statement`, `/cash-flow`, each with its dates, `compareWith` and `/export?format=pdf|xlsx`. `ACCOUNTING_READ`; exporting needs `REPORTS_EXPORT`.
  - **Performance:** read from `journal_lines` with an index by company, account and date. Add a monthly summary table only if a year with 200,000 lines takes more than 1 second.
  - Replace the analytics-based income statement (D4). First compare both for one demo month and explain every difference; then remove `GetIncomeStatement` from analytics and keep the address `/reports/income-statement`.
  - Done when: assets = liabilities + equity on every date of the demo data, the "Income statement" golden case passes, cash flow equals the change in money accounts, and each figure of the balance leads to entries that add up to it.
- [ ] **ACC-08 · Automatic integrity checks** · S · Needs: ACC-07
  - Every night (company's time) and on demand: 1.1.03 against receivables, 2.1.01 against payables, 1.1.04 against the value of the Kardex, 1.1.06 against pending receptions, and money accounts against their balances. Also: entries that do not balance and gaps in the numbering.
  - Each service answers its total at a date by gRPC. If one does not answer, that check says "not verified", never "correct".
  - Tolerance 0.00. Show the difference and the documents that explain it, comparing by document id. A document sent minutes ago is "in process", not a difference.
  - **Data:** `integrity_checks (company_id, checked_at, as_of, check_code, ledger_amount, source_amount, status)`. **API:** `GET …/integrity`, `POST …/integrity/run`. **Screen:** Contabilidad → Verificación, with a warning in the closing checklist.
  - Done when: the demo data has no differences, and deleting an entry directly in a test database is detected and named by the next check.

### Phase 4. Cash and banks

- [ ] **TRE-01 · Reconciliation report** · M · billing-service
  - Store the opening and closing balance of each imported statement; check that they match its lines.
  - Report: bank balance, plus deposits in transit, minus outstanding checks = adjusted bank balance; book balance ± unrecorded items = adjusted book balance.
  - Create the missing movement (fee, interest) from the statement line, with its category filled in. Finishing a reconciliation freezes it, and reopening asks for a reason.
  - Done when: the "Reconciliation" golden case shows both sides at 249,500 with each difference explained.
- [ ] **TRE-02 · Real bank statements** · S · Needs files from the user
  - Test with real statements from Popular, Banreservas and BHD, with their data anonymized before committing. Add the column names that are not recognized.
  - Done when: one real, anonymized file from each bank is a test, and importing it twice adds nothing.
- [ ] **TRE-03 · Liquidity forecast** · M
  - Balance today plus receivables and minus payables by due date, recurring invoices and expenses, taxes and payroll, for 30, 60 and 90 days. Adjust collections by each customer's usual delay and let the user see both versions.
  - Show the first day the balance would be negative. Do not count overdue invoices as certain income.
  - Dashboard card: balance by account and total available (the "Liquidity" golden case).
  - Done when: the "Liquidity" golden case passes, and a payable of 900,000 due in 10 days shows that day as the first negative one.
- [ ] **TRE-04 · Deposits and checks** · M
  - Deposit cash from a shift into a bank, and settle cards net of commission and withholding.
  - Shift difference: today what is missing or left over when closing is only stored in the shift, and creates no money movement. Create one with category `CASH_SHORT` or `CASH_OVER` (6.2 and 4.3), visible in the shift, so that the money account and the ledger agree with what was counted.
  - Checks issued: number, payee, date, status (`ISSUED`, `CASHED`, `VOIDED`) and printing.
  - Done when: depositing 50,000 from the shift lowers cash and raises the bank by the same amount; 10,000 in cards settled with 4 % commission leaves 9,600 in the bank and 400 in 6.3; a voided check gives the money back to the account; and a shift that closes 100 short leaves the money account equal to what was counted.

### Phase 5. Purchasing, payables and expenses

- [ ] **APR-01 · Approval rules** · M · company-service
  - Rules by document type (request, purchase order, expense, supplier payment, stock adjustment, discount): from what amount, which role approves, and how many levels.
  - The service that owns the document keeps its state (`PENDING_APPROVAL`, `APPROVED`, `REJECTED` with reason) and asks company-service which rule applies.
  - Nobody approves their own document, except in a company with only one approver. Editing an approved document sends it back to approval. No rule means no approval.
  - Screen: "Por aprobar" inbox, with a count in the menu.
  - Done when: an order of 60,000 with a limit of 50,000 waits for approval, its author cannot approve it, editing it asks again, and without rules everything works as today.
- [ ] **PUR-01 · Purchase requests** · M · Needs: APR-01
  - `PurchaseRequest` (`SOL-000001`): requester, date needed, lines, reason. `DRAFT` → `PENDING_APPROVAL` → `APPROVED` → `ORDERED`, or `REJECTED`/`CANCELLED`. Becomes one or several orders, by supplier.
  - Done when: a request with products of two suppliers creates two orders, and a rejected one shows its reason and cannot be ordered.
- [ ] **PUR-02 · Purchase orders** · L · Needs: PUR-01, INV-01, FND-06
  - `PurchaseOrder` (`OC-000001`): supplier, expected date, warehouse, lines. `DRAFT` → `PENDING_APPROVAL` → `APPROVED` → `SENT` → `PARTIALLY_RECEIVED` → `RECEIVED` → `CLOSED`, or `CANCELLED` if nothing was received.
  - Send it as PDF by email. Receive against the order, in parts. Create the supplier invoice from what was received.
  - Compare order, reception and invoice (three-way match); warn if quantity or price differs beyond a configurable tolerance.
  - Receiving before the invoice arrives must work: the entry stays in 1.1.06 until it does.
  - Recording a purchase without an order stays possible, as today.
  - Permissions `PURCHASE_ORDERS_READ`, `_CREATE`, `_APPROVE`.
  - Screen: indicators (total, pending delivery, overdue, spend of the month), spend for 6 months, orders by status, and tabs for orders, receptions and suppliers.
  - Done when: 20 laptops go through all 8 steps, from request to payment, and stock, payable and journal match at each step.
- [ ] **PUR-03 · Landed cost** · M · Needs: PUR-02, INV-02
  - Freight, insurance, customs and other costs, from the same or another supplier, shared among the received products by value, quantity or weight.
  - The part for units already sold goes to 5.2.
  - Done when: 20 laptops at 35,000 plus 14,000 of freight leave a unit cost of 35,700.00.
- [ ] **PUR-04 · Reorder suggestions** · S · Needs: PUR-02
  - Products at or below minimum, minus what is already ordered, grouped by main supplier, with a suggested quantity up to the maximum. Create the request or order in one click.
  - Done when: a product with minimum 10, maximum 50, stock 4 and 20 already ordered suggests 26, and does not appear again after ordering them.
- [ ] **AP-01 · Free credit days for suppliers** · S
  - Today `ck_suppliers_credit_term` only accepts 15, 30, 60 or 90 days. Accept 1 to 365, keeping the usual ones as shortcuts.
  - Done when: the "Payable" golden case (45 days) passes.
- [ ] **AP-02 · Payment scheduling and batches** · M · Needs: APR-01
  - Calendar of what is due. Select several invoices, choose account and date, get approval, and pay them together with one payment per supplier that covers several invoices.
  - Export the batch for the bank; confirm each bank's format with a real sample first.
  - Advances to suppliers, applied to later invoices.
  - Done when: paying 3 invoices of one supplier creates one payment with 3 applications, one entry and one bank movement; retrying does not pay twice; and an advance of 10,000 lowers a later invoice of 25,000 to 15,000.
- [ ] **EXP-01 · Expense categories and attachments** · M · Needs: LNG-02
  - Own categories per company, each with its account and default DGII cost type (606). Seed with today's `ExpenseCategory`.
  - Attach PDF or photo to purchases and expenses. Reuse the limits of `movement_supports` until `DOC-01`.
  - Done when: a company creates "Combustible", its expenses go to the chosen account and 606 type, and the attached PDF opens only for those who can see the expense.
- [ ] **EXP-02 · Recurring expenses** · S
  - Rent, internet, insurance: frequency, amount and supplier. Creates a **draft**, because the NCF changes every month. Reuse the design of recurring invoices.
  - Done when: a rent on the 31st creates its draft on the last day of shorter months, one per period even if the process runs twice, and nothing is posted until it is confirmed.
- [ ] **EXP-03 · Reimbursements and petty cash** · M · Needs: APR-01
  - An employee submits expenses with receipts; after approval they create an amount owed to the employee (2.1.05). Petty cash has a fixed fund and is replenished against its receipts.
  - Done when: an approved reimbursement of 2,500 appears in 2.1.05 until it is paid, and petty cash with a fund of 10,000 and receipts for 3,200 is replenished with exactly 3,200.

### Phase 6. Sales, customers and collections

- [ ] **CRM-01 · Credit limit and credit block** · M · customer-service, billing-service
  - Customer: credit limit (nullable = no limit), credit days, block with reason. New permission `CUSTOMERS_CREDIT_MANAGE` (OWNER, ADMIN, ACCOUNTANT).
  - Available = limit − open balance − confirmed sales orders not yet invoiced. Billing checks it when issuing on credit, with the customer locked so that two sales cannot both pass.
  - Over the limit, or with invoices overdue by more than N days: block or warn, by company setting. Whoever has the permission can authorize it, with a reason that is audited.
  - The customer record shows limit, balance, available and status.
  - Done when: the "Credit limit" golden case passes with Distribuidora ABC. Cash sales are never blocked.
- [ ] **CRM-02 · Contacts, addresses and follow-ups** · M · customer-service
  - Several contacts (name, position, phone, email, main, receives invoices) and addresses (billing, delivery).
  - Follow-ups: call, visit, email, note; date, owner, result and next action with a reminder. Timeline in the customer record.
  - Own customer tags, besides the fixed category.
  - Done when: an invoice is emailed to the contact marked for it, a follow-up due today appears as pending, and the timeline mixes documents and follow-ups by date.
- [ ] **SAL-01 · Sales orders** · L · Needs: INV-01, CRM-01
  - `SalesOrder` (`PED-000001`): `DRAFT` → `CONFIRMED` → `PARTIALLY_INVOICED` → `INVOICED`, or `CANCELLED`. From a quote or directly; invoiced in one or several parts.
  - Confirming reserves stock until a configurable date. No journal entry and no NCF until it is invoiced.
  - Optional delivery note (conduce) without prices.
  - Done when: an order for 10 invoiced in 6 and 4 ends as `INVOICED` with no units reserved; cancelling releases the reservation; and confirming more than what is available is stopped.
- [ ] **SAL-02 · Customer debit notes** · M
  - B03 and E33: raise an issued invoice (interest, price difference), with its reason and reference. They raise the balance and go in the 607 and the IT-1. Add the series to `ncf_sequences`.
  - Done when: a debit note of 1,180 on an invoice raises its balance by 1,180, appears in the 607 and the IT-1 of its month, and creates its journal entry.
- [ ] **SAL-03 · Pending details of quotes and recurring invoices** · S · Needs: FND-06
  - Email a quote as PDF. Notify when a recurring draft is created. Do not create drafts while the subscription is expired.
  - Done when: the customer receives the quote as PDF, whoever has `INVOICES_CREATE` is told about the draft, and an expired subscription creates none and does not accumulate them for later.
- [ ] **AR-01 · Collections for several invoices, and advances** · M
  - One payment from a customer applied to several invoices, oldest first by default, editable. The rest stays as an advance (2.1.04) that can be applied later or refunded.
  - Keep one receipt (`REC-…`) with its applications. Existing payments become payments with a single application.
  - Done when: a payment of 100,000 on invoices of 60,000 and 30,000 pays both and leaves an advance of 10,000, with one receipt and one entry; and past payments keep their number and amount.
- [ ] **AR-02 · Customer statement** · S · Needs: FND-06
  - Estado de cuenta: opening balance, invoices, notes, payments, closing balance and aging (0–30, 31–60, 61–90, over 90 days). PDF, and email in Pro.
  - Done when: the closing balance equals the receivable of that customer on that date, the aging adds up to it, and the statement comes out in both languages.
- [ ] **AR-03 · Overdue management** · M · Needs: CRM-02
  - List by priority (amount × days late), with last contact, promises to pay (date and amount, kept or broken) and owner.
  - Exclude a customer from automatic reminders. WhatsApp reminders: evaluate the official API and its cost, and ask before contracting.
  - Write off a bad debt with approval: entry to bad-debt expense, and the customer is flagged.
  - Done when: a broken promise returns to the top of the list, an excluded customer gets no reminder, and a write-off leaves the balance at zero with its entry and its approval.

### Phase 7. Fixed assets and budgets

- [ ] **AST-01 · Asset register** · M · accounting-service · Needs: ACC-04
  - `FixedAsset` (`ACT-000001`): category, description, serial, acquisition date, cost, residual value, useful life, method, start of use, location, custodian, status (`ACTIVE`, `IN_MAINTENANCE`, `DISPOSED`, `SOLD`).
  - A purchase of type `ASSET` creates one draft per unit for the user to complete. Existing assets can be registered with their accumulated depreciation. Excel import.
  - Permissions `ASSETS_READ` and `ASSETS_MANAGE`.
  - Done when: buying 3 computers creates 3 drafts, completing them makes their cost equal to the balance of 1.2.02, and an imported asset keeps its previous depreciation.
- [ ] **AST-02 · Depreciation** · M · Needs: AST-01
  - Straight line first, then declining balance and units of production. Company policy: monthly or annual, and whether the first month is full or proportional.
  - Monthly run with preview; one entry per category; repeating it duplicates nothing. The last installment absorbs the rounding. Never below the residual value.
  - Done when: the "Depreciation" golden case passes, and month 60 leaves a book value of exactly 0.00.
- [ ] **AST-03 · Maintenance, transfer, sale and disposal** · M · Needs: AST-02
  - Transfer of location or custodian with history. Maintenance plan and log. Sale (with its invoice) or disposal: depreciates up to the date and books the gain or loss.
  - Dashboard: total value, acquisition cost, depreciation to date and of the year, by category, and top assets.
  - Done when: selling for 30,000 a computer of cost 60,000 and accumulated depreciation of 24,000 books a loss of 6,000 and leaves its accounts at zero; and a disposed asset does not depreciate again.
- [ ] **BUD-01 · Cost centers** · S · Needs: ACC-04
  - Tree per company. Optional on expenses, purchases, sales, payroll and manual entries; copied to the journal lines. The income statement can be filtered by it.
  - Done when: the income statements of all the cost centers plus "sin centro" add up to the company's.
- [ ] **BUD-02 · Budgets** · M · Needs: BUD-01
  - Annual budget by month, account or category, and cost center. `DRAFT` → `APPROVED`, with versions. Copy from last year with a percentage.
  - Compare budget, actual (from the ledger) and committed (approved orders): difference and percentage used. Alerts at 80 % and 100 %, configurable. It warns; it does not block, unless the company chooses so.
  - Screen: categories and subcategories with budget, spent, difference and use, plus a monthly budget vs. actual chart.
  - Done when: with Alquiler 40,000, Electricidad 15,000, Internet 5,000, Transporte 20,000 and Papelería 5,000, spending 25,000 on transport shows 5,000 over.
- [ ] **REP-01 · Remaining management reports** · M · Needs: ACC-07, INV-02
  - Valued inventory on any date; sales by period, customer, product, category, seller and channel; expenses by category; profit by product; purchases by supplier.
  - All with period comparison, filters, CSV and Excel, and a single "Reportes" index that shows only what the role can open.
  - Done when: each report agrees with its account in the ledger for the same period, and a role without permission neither sees it in the index nor opens it by its address.
- [ ] **REP-02 · Dashboard** · M · Needs: TRE-03
  - Cards: sales of the month, collections, pending orders, invoices issued, critical stock, receivables, each with its change against the previous period and a link.
  - Charts: sales against the previous period, sales by category or channel, top sellers, overdue receivables by age. Recent activity (from `FND-04`) and quick actions.
  - Each role sees its own version: the cashier sees their shift, not the company's sales.
  - Done when: each card equals the report it links to, it loads in under 2 seconds with the demo data, and a CASHIER sees no figure of the company.

### Phase 8. Taxes

Before each task, read the current DGII document and write its name and date in a comment next to the rule. The due dates below are starting points to verify.

- [ ] **TAX-01 · Tax calendar** · S · company-service
  - Obligations by company: 606, 607, 608, 609, IT-1, IR-17, IR-3, TSS, IR-2 or IR-1, advance payments. They depend on the type of taxpayer and its activity.
  - Status: on time, in progress, filed, overdue. Extend `TaxForm` and its CHECK in `tax-filings.sql`. Reminders 5 and 1 days before.
  - Due dates to verify: IR-17 and IR-3 on the 10th; 606, 607 and 608 on the 15th; IT-1 on the 20th; IR-2, 120 days after the fiscal year ends; IR-1, March 31.
  - Screen: Impuestos → Calendario, with counters and the steps calculate, review, approve and filed.
  - Done when: for a company with fiscal year in December, the calendar of 2027 shows each due date with its source, moves the ones on holidays as the DGII says, and filing one takes it out of overdue.
- [ ] **TAX-02 · IR-17** · M · purchasing-service
  - Monthly draft from the withholdings on payments, by concept and box, tied to 2.3.02 and 2.3.03. Today there is only a summary inside the 606.
  - Paying it is recorded against those accounts.
  - Done when: its total equals the withholdings on the payments of the month and the movement of 2.3.02 and 2.3.03, and paying it leaves them at zero.
- [ ] **TAX-03 · Report 609** · M · purchasing-service
  - Payments abroad: supplier's country and tax id, type of service, ISR withheld. Supplier type "exterior" and receipt B17/E47. TXT file in the official layout.
  - Done when: the TXT follows the official layout position by position, with one test per column, and the totals match the payments abroad of the month.
- [ ] **TAX-04 · Evidence of each period** · M · Needs: DOC-01
  - When a form is marked as filed: store the generated file, its totals, the DGII receipt and who filed it. If a later change alters a filed month, warn that a correction is needed.
  - Done when: the file downloaded later is identical (same hash) to the one filed, and an invoice added to a filed month warns that a correction is needed.
- [ ] **TAX-05 · IR-2 draft** · L · Needs: ACC-06, AST-02
  - Accounting result to taxable income: adjustments, tax depreciation (a separate book from the accounting one), losses carried forward, advances and withholdings. Annexes from the ledger.
  - IR-1 for sole proprietors after that. Always labeled as a draft to be reviewed.
  - Done when: with the demo year, accounting result ± adjustments = taxable income, every figure leads to its entries, and the PDF says it is a draft.
- [ ] **TAX-06 · Validate with the DGII's tool** · S · Needs the user
  - Run real 606, 607 and 608 files through the prevalidation tool and compare the IT-1 draft with a real return.
  - Done when: the three files pass the tool without errors, and every difference with the real return is explained in writing or fixed.
- [ ] **TAX-07 · Month simulation test** · S
  - One month with 100 sales invoices, 50 purchases, 15 supplier payments with withholding and 10 credit notes. The totals of 606, 607, 608, IT-1, IR-17 and the ledger must agree.
  - Done when: the test generates the month with a fixed seed, all the totals agree to the cent, and it runs in CI.

**Real electronic invoicing** (needs the provider in section 8; today only the simulator exists)

- [ ] **ECF-01 · Real provider** · L — Implement `ElectronicInvoiceProvider` and `ReceivedInvoiceProvider`, first in the DGII's test environment. Validate each XML against the XSDs. From received invoices, deliver the code and amount of each `ImpuestoAdicional`.
  - Done when: a real test e-CF of each type is accepted by the DGII's environment, a rejected one shows the reason, and switching to the simulator is only configuration.
- [ ] **ECF-02 · Consumer invoices under RD$250,000** · M — Send only the summary (RFCE), with its own QR, and keep the XML for 10 years.
  - Done when: an invoice of 249,999.99 to a final consumer sends only the summary, one of 250,000 sends the complete e-CF, and the XML can be downloaded.
- [ ] **ECF-03 · Sequence reuse and status polling** · S — Reuse a rejected e-NCF when the DGII says it was not used; today a new one is always taken. Space out the status queries and stop after a limit.
  - Done when: a rejected e-NCF that the DGII marks as unused is the next one used, one marked as used never is, and polling stops at its limit with a warning.
- [ ] **ECF-04 · Contingency** · L — According to the DGII guide of January 2025. If the DGII does not answer, SaniGest already stores and retries. Missing:
  - Without internet: issue offline with its legend and send within 72 hours.
  - If e-CF cannot be issued: switch to series B for up to 15 days and send the replacing e-CF within 30 calendar days. Requires authorized B sequences.
  - Warn the company before each deadline.
  - Done when: with the DGII simulated as down, sales continue, everything is sent when it returns, each deadline warns before it expires, and no NCF is lost or repeated.
- [ ] **ECF-05 · Data required by the XML** · S — Income type, buyer's foreign document, quantities with 2 decimals.
  - Done when: the XML of an export and of a foreign buyer validate against the XSD.
- [ ] **ECF-06 · More receipt types** · M — Issue 33 (`SAL-02`), 41 (informal suppliers), 43 (minor expenses), 46 (exports) and 47 (payments abroad). Receive types other than 31. 44 and 45 already work.
  - Done when: each type has its series, a valid XML and its line in the 606 or 607, and a type without a sequence says so before issuing.
- [ ] **ECF-07 · Guide to become an electronic issuer** · M — Inside SaniGest, with progress. Requirements: RNC, Oficina Virtual access, digital certificate from an INDOTEL-authorized entity, form FI-GDF-016. Steps: application, tests, sworn statement, certification, e-NCF request. Adjust to the chosen provider.
  - Done when: a test company completes the steps in order, sees what is missing, and can leave and continue another day.

### Phase 9. HR and payroll

Payroll holds the most sensitive data in the system. Salaries never go in logs, analytics or the assistant, and in Kafka only as totals. VIEWER has no access.

- [ ] **PAY-01 · Create payroll-service and its legal parameters** · M · Needs: ACC-01
  - Follow the new microservice checklist. New role `HR_MANAGER`. Permissions: `EMPLOYEES_READ`, `EMPLOYEES_MANAGE`, `PAYROLL_READ`, `PAYROLL_PROCESS`, `PAYROLL_APPROVE`.
  - Table `legal_parameters` with code, value, `valid_from` and source, for: SFS, AFP, SRL (by risk category), INFOTEP, contribution caps, minimum wages by company size, and ISR brackets.
  - **Verify every value** with TSS, DGII and the Ministry of Labor before loading it. Starting points, possibly outdated: SFS 3.04 % employee and 7.09 % employer; AFP 2.87 % and 7.10 %; INFOTEP 1 % employer; ISR exempt up to RD$416,220 a year, then 15 %, 20 % and 25 %.
  - Done when: every value has its official source and date, asking for a date returns the value in force on that date, and only HR_MANAGER, OWNER and ADMIN can open the module.
- [ ] **PAY-02 · Employees and contracts** · M · Needs: PAY-01
  - Employee: cédula or passport, NSS, birth date, contact, bank account (encrypted), position, department, cost center, supervisor, status, documents.
  - Contract: type (indefinite, fixed term, per work), start, salary, frequency (weekly, biweekly, twice a month, monthly), schedule. Salary changes are new rows with their date.
  - Done when: a raise in the middle of the month keeps both salaries with their dates, the bank account is encrypted in the database and masked on screen, and a VIEWER gets 403.
- [ ] **PAY-03 · Attendance, schedules and leave** · M · Needs: PAY-02
  - Shifts, manual or imported records, late arrivals and absences. Overtime and night hours by type.
  - Vacation accrual and balance, sick, maternity and paternity leave and permits, with request and approval.
  - Verify surcharges and days in the Labor Code (starting points: +35 % and +100 % overtime, +15 % night, 14 working days of vacation after one year and 18 after five).
  - Done when: a week of 50 hours splits ordinary and overtime hours as the verified rule says, approved vacation lowers the balance, and overlapping leaves are rejected.
- [ ] **PAY-04 · Payroll calculation** · L · Needs: PAY-02
  - `PayrollRun` (`NOM-000001`): `DRAFT` → `CALCULATED` → `APPROVED` → `PAID`. Recalculates freely until approved; then immutable, and corrected in a later or additional run.
  - Earnings: salary, overtime, commissions, bonuses, incentives. Deductions: SFS, AFP, ISR, loans, advances, garnishments. Employer share kept separately.
  - Each concept declares whether it counts for TSS, ISR and Christmas salary. The slip shows how each amount was obtained.
  - Handle hires and departures mid-period, and the annual ISR adjustment.
  - Done when: with the starting rates above, a salary of 50,000 gives SFS 1,520.00, AFP 1,435.00, ISR 1,854.00 and net 45,191.00. Recompute this case if the verified rates differ.
- [ ] **PAY-05 · Christmas salary, bonus and severance** · L · Needs: PAY-04
  - Regalía pascual (one twelfth of ordinary salary earned in the year, due by December 20), profit sharing (bonificación), and settlement with notice, severance, vacation and proportional Christmas salary, by reason for leaving.
  - Verify each formula in the Labor Code and compare with the Ministry of Labor's calculator, with at least 10 cases saved as tests.
  - Done when: the 10 saved cases match the Ministry of Labor's calculator to the cent, and an employee with 6 months gets half of the Christmas salary.
- [ ] **PAY-06 · Payment and accounting** · M · Needs: PAY-04, ACC-04, FND-06
  - Payslip as PDF and by email. Payment file for the bank, after confirming its format with a real sample.
  - `payroll.posted` and `payroll.paid` carry totals by account and cost center, without names. Monthly provisions in 2.4.
  - Done when: the bank file adds up to the net of the payroll, the entry balances and matches it, no event or log contains a name or an individual salary, and each employee receives only their own slip.
- [ ] **PAY-07 · TSS and IR-3** · M · Needs: PAY-04
  - TSS self-assessment file (SUIR layout), new hires and departures, IR-3 draft, and annual IR-13. All tied to 2.3.04 and 2.3.05.
  - Done when: the files follow the official layout, their totals equal 2.3.04 and 2.3.05 of the month, and a new hire appears in the next file.
- [ ] **PAY-08 · Test company with 10 employees** · S · Needs: PAY-06, PAY-07
  - One full month in the demo data: all seven steps, from salaries to TSS and IR-3. The ledger, slips and files must agree to the cent.
  - Done when: the month closes with the ledger, slips, bank file, TSS and IR-3 equal to the cent, and loading the data again gives the same result.

### Phase 10. Cross-cutting services

- [ ] **NOT-01 · Notification center** · M · notification-service, frontend
  - Bell with unread count, list and link to the document. Preferences by user: in-app, email or none, by type.
  - Types: invoice overdue, low stock, payment received, order approved or waiting for approval, month pending to close, tax due, lot about to expire, rejected e-CF.
  - Only for those with permission to see the document. Group repeats: "12 products with low stock", not 12 notices.
  - Done when: a payment received reaches only those who can see it, reading it on one device clears it on another, repeats are grouped, and an email turned off is not sent.
- [ ] **DOC-01 · File storage in document-service** · L · Needs: FND-06
  - Files in object storage (S3; a compatible container locally), metadata in its database. Company, linked document, type, uploader, hash, size.
  - Allow PDF, images, XML and Office files, by real content and not by extension. Short-lived signed links. Retention by type: tax documents 10 years. Virus scan before production.
  - Access follows the linked document: whoever cannot see the employee cannot see their contract. Move `movement_supports` here.
  - Types: invoices, contracts, receipts, bank statements, employee documents.
  - Done when: an executable renamed to `.pdf` is rejected, a link stops working after 5 minutes, a user of another company gets 404, and what was in `movement_supports` still opens after moving it.
- [ ] **DOC-02 · Document library** · M · Needs: DOC-01
  - Search by type, date, customer, supplier or employee. Versions. Contracts with an end date and reminder.
  - Done when: a search by supplier and date finds the contract, uploading a new version keeps the previous one, and a contract that ends in 30 days gives notice.
- [ ] **SEC-01 · Two-step verification for companies** · M · Keycloak
  - Each user can turn it on in Mi perfil; the owner can require it by role. Recovery codes. Today only platform admins have it. Show active sessions and allow closing them.
  - Done when: an owner requires it for ADMIN and that user cannot enter without setting it up, a recovery code works only once, and closing the other sessions expels them.
- [ ] **SEC-02 · Custom roles** · L
  - Copies of a base role with permissions added or removed. Nobody grants what they do not have; owner-only permissions stay so. Reuse `CompanyRoleDelegationPolicy`.
  - Done when: a cashier without discounts cannot apply one, nobody can grant a permission they lack, and removing a custom role asks where to move its members.
- [ ] **API-01 · Public API and webhooks** · L
  - API keys per company, with scopes, expiry, rate limit and audit. OpenAPI document. Versioned routes (`/v1`).
  - Signed webhooks with retries and a delivery log: invoice issued, payment received, stock changed.
  - Done when: a key with read scope cannot write, a revoked one stops working at once, a webhook that fails is retried and its signature can be verified, and a repeated `Idempotency-Key` does not duplicate an invoice.
- [ ] **API-02 · Online payments for customers** · M · Needs Azul
  - Payment link on the invoice. The gateway's confirmation records the collection once, even if it arrives twice.
  - Done when: the same confirmation received twice records one collection, a false signature is rejected, and a payment started and not finished does not change the balance.
- [ ] **AI-01 · Teach the assistant the new modules** · M
  - Read-only tools for ledger balances, statements, budgets, assets, purchase orders and Kardex, respecting role and active modules. Payroll stays out. Update its help guide with every phase.
  - Done when: it answers the balance of an account with the same figure as the ledger, refuses to a role without permission, and asked about salaries it says it cannot see them.

### Phase 11. Optional modules by type of business

Each one needs `FND-03` and stays off by default. Build one only when a prospect asks for it. Before starting, write its detailed tasks here in the same format and agree on them with the user.

| Task | Module | Scope | Lives in | Needs |
|---|---|---|---|---|
| [ ] **OPT-01** | Sucursales | Branch on documents, warehouses, cash registers and NCF sequences; users limited to branches; results by branch | company-service + all | BUD-01, INV-01 |
| [ ] **OPT-02** | CRM avanzado | Leads, pipeline with stages (new, qualified, proposal, negotiation, won/lost), value, probability, owner; becomes customer and quote | customer-service | CRM-02 |
| [ ] **OPT-03** | Punto de venta avanzado | The POS already exists. Test with a real printer and scanner; hold and resume sales, keyboard shortcuts, mixed payments, offline mode (depends on `ECF-04`) | billing-service, frontend | INV-01 |
| [ ] **OPT-04** | Proyectos | Tasks, hours, costs, billing by progress, profit by project | New service | BUD-01 |
| [ ] **OPT-05** | Servicios y órdenes de trabajo | Order, technician, parts used, labor, signature, invoice | New service, shared with OPT-04 | SAL-01, INV-02 |
| [ ] **OPT-06** | Producción | Bill of materials, production orders, consumption, waste, finished cost, demand planning that creates purchase requests | New service | INV-04, PUR-01 |
| [ ] **OPT-07** | Mantenimiento | Preventive plans and repairs of own or customers' equipment | With OPT-05 | AST-03 |
| [ ] **OPT-08** | Comercio electrónico | Sync products, prices, stock and orders with WooCommerce or Shopify | New service | API-01, SAL-01 |
| [ ] **OPT-09** | Portal de clientes | See and download invoices, statement, pay, accept quotes. Separate access from company users | Gateway + own frontend area | AR-02, API-02 |
| [ ] **OPT-10** | Portal de proveedores | See orders, confirm dates, upload invoices, see payments | Same as OPT-09 | PUR-02, DOC-01 |
| [ ] **OPT-11** | Presupuestos avanzados | Scenarios, rolling forecast, projected statements | accounting-service | BUD-02, TRE-03 |
| [ ] **OPT-12** | Rutas y entregas | Delivery routes, driver, status, proof of delivery | With SAL-01 | SAL-01 |
| [ ] **OPT-13** | Consolidación multiempresa | Combined statements for an owner of several companies, with eliminations | accounting-service | ACC-07 |

### Small pending items

They have no phase yet. Take one when its module is being changed.

- [ ] Void a customer payment and a supplier payment: today a mistake has no way back. Both need their reversal movement.
- [ ] Statement of a supplier, like the customer's one (`AR-02`).
- [ ] Export sales to CSV on the server (`GET /companies/{companyId}/sales/export`). Today the browser downloads page by page, up to 5,000 rows.
- [ ] Customer search without accents: "vasquez" does not find "Vásquez". It needs a normalized column in customer-service.
- [ ] Summary of the customers list (`GET /companies/{companyId}/customers/summary`): its indicators only exist in the frontend's mock.
- [ ] Decide whether card payments distinguish credit from debit: today there is only `CARD`.
- [ ] Load into analytics the invoices and purchases from before its events existed. Only needed if a company has any.

---

## 8. Parallel track: environments, paperwork and production

### Current state

- Dev was last deployed on 2026-12-30. The server is off.
- The EC2 is **off** (about 6 USD a month fixed; about 0.10 USD more per hour while on). GitHub → Actions → **Power** → `start` / `stop`. It takes 7 to 10 minutes to start.
- To deploy: PR to `main`, then PR from `main` to `release-dev`. **Merging the second one turns on the EC2.** Always ask the user first.

| Stage | When | What is real |
|---|---|---|
| 1. Dev updated | Now | The application. Everything external is simulated |
| 2. Dev connected | As each procedure below is finished | Real emails (`OPS-04`); Azul and e-CF in test mode |
| 3. Production, only us | Before the first customer | Everything, with a company of ours, few and small transactions, and the accountant informed |
| 4. First customer | When stage 3 goes well | Everything |

There is no UAT for now: dev does that job. After stage 4, a stable copy to review each version. Each change is tested in dev by someone who did not write it, and nothing is merged to `main` with failing tests.

### Update and test dev

- [x] Merge PR #235 (menu by task, permissions and cash shift).
- [x] Raise billing's memory: it reached 90 % of its 512 MB limit when loading the data. Done with `STK-02`; deploying it needs O1.
- [x] Deploy to dev (2026-12-30). Ask first each time.
- [ ] Change the owner user's password: the site is public and the current one is easy to guess.
- [ ] Decide whether to reload the demo data. First check whether dev has anything worth keeping.
- [ ] Go through every module between two people, in Spanish and in English. At least:
- [ ] Create, edit and void an invoice.
- [ ] Issue an e-CF with the simulated DGII: accepted and rejected.
- [ ] Record a purchase, an expense and a supplier payment.
- [ ] Open the cash register, collect an invoice and close the shift.
- [ ] Invite a user and open the invitation from Mailpit.
- [ ] Sign in with each role and check what it can see and do.
- [ ] Test a subscription with approved payment, rejected payment and failed renewal.
- [ ] Turn off the EC2 when finished.
- [ ] Write the short list (about 10 steps) of what can never fail, to check before each version: sell, collect, buy, pay, issue a note, close the shift, review reports.

### Improve dev

- [ ] Delete old images on each deployment: they pile up on a 30 GB disk (`remote-deploy.sh`).
- [ ] Decide whether it turns off automatically at night. *Recommended.*
- [ ] Decide whether dev needs the assistant. *Recommended: off; use the free local model.*

### Procedures that depend on third parties (the user, start now)

- [ ] **Buy a domain.** Needed for real emails (`OPS-04`) and for the public address.
- [ ] **Ask AWS to take SES out of its test mode**, once the domain is verified (`OPS-04`). The answer can take several days.
- [ ] **Join Azul** to charge subscriptions by card. Ask about its test environment.
- [ ] **Choose a certified e-CF provider.** With our own software there are 14 steps; with a provider, far fewer. Ask about its test environment before contracting. Each customer company is certified with its own digital certificate.
- [ ] **Ask the DGII before contracting** ((809) 689-3444 or informacion@dgii.gov.do): "Si nuestro software emite e-CF a través de un proveedor ya autorizado, ¿necesitamos también la autorización de Proveedor de Servicios?".
- [ ] **Get samples:** bank statements, bank payment files, and a real IT-1.
- [ ] **Set the prices** (O3) and **find the accountant** for the review (O4).

### Platform panel, once there are customers

- [ ] Plans, prices and discounts without touching configuration (needs O3).
- [ ] Assistant cost per company, when the paid model is used.
- [ ] System status: failed emails and rejected receipts.
- [ ] Notices to companies: maintenance and news.
- [ ] SaniGest team with separate roles: support (read only), finance and administrator.

### Production

Do not harden for production until the user says so. All of these are required before the first customer.

- [ ] **Backups:** none exist today. Automatic, encrypted, daily, with a defined retention, and a **tested** restore. *Recommended: PostgreSQL on Amazon RDS.* Include Keycloak and the files. Write how much data and time can be lost at most.
- [ ] Recovery plan: how to rebuild everything on a new machine, practiced once.
- [ ] A fast and tested way to go back to the previous version.
- [ ] Production environment and `release-prod` branch.
- [ ] **OPS-04 · Real emails with Amazon SES** · M · Needs: a domain
  - **Today:** all emails end in Mailpit. `MailDeliveryMode` only has `CAPTURE`, which accepts only local servers, without password or TLS. Keycloak sends its own emails, also to Mailpit.
  - **Cost:** about 0.10 to 0.16 USD per 1,000 emails, depending on the plan. Nothing to pay yet. Confirm it on the AWS page before contracting.
  - [ ] **1. Domain (user and Terraform).** Verify it in SES and publish its SPF, DKIM and DMARC records. Without them the emails go to spam.
  - [ ] **2. Leave the test mode (user).** Until AWS approves it, SES only writes to verified addresses: 200 emails per day at most, 1 per second. AWS asks what is sent and how bounces and complaints are handled, so have step 4 designed first. If it delays or rejects the request, use Resend.
  - [ ] **3. Real sending in notification-service.** A new, explicit mode next to `CAPTURE`: server, user and password from secrets, STARTTLS required, and a sender of our own domain. The service does not start if anything is missing. `CAPTURE` keeps its limits, so dev can never write to a real person by mistake.
  - [ ] **4. Bounces and complaints.** Receive the SES notices, keep a list of addresses not to write to again, and check it before each email. The person who sent the invitation sees that it did not arrive.
  - [ ] **5. Keycloak.** Its emails (password recovery, address verification) through the same account, with its own SMTP password.
  - Laptops and automated tests stay on Mailpit.
  - Done when: an invitation and a password recovery reach a Gmail and an Outlook inbox, not spam, with SPF, DKIM and DMARC passing; and a bounced address, tested with the SES simulator, receives no second email.
- [ ] Azul integration, first in its test environment. e-CF: `ECF-01`.
- [ ] Decide what happens to companies with an expired trial when real payments go live: they would become read only.
- [ ] `SUPPORT_EMAIL` with the real address.
- [ ] Assistant with paid Claude and a spending cap.
- [ ] Spring `prod` profile, TLS between services, Kafka with authentication, and CodeQL warnings reviewed.
- [ ] Personal data protection: privacy policy, data export and account deletion, respecting what tax law requires keeping.
- [ ] **OPS-01 · Logs, metrics and alarms in CloudWatch** · M · Needs: none
  - Logs of every container, searchable by service and company. Keep them 30 days and send only what is useful: the volume of logs is what raises the bill.
  - Alarms by email: service down, outbox stuck, pending postings, rejected messages, disk and memory. One of them fires when the server stops reporting.
  - A monthly spending alarm. Confirm current prices before turning it on.
  - No passwords, tokens, personal data or amounts in logs. The server's role can only write its own logs and metrics. Everything in Terraform.
  - Development on a laptop does not use CloudWatch.
  - Done when: stopping a service on purpose, and stopping the whole server, each send an email.
- [ ] **OPS-02 · CloudTrail** · S · Needs: none
  - The 90-day event history already comes with the account. Add a trail that keeps management events in a private, encrypted S3 bucket, with a defined retention.
  - Alarm on use of the root account and on changes to permissions.
  - Done when: signing in as root sends an email, and stopping the server from the console appears in the trail with who did it.
- [ ] **OPS-03 · Traces in X-Ray** · S · Needs: STK-07, OPS-01
  - The exception in this list: it can wait until after the first customer.
  - Send the OpenTelemetry traces to X-Ray, only a sample of them to control the cost, but always those that end in error. Trace id in the logs.
  - Done when: one sale can be followed from the gateway to its journal entry.
- [ ] Load test with JMeter and the new modules.
- [ ] Require approvals on `main` again when the team returns.
- [ ] As usage grows: next steps and their conditions in [Infrastructure path](#infrastructure-path). Lambda only for isolated jobs such as PDFs.

---

## 9. Later: other countries

The priority is the Dominican Republic. Do not build multi-country support until the second country is chosen.

- From now on: keep Dominican tax and labor rules together and store rates as data.
- **The modules of the DGII are only for Dominican companies** (user's rule, 2026-12-31): 606, 607, 608, IT-1, filed returns, receipt ranges and electronic invoices received. company-service grants `DGII_MODULES` only to companies with country `DO`; each of those operations requires it besides its own permission, and the screens hide them. Every new module of the DGII (IR-17, IR-3, IT-1 improvements, tax calendar, e-CF) must require it too.
- [ ] When the second country is chosen: separate by country taxes, numbering (issuing an invoice still takes an NCF, and the fiscal settings offer its receipts and ITBIS rates), e-invoicing, reports, chart of accounts, payroll, identity document, currency and time zone. The language already follows the country (`LNG-01`).
