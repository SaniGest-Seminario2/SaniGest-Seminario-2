# Gestión de membresías, invitaciones y propiedad

Cómo administra Company Service a los miembros de una empresa y el ciclo de vida de las invitaciones después de crearlas. La creación y la aceptación de invitaciones están en [company-invitations.md](company-invitations.md), [company-invitation-api.md](company-invitation-api.md) y [company-invitation-accept-api.md](company-invitation-accept-api.md). Los roles y permisos, en [company-rbac.md](company-rbac.md).

## Endpoints

Todos requieren `Authorization: Bearer <access token>`. El Gateway solo valida la forma de la solicitud y reenvía el header; Company Service vuelve a validar el JWT, obtiene el usuario de User Service (UUID interno, nunca el `sub`) y autoriza. Las respuestas usan `ApiResponse`.

| Método y ruta | RPC | Permiso | Éxito |
|---|---|---|---|
| `GET /users/me/companies` | `ListMyCompanies` | — (propias, ACTIVE y SUSPENDED) | 200 |
| `GET /users/me/invitations` | `ListMyInvitations` | — (PENDING vigentes para el correo verificado del JWT) | 200 |
| `GET /companies/{companyId}` | `GetCompany` | `COMPANY_READ` | 200 |
| `GET /companies/{companyId}/members/me` | `GetMyMembership` | membresía ACTIVE o SUSPENDED | 200 |
| `GET /companies/{companyId}/permissions/me` | `GetMyPermissions` | membresía ACTIVE | 200 |
| `POST /companies/{companyId}/permissions/check` | `CheckPermissions` | — (decide; nunca 403) | 200 |
| `POST /companies/{companyId}/transfer-ownership` | `TransferOwnership` | `COMPANY_OWNERSHIP_TRANSFER` | 200 |
| `GET /companies/{companyId}/members` | `ListMembers` | `MEMBERS_READ` | 200 |
| `GET /companies/{companyId}/members/{userId}` | `GetMember` | `MEMBERS_READ` | 200 |
| `PATCH /companies/{companyId}/members/{userId}/role` | `UpdateMemberRole` | `MEMBERS_UPDATE_ROLE` | 200 |
| `POST /companies/{companyId}/members/{userId}/suspend` | `SuspendMember` | `MEMBERS_UPDATE_STATUS` | 200 |
| `POST /companies/{companyId}/members/{userId}/reactivate` | `ReactivateMember` | `MEMBERS_UPDATE_STATUS` | 200 |
| `DELETE /companies/{companyId}/members/{userId}` | `RemoveMember` | `MEMBERS_REMOVE` | 200 |
| `GET /companies/{companyId}/invitations` | `ListInvitations` | `INVITATIONS_READ` | 200 |
| `GET /companies/{companyId}/invitations/{invitationId}` | `GetInvitation` | `INVITATIONS_READ` | 200 |
| `POST /companies/{companyId}/invitations/{invitationId}/revoke` | `RevokeInvitation` | `INVITATIONS_REVOKE` | 200 |
| `POST /companies/{companyId}/invitations/{invitationId}/resend` | `ResendInvitation` | `INVITATIONS_RESEND` | 202 |
| `POST /invitations/{invitationId}/decline` | `DeclineInvitation` | — (destinatario: correo verificado vigente = correo de la invitación) | 200 |

Parámetros y cuerpos:

- Paginación: `page` (base 0, máx. 10000) y `size` (1..100; sin indicar, 20). La respuesta trae `items`, `page`, `size`, `totalElements`, `totalPages`.
- `GET .../members`: `status` (`ACTIVE`, `SUSPENDED`, `INACTIVE`; por defecto ACTIVE y SUSPENDED) y `role`.
- `GET .../invitations`: `status` (estado **efectivo**: una PENDING vencida es `EXPIRED`), `role`, `email` (coincidencia exacta del correo normalizado) y `sort` (`createdAt,desc` por defecto, `createdAt,asc`, `expiresAt,asc`, `expiresAt,desc`). Siempre se desempata por id, de modo que la paginación es estable.
- `PATCH .../role`: `{"role": "CASHIER"}`. `POST .../transfer-ownership`: `{"newOwnerUserId": "<uuid>"}`. `POST .../permissions/check`: `{"permissions": ["INVOICES_CREATE", ...]}` (1..50).
- Las propiedades no permitidas se rechazan (400) para evitar asignaciones masivas.

Errores:

