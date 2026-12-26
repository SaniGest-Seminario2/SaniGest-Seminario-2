# Autenticación de servicio a servicio (OBS-SEC-009)

Toda llamada gRPC entre servicios lleva **dos identidades**, salvo las [operaciones sin usuario](#operaciones-sin-usuario):

| Header | Contenido | Lo valida |
|---|---|---|
| `authorization` | JWT del usuario final (el mismo que recibió el gateway) | `GrpcAuthenticationInterceptor`: issuer, firma, `typ=Bearer`, `aud` contiene `sanigest-api`, `sub` |
| `x-service-authorization` | Access token *client credentials* del servicio llamante | `ServiceAuthenticationInterceptor`: issuer, firma, `typ=Bearer`, `aud` = audiencia del servicio destino, `azp`, scope requerido, matriz llamante→método |

Ninguna de las dos sustituye a la otra: un token de usuario no tiene la audiencia de un servicio y un token de servicio no
tiene `sanigest-api`, así que ninguno es aceptado en el header del otro (tests `aUserTokenCannotBeUsedAsServiceCredentials`
y `aServiceTokenCannotBeUsedAsUserCredentials`). El usuario efectivo siempre sale del JWT de usuario, nunca de un campo
del mensaje ni de metadata arbitraria (`arbitraryIdentityMetadataIsIgnoredAndCannotImpersonate`).

## Clientes de Keycloak

Un cliente confidencial **por servicio llamante**; ninguno se comparte. Solo `client_credentials` (sin standard flow, direct
grants ni implicit), `fullScopeAllowed=false`, sin el rol `USER` en su service account y sin refresh token.

| Cliente | Default scopes | Audiencias en su token |
|---|---|---|
| `sanigest-gateway-service` | `basic`, `sanigest.user.delegated`, `sanigest.company.delegated`, `sanigest.customer.delegated`, `sanigest.purchasing.delegated`, `sanigest.catalog.delegated`, `sanigest.billing.delegated`, `sanigest.analytics.delegated`, `sanigest.assistant.delegated` | `sanigest-user-service`, `sanigest-company-service`, `sanigest-customer-service`, `sanigest-purchasing-service`, `sanigest-catalog-service`, `sanigest-billing-service`, `sanigest-analytics-service`, `sanigest-assistant-service` |
| `sanigest-company-service` | `basic`, `sanigest.user.delegated` | `sanigest-user-service` |
| `sanigest-customer-service` | `basic`, `sanigest.user.delegated`, `sanigest.company.delegated` | `sanigest-user-service`, `sanigest-company-service` |
| `sanigest-purchasing-service` | `basic`, `sanigest.user.delegated`, `sanigest.company.delegated`, `sanigest.catalog.delegated` | `sanigest-user-service`, `sanigest-company-service`, `sanigest-catalog-service` |
| `sanigest-catalog-service` | `basic`, `sanigest.user.delegated`, `sanigest.company.delegated`, `sanigest.purchasing.delegated` | `sanigest-user-service`, `sanigest-company-service`, `sanigest-purchasing-service` |
| `sanigest-billing-service` | `basic`, `sanigest.user.delegated`, `sanigest.company.delegated`, `sanigest.customer.delegated`, `sanigest.catalog.delegated` | `sanigest-user-service`, `sanigest-company-service`, `sanigest-customer-service`, `sanigest-catalog-service` |
| `sanigest-analytics-service` | `basic`, `sanigest.company.delegated` | `sanigest-company-service` |
| `sanigest-assistant-service` | `basic`, `sanigest.company.delegated`, `sanigest.customer.delegated`, `sanigest.catalog.delegated`, `sanigest.billing.delegated`, `sanigest.analytics.delegated` | `sanigest-company-service`, `sanigest-customer-service`, `sanigest-catalog-service`, `sanigest-billing-service`, `sanigest-analytics-service` |

Cada client scope `sanigest.<servicio>.delegated` lleva un mapper de audiencia hacia su servicio e `include.in.token.scope=true`.
user-service y notification-service no llaman a nadie por gRPC. El cliente `sanigest-user-service` es solo para cambiar
contraseñas en Keycloak ([user-profile.md](user-profile.md)) y no recibe audiencias de otros servicios.

Los secretos solo existen en variables de entorno (`GATEWAY_SERVICE_CLIENT_SECRET`, `COMPANY_SERVICE_CLIENT_SECRET`,
`CUSTOMER_SERVICE_CLIENT_SECRET`, `PURCHASING_SERVICE_CLIENT_SECRET`, `CATALOG_SERVICE_CLIENT_SECRET`,
`BILLING_SERVICE_CLIENT_SECRET`, `ANALYTICS_SERVICE_CLIENT_SECRET`, `ASSISTANT_SERVICE_CLIENT_SECRET`,
`USER_SERVICE_CLIENT_SECRET`): sin
valor por defecto en `config-data/` ni en `compose.yml`, mínimo 32 caracteres. `keycloak-provisioner` los registra en
Keycloak; para rotarlos se cambia `.env` y se repite `docker compose up` (el provisioner actualiza el secreto y los servicios
lo leen al reiniciar). Keycloak invalida el secreto anterior en el acto: rotar en una ventana en la que se reinicien los
llamantes.

## Matriz de autorización

Casi todas las RPC son **delegadas**: actúan en nombre del usuario del JWT y exigen ambas identidades. Los endpoints de usuario no
son invocables con un token de servicio sin usuario.

### Operaciones sin usuario

Las tareas programadas no tienen un usuario detrás. Para ellas existen servicios gRPC aparte, los `*AutomationService`, que se
registran solo con `ServiceAuthenticationInterceptor`. Reglas:

- Un servicio aparte, nunca un método más de uno delegado: el comodín `Servicio/*` del gateway no debe alcanzarlo.
- En la matriz, el método exacto y solo para quien lo necesita. Nunca el gateway ni el asistente.
- Devuelven lo mínimo: el correo de un cliente, no su ficha.
- Quien llama no las usa para algo que pidió una persona: eso va por la delegada, que comprueba sus permisos.


| Llamante (`azp`) | Destino | RPC | Audiencia | Scope | Tipo |
|---|---|---|---|---|---|
| `sanigest-gateway-service` | user-service | `UserService/BootstrapUser`, `UserService/GetCurrentUser`, `UserService/UpdateCurrentUser`, `UserService/ChangePassword` | `sanigest-user-service` | `sanigest.user.delegated` | Delegada |
| `sanigest-company-service` | user-service | `UserService/GetCurrentUser`, `UserService/GetUserProfiles` | `sanigest-user-service` | `sanigest.user.delegated` | Delegada |
| `sanigest-gateway-service` | company-service | `CompanyService/*`, `PlatformService/*` (todas) | `sanigest-company-service` | `sanigest.company.delegated` | Delegada |
| `sanigest-customer-service` | user-service | `UserService/GetCurrentUser` | `sanigest-user-service` | `sanigest.user.delegated` | Delegada |
| `sanigest-customer-service` | company-service | `CompanyService/CheckPermissions` | `sanigest-company-service` | `sanigest.company.delegated` | Delegada |
| `sanigest-gateway-service` | customer-service | `CustomerService/*` (todas) | `sanigest-customer-service` | `sanigest.customer.delegated` | Delegada |
| `sanigest-purchasing-service` | user-service | `UserService/GetCurrentUser` | `sanigest-user-service` | `sanigest.user.delegated` | Delegada |
| `sanigest-purchasing-service` | company-service | `CompanyService/CheckPermissions`, `GetCompany` | `sanigest-company-service` | `sanigest.company.delegated` | Delegada |
| `sanigest-gateway-service` | purchasing-service | `SupplierService/*`, `PurchaseService/*` (todas) | `sanigest-purchasing-service` | `sanigest.purchasing.delegated` | Delegada |
| `sanigest-catalog-service` | user-service | `UserService/GetCurrentUser` | `sanigest-user-service` | `sanigest.user.delegated` | Delegada |
| `sanigest-catalog-service` | company-service | `CompanyService/CheckPermissions` | `sanigest-company-service` | `sanigest.company.delegated` | Delegada |
| `sanigest-catalog-service` | purchasing-service | `SupplierService/GetSupplier` | `sanigest-purchasing-service` | `sanigest.purchasing.delegated` | Delegada |
| `sanigest-gateway-service` | catalog-service | `ProductService/*` (todas) | `sanigest-catalog-service` | `sanigest.catalog.delegated` | Delegada |
| `sanigest-purchasing-service` | catalog-service | `ProductService/GetProduct` | `sanigest-catalog-service` | `sanigest.catalog.delegated` | Delegada |
| `sanigest-billing-service` | user-service | `UserService/GetCurrentUser` | `sanigest-user-service` | `sanigest.user.delegated` | Delegada |
| `sanigest-billing-service` | company-service | `CompanyService/CheckPermissions` | `sanigest-company-service` | `sanigest.company.delegated` | Delegada |
| `sanigest-billing-service` | customer-service | `CustomerService/GetCustomer`, `FindCustomers` | `sanigest-customer-service` | `sanigest.customer.delegated` | Delegada |
| `sanigest-billing-service` | company-service | `CompanyAutomationService/GetReminderSender` | `sanigest-company-service` | `sanigest.company.delegated` | Sin usuario |
| `sanigest-billing-service` | customer-service | `CustomerAutomationService/GetReminderContact` | `sanigest-customer-service` | `sanigest.customer.delegated` | Sin usuario |
| `sanigest-billing-service` | catalog-service | `ProductService/GetProduct`, `ReserveStock`, `ReleaseStock` | `sanigest-catalog-service` | `sanigest.catalog.delegated` | Delegada |
| `sanigest-gateway-service` | billing-service | `InvoiceService/*`, `ReconciliationService/*`, `QuoteService/*`, `RecurringInvoiceService/*`, `SalesTaxReportService/*`, `PlatformUsageService/*` (todas) | `sanigest-billing-service` | `sanigest.billing.delegated` | Delegada |
| `sanigest-analytics-service` | company-service | `CompanyService/CheckPermissions` | `sanigest-company-service` | `sanigest.company.delegated` | Delegada |
| `sanigest-gateway-service` | analytics-service | `AnalyticsService/*` (todas) | `sanigest-analytics-service` | `sanigest.analytics.delegated` | Delegada |
| `sanigest-gateway-service` | assistant-service | `AssistantService/*` (todas) | `sanigest-assistant-service` | `sanigest.assistant.delegated` | Delegada |
| `sanigest-assistant-service` | company-service | `CompanyService/CheckPermissions`, `UseAssistantQuestion`, `ReturnAssistantQuestion` | `sanigest-company-service` | `sanigest.company.delegated` | Delegada |
| `sanigest-assistant-service` | customer-service | `CustomerService/GetCustomer`, `ListCustomers` | `sanigest-customer-service` | `sanigest.customer.delegated` | Delegada |
| `sanigest-assistant-service` | catalog-service | `ProductService/GetProduct`, `ListProducts` | `sanigest-catalog-service` | `sanigest.catalog.delegated` | Delegada |
| `sanigest-assistant-service` | billing-service | `InvoiceService/ListInvoices`, `ReceivableService/ListReceivables`, `GetReceivable`, `SaleService/ListSales`, `MovementService/ListMovements` | `sanigest-billing-service` | `sanigest.billing.delegated` | Delegada |
| `sanigest-assistant-service` | analytics-service | `AnalyticsService/*` (todas son lecturas) | `sanigest-analytics-service` | `sanigest.analytics.delegated` | Delegada |

La matriz está en `sanigest.security.service-auth.callers` de cada servicio destino (`config-data/user-service.yml`,
`config-data/company-service.yml`). El comodín `Servicio/*` cubre solo los métodos de ese servicio. Un método nuevo de
user-service no queda accesible hasta añadirlo a la matriz. company-service **no** puede llamar a `BootstrapUser`: el
alta de identidad solo ocurre desde el gateway.

Resultado de la validación (fail-closed, mensaje genérico, log con `reason` y método, nunca el token):

| Situación | Status gRPC |
|---|---|
| Falta `x-service-authorization`, token inválido, caducado, firma o issuer ajenos, otra audiencia, sin `azp` | `UNAUTHENTICATED` |
| Falta el scope requerido, o el `azp` no tiene ese método en la matriz | `PERMISSION_DENIED` |
| Falta el JWT de usuario (operación delegada) | `UNAUTHENTICATED` |

## Componentes (library `security`)

- `ServiceTokenProvider`: obtiene el token con `client_secret_basic`, lo cachea y lo renueva `refresh-skew` (60 s) antes
  de expirar. Una sola petición concurrente (las demás esperan el resultado). Si la renovación falla conserva el token
  vigente mientras le queden ≥ 5 s; después falla cerrado. Timeout propio (`timeout`, 5 s). Nunca incluye el secreto en
  excepciones ni en `toString()`.
- `ServiceCredentialsInterceptor` (saliente): añade `x-service-authorization`, sustituyendo cualquier valor previo; sin
  token la llamada termina en `UNAVAILABLE` sin llegar a la red.
- `ServiceAuthenticationInterceptor` (entrante) + `ServiceJwtDecoders`/`ServiceTokenValidator`: valida y deja la
  identidad en `GrpcSecurityContext.getServiceIdentity()`.
- `ServiceAuthenticationProperties` / `ServiceClientProperties`: configuración validada al arrancar.

Disponibilidad: si Keycloak no responde, las llamadas entre servicios fallan (`UNAVAILABLE`) una vez caducado el token
cacheado (≤ 15 min). No hay modo degradado ni bypass.

## Autorización distribuida (`CheckPermissions`)

`CompanyService/CheckPermissions` es la API para que los demás servicios (customer, purchasing, catalog y los futuros, como billing) autoricen. La decisión
combina, en cada llamada y sin caché:

1. **Servicio llamante**: token de servicio válido y presente en la matriz (hoy solo el gateway; cada servicio nuevo se
   añade como fila explícita con su propio cliente).
2. **Usuario delegado**: JWT de usuario válido; su UUID se resuelve en user-service (`GetCurrentUser`), que exige correo
   verificado y estado `ACTIVE` (un usuario suspendido queda denegado).
3. **Empresa y membresía**: membresía `ACTIVE` del usuario en `companyId`; `SUSPENDED`/`REMOVED` deniegan.
4. **Rol → permiso**: `CompanyRolePermissions` (denegación por defecto).

Las revocaciones (suspensión, expulsión, cambio de rol, usuario suspendido) son efectivas en la llamada siguiente porque
nada se cachea. Cualquier error de dependencia (user-service caído, BD) produce un error gRPC, nunca `allowed=true`.
No hay dependencia circular: company-service → user-service y nunca al revés.

La empresa no tiene hoy un estado propio (activa/suspendida): no existe ese ciclo de vida en el dominio. Cuando se defina,
debe añadirse como condición 3 bis en `CompanyAuthorizationService`.

## Despliegue local

```bash
# .env: GATEWAY_SERVICE_CLIENT_SECRET y COMPANY_SERVICE_CLIENT_SECRET (openssl rand -hex 32)
docker compose up -d     # keycloak-provisioner aprovisiona antes de arrancar gateway y company-service
docker compose run --rm -e DRY_RUN=true keycloak-provisioner   # plan sin aplicar
```

Ver [infrastructure/keycloak/README.md](../infrastructure/keycloak/README.md) para la migración del realm.

## Analytics Service (Python)

`services/analytics-service` aplica las mismas reglas sin `libraries/security` (no es Java): `app/security/tokens.py`
replica `AccessTokenValidator`, `ServiceTokenValidator` y la matriz de llamadores (`ANALYTICS_ALLOWED_CALLERS`, por
defecto `sanigest-gateway-service` y `sanigest-assistant-service`, todos los métodos), y `app/security/interceptor.py` las aplica a cada llamada
gRPC en el mismo orden (servicio, luego usuario). Su credencial propia (`app/clients/service_token.py`) solo tiene el scope
`sanigest.company.delegated`, para `CheckPermissions`.

`services/assistant-service` usa las mismas reglas y solo admite al gateway. Reenvía siempre el JWT de quien pregunta y sus
filas de la matriz contienen únicamente lecturas, salvo el contador de preguntas del plan: `tests/unit/test_read_only.py` compara su lista de RPC con la de cada
servicio, de modo que ninguna de las dos puede crecer sin la otra.
