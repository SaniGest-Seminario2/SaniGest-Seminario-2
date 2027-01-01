# Backend rules

Java 21 and Spring Boot services, plus analytics, assistant and document in Python. `libraries/architecture-rules` checks most of
what follows in every service.

## Where each class goes (Java)

Root package: `com.sanigest.<service>`. Each package holds one kind of class.

| Package | Contains | Does not do |
|---|---|---|
| `grpc` | `*GrpcService`: reads the request, calls one service or facade, returns contract messages | Rules, queries, entities in signatures |
| `controllers/<domain>` (gateway) | `*Controller`: REST to gRPC | Business rules, calling another controller |
| `service` | `*Service`: a use case. Opens the transaction and applies the policies | SQL, JPA, network calls inside a transaction |
| `policy` | `*Policy` and rules: decide with the data they receive | Spring, database, network |
| `repository` | `*Repository`; `repository/query`, `/custom`, `/sequence` (`*NumberSequence`) | Business decisions |
| `entity`, `entity/embeddable` | JPA mapping and the entity's own invariants | Calling services or repositories |
| `dtos/{command,query,page,view,result,summary,report,integration}` | Data between layers, as records | Logic |
| `enums/{status,type,category,permission,sort,filter,action,failure}` | Fixed values, by what they mean | Visible texts |
| `mappers` | Conversions between entity, DTO and contract | Queries, rules |
| `exceptions` | `*Errors`, `*Exception`: the service's own errors, as codes | Texts in a language |
| `messaging/{outbox,consumer,handler,validation}` | Publishing and receiving events | Publishing to Kafka without the outbox |
| `client`, `client/provider` | Calls to other services; external providers and their simulations | Business rules |
| `scheduler`, `worker` | When something runs; background work | The rule itself, which is in a service |
| `config`, `config/properties` | Wiring; `*Properties` | Logic |
| `security`, `metrics`, `templates`, `filter` | What the name says | Anything else |

### Design patterns: `utils/<category>`

Never directly in `utils`. `facade` (`*Facade`: joins services and remote calls, and opens no transaction), `specification`
(`*Specifications`), `calculator` (`*Calculator`: pure), `matcher` (pure), `resolver`, `builder`, `registry`, `classifier`, `validator`,
`export`, `text`, `time`, `image`, `logging`, `ratelimit`.

The end of the name decides the package: `ArchitectureRules.CATEGORIES`. A new category is added there, in the same change.

### Dependencies

- `grpc`, `controllers`, `messaging/consumer` → `service` or `utils/facade` → `policy`, `repository`, `client`.
- Only `repository`, `utils/specification`, `entity` and `config` know SQL or JPA. Only services and the coordinators (`utils/facade`,
  `messaging/outbox`, `messaging/handler`) use repositories.
- `mappers`, `repository`, `policy`, `entity`, `dtos`, `enums`, `exceptions` and `utils` (except `facade`) never use a service.
- A context inside another service (`catalog.inventory`) has the same packages and is only used through the interfaces of its root.

## Between services

- Each service owns its database. Ask by gRPC when the answer is needed now; listen to events when it can wait.
- Events are written with `libraries/outbox`, in the same transaction as the change. Consumers ignore a repeated `eventId`.
- Contracts (`.proto`, events) only grow, with optional fields. A breaking change is a new version.
- What several services share goes in a library: `errors`, `authorization`, `security`, `validation`, `paging`, `cache`, `outbox`,
  `grpc-communication`. A library does not know any service.

## Always

- Every table has `company_id` and every query filters by it. A test proves that one company cannot reach another's data.
- The service checks the permission, even if the gateway or the screen already did.
- Money is `BigDecimal` with 2 decimals, `HALF_UP`, and travels as text.
- An error is a code in `error-messages.properties` with its translation in the frontend's `server` texts.
- An issued document is not edited: it is corrected with a note, a reversal or a void.
- Changing a controller changes `openapi.json`: regenerate it, and then the frontend's types (`npm run api:types`).
- Tax rules follow the DGII's documents.

## Python

- Layers, in `pyproject.toml` (`lint-imports`): `main` → `api`, `grpc`, `messaging` → the domain → `clients`, `db` → `security` → `config`.
- analytics: `queries` and `projections` only know the database; `contracts` is pure.
- assistant: `agent` → `tools` (one file per topic, declared in `registry.py`) → `texts` and `guards`. Tools only read.
- document: `documents` does not know the output format; `rendering` does not know the server.
- One file, one topic. Split it before it mixes two.