| Situación | gRPC | HTTP |
|---|---|---|
| Sin token o token inválido (firma, `iss`, `aud`, `typ`, expiración) | `UNAUTHENTICATED` | 401 |
| Forma inválida (ids, enums, paginación, cuerpo) | `INVALID_ARGUMENT` | 400, `"campo: mensaje; ..."` |
| Transición no permitida (reactivar a un miembro activo, revocar una aceptada, reenviar una vencida) | `INVALID_ARGUMENT` | 400 |
| Sin membresía ACTIVE, sin permiso, objetivo no administrable, otra empresa | `PERMISSION_DENIED` | 403 (mensaje genérico; no revela si la empresa existe) |
| Miembro o invitación inexistente **en esa empresa** (solo para quien está autorizado) | `NOT_FOUND` | 404 |
| Cambio concurrente (bloqueo no obtenido o versión) | `ALREADY_EXISTS` | 409; reintentar |
| Reenvío antes de la espera mínima o superado el máximo | `RESOURCE_EXHAUSTED` | 429 |

## Máquina de estados de la membresía

```plantuml
@startuml
[*] --> ACTIVE : crear empresa (OWNER)\naceptar invitación
ACTIVE --> SUSPENDED : suspend
SUSPENDED --> ACTIVE : reactivate
ACTIVE --> INACTIVE : remove
SUSPENDED --> INACTIVE : remove
INACTIVE --> ACTIVE : aceptar una invitación nueva\n(rol de la invitación)
note right of ACTIVE
  OWNER: nunca SUSPENDED ni INACTIVE
  (CHECK en BD + entidad).
  Cambio de rol: ACTIVE o SUSPENDED,
  nunca hacia/desde OWNER.
end note
@enduml
```

- **Baja lógica.** `remove` deja la fila en `INACTIVE` (historial y unicidad empresa-usuario intactos). Repetirla devuelve el estado actual sin escribir ni auditar.
- **Reincorporación (INACTIVE, «dado de baja»).** Quien fue dado de baja vuelve aceptando una invitación nueva; se reutiliza su fila con el rol de la invitación, nunca con el anterior. Se audita `INVITATION_ACCEPTED` y `MEMBER_REJOINED` (`removedMemberRejoinsThroughANewInvitation`).
- **Suspensión (SUSPENDED) ≠ baja.** Un miembro SUSPENDED vuelve **solo** con `POST .../reactivate` (permiso `MEMBERS_UPDATE_STATUS`), que conserva su rol. No puede usar una invitación para evadir la suspensión (403, `suspendedMemberCannotUseAnInvitationToBypassTheSuspension`), ni conserva permisos: la siguiente comprobación ya lo deniega (sin caché). Un miembro ACTIVE que recibe una invitación obtiene 409: la invitación no cambia roles.
- Cambiar el rol de un miembro SUSPENDED no levanta la suspensión.

## Reglas de administración

`MembershipManagementPolicy` decide sobre el **objetivo**; `CompanyRolePermissions` ya decidió sobre la **acción**:

1. Nadie administra su propia membresía (evita autoelevación y auto-bloqueo).
2. El OWNER solo cambia mediante transferencia: no se suspende, no se da de baja, no cambia de rol.
3. Solo se administra a quien el actor podría haber asignado ese rol: OWNER administra a todos los demás; ADMIN solo a los roles operativos (no a otro ADMIN); los roles operativos no administran a nadie.
4. El rol nuevo debe ser delegable por el actor (`CompanyRoleDelegationPolicy`); OWNER nunca se asigna por cambio de rol (400).
5. Revocar o reenviar una invitación exige poder asignar su rol: un ADMIN no anula ni reenvía la invitación de ADMIN que creó el OWNER.

## Transferencia de propiedad

Modelo de **un único OWNER** por empresa, garantizado por el índice único parcial `uk_company_memberships_single_owner`. En una transacción:

1. Se bloquean, en una sola consulta ordenada por id, las filas del actor y del destino (`FOR UPDATE`) y se autoriza al actor con su fila bloqueada.
2. Se bloquea la empresa (`FOR UPDATE`): serializa transferencias concurrentes.
3. El OWNER actual pasa a ADMIN (flush) y **después** el destino pasa a OWNER (flush): el índice se comprueba por sentencia y nunca hay dos OWNER.
4. Se actualiza la proyección `companies.owner_id` y se audita `OWNERSHIP_TRANSFERRED`.

El destino debe ser un miembro ACTIVE (400 si está suspendido o dado de baja; 404 si no es miembro). Tras la transferencia, el antiguo OWNER ya no tiene `COMPANY_DELETE` ni `COMPANY_OWNERSHIP_TRANSFER`.

## Ciclo de vida de la invitación

```plantuml
@startuml
[*] --> PENDING : crear (token + evento de entrega)
PENDING --> PENDING : resend\n(token rotado, vigencia renovada,\nevento de entrega nuevo)
PENDING --> ACCEPTED : accept (correo verificado;\ntoken opcional)
PENDING --> REVOKED : revoke
PENDING --> DECLINED : decline (destinatario)
PENDING --> EXPIRED : vence (estado efectivo en consultas)
ACCEPTED --> [*]
REVOKED --> [*]
DECLINED --> [*]
EXPIRED --> [*]
@enduml
```

- **Revocar** es idempotente (una segunda revocación devuelve el estado sin escribir ni auditar). La fila nunca se borra. Revocar una ACCEPTED o una vencida es 400.
- **Reenviar** solo aplica a una PENDING vigente: genera un token nuevo, guarda su hash (el enlace anterior deja de servir, aunque un evento de entrega antiguo llegue más tarde), renueva la vigencia (`company.invitation.ttl`), incrementa `resend_count`, fija `last_sent_at` y añade al outbox un evento de entrega nuevo, todo en la misma transacción. Una invitación vencida no se reactiva: se crea otra.
- **Límites de reenvío** (`config-data/company-service.yml`):
  - `company.invitation.resend-cooldown` (`COMPANY_INVITATION_RESEND_COOLDOWN`, 60 s): espera mínima desde el último envío (creación o reenvío). Absorbe el doble clic y los reintentos automáticos sin generar correos duplicados.
  - `company.invitation.max-resends` (`COMPANY_INVITATION_MAX_RESENDS`, 5, máx. 20): superado, hay que revocar y crear otra.
- **Contrato del evento.** El reenvío reutiliza `company.invitation.created` v1 en el topic `company.invitation.delivery.v1`, con un `eventId` nuevo y el token cifrado con AAD ligado a ese evento. Notification deduplica por `eventId` y cancela los correos de vigencias anteriores que aún no empezaron a enviarse; no se garantiza «exactamente un correo» (ver [company-outbox.md](company-outbox.md#garantías)). En el outbox, `uk_outbox_invitation_delivery` admite un solo evento por invitación y vigencia (ver [company-outbox.md](company-outbox.md)).

- **Rechazar** (`decline`): solo el destinatario, identificado por su correo verificado **vigente** (JWT contrastado con User Service), sin token. Pasa a `DECLINED` (terminal) sin crear membresía y registra `declined_by`/`declined_at`. Repetirlo devuelve el resultado sin escribir (`replayed`). Una invitación inexistente, de otro destinatario o ajena da el mismo 403 que la aceptación. Después no se puede aceptar, revocar ni reenviar; volver a invitar crea una invitación nueva. Migración: `ck_company_invitations_status` sustituye al CHECK que Hibernate generó sin `DECLINED` (`ddl-auto: update` no lo amplía).
- **Cierre y correos pendientes.** Revocar, aceptar y rechazar añaden al outbox, en la misma transacción, `company.invitation.closed` v1. Notification Service cancela los correos de esa invitación que aún no empezaron a enviarse (ver [notification-inbox.md](notification-inbox.md#9-bis-obsolescencia-de-correos-de-invitación)). La expiración no necesita evento.

## Concurrencia

| Carrera | Mecanismo | Resultado |
|---|---|---|
| Revocar vs aceptar | Ambas bloquean la invitación (`FOR UPDATE`) | Gana exactamente una; si gana la aceptación hay membresía, si gana la revocación no |
| Reenviar vs aceptar | Igual | El token aceptado es el vigente en ese momento |
| Rechazar vs aceptar / revocar / reenviar | Igual | Un único estado terminal y un único evento de cierre con el motivo ganador (`concurrentDeclineAcceptRevokeAndResendHaveExactlyOneTerminalWinner`) |
| Cambio de correo vs aceptar | La identidad se resuelve (User Service) antes de bloquear la invitación | Se acepta solo si el correo verificado vigente en ese instante coincide; ver [auth-architecture.md](auth-architecture.md) |
| Dos cambios de rol sobre el mismo miembro | Bloqueo de la fila del objetivo | Serializados; la auditoría encadena `fromRole → toRole` sin pérdidas |
| Dos transferencias del mismo OWNER | Bloqueo de la fila del OWNER y de la empresa | Una gana; la otra ve al actor ya como ADMIN y recibe 403 |
| Transferir a X vs dar de baja a X | Bloqueo de la fila de X | O X es OWNER (y la baja se deniega) o X está INACTIVE (y la transferencia falla) |
| Revocar/reenviar vs suspensión del actor | La fila del actor se lee con `FOR SHARE` dentro de la transacción | La autorización no puede quedar obsoleta mientras se modifica |

Un fallo al obtener un bloqueo (interbloqueo, `lock_timeout`) se traduce en 409 `CONCURRENT_CHANGE`. Las escrituras no se reintentan automáticamente.

## Auditoría

Tabla `audit_events`, escrita por `AuditTrail` en la **misma transacción** del cambio (`Propagation.MANDATORY`): si el cambio se revierte, la auditoría también; una operación denegada no deja rastro (las denegaciones se miden con métricas). Acciones: `COMPANY_CREATED`, `INVITATION_CREATED/RESENT/REVOKED/ACCEPTED/DECLINED`, `MEMBER_ROLE_CHANGED/SUSPENDED/REACTIVATED/REMOVED/REJOINED`, `OWNERSHIP_TRANSFERRED`.

- Columnas: `occurred_at` (UTC, `Clock` del servicio), `action`, `outcome`, `actor_user_id`, `actor_service`, `company_id`, `target_user_id`, `target_type`, `target_id`, `correlation_id`, `details` (≤ 500, solo códigos: roles, contadores, ids de evento).
- **Nunca** correos, tokens, hashes ni cuerpos de solicitud.
- **Solo inserción**: triggers `BEFORE UPDATE OR DELETE` (fila) y `BEFORE TRUNCATE` (sentencia) lanzan `insufficient_privilege` (`db/audit-events.sql`). Para depurar o archivar hace falta un procedimiento operativo explícito con un rol de base de datos distinto.
- `correlation_id` viene del header `X-Correlation-Id` (el Gateway lo genera si falta o no tiene un formato seguro) y viaja como metadata gRPC `x-correlation-id`.

## Observabilidad

- Métricas: `sanigest.company.operation{operation, outcome}` y `sanigest.company.operation.duration{operation, outcome}`. `outcome` es el código (`OK`, `PERMISSION_DENIED`, `RESOURCE_EXHAUSTED`…). Sin ids ni correos.
- Logs: operación, código y duración en el Gateway y en el servicio; cambios con `companyId`, `membershipId`/`invitationId` y códigos. Los errores inesperados registran solo el tipo de excepción.

## Esquema

| Script | Contenido |
|---|---|
| `db/company-memberships.sql` | `uk_company_memberships_single_owner`, `ck_company_memberships_owner_active`, `ck_company_memberships_dates`, índice `(company_id, status, created_at)` para listar |
| `db/company-invitations.sql` | `ck_company_invitations_resend` (`resend_count >= 0`, `last_sent_at >= created_at`) e índice parcial `(email, expires_at)` de PENDING para `GET /users/me/invitations` |
| `db/audit-events.sql` | triggers de solo inserción y `CHECK` de `outcome`/`action` |
| `db/outbox-events.sql` | `uk_outbox_invitation_delivery` (sustituye a `uk_outbox_invitation_created`) |

Las columnas nuevas (`resend_count`, `last_sent_at`, tabla `audit_events`) las crea Hibernate (`ddl-auto: update`); los scripts son idempotentes. `resend_count` tiene `DEFAULT 0` para las filas existentes y `last_sent_at` nulo se interpreta como la fecha de creación.

## Pruebas

| Prueba | Cubre |
|---|---|
| `CompanyMembershipTest`, `CompanyInvitationResendTest` | Transiciones válidas e inválidas, protección del OWNER, rotación del token |
| `MembershipManagementPolicyTest` | Matriz actor × objetivo, autoadministración, invitaciones |
| `CompanyManagementIntegrationTest` (PostgreSQL) | Flujos completos, auditoría e inmutabilidad, índice de OWNER único, aislamiento por empresa, paginación, reenvío con token rotado y enlace anterior inválido, límites, carreras revocar/aceptar, transferencias concurrentes, transferir vs dar de baja, cambios de rol concurrentes |
| `CompanyManagementGrpcIntegrationTest` | Extremo a extremo por gRPC: JWT, actor desde User Service, códigos, correlación en la auditoría |
| `CompanyManagementGatewayControllersTest` | Forma de las solicitudes, 401 antes del cuerpo, mapeo de respuestas y errores, correlación |
