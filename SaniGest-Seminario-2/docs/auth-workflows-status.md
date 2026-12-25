# Estado: autenticación, autorización, invitaciones y membresías

Estado de los flujos de identidad, RBAC, invitaciones y membresías en la rama `feat/workflow_users` (diciembre de 2026). El diseño está en [auth-architecture.md](auth-architecture.md), [service-to-service-auth.md](service-to-service-auth.md), [grpc-tls.md](grpc-tls.md), [company-rbac.md](company-rbac.md), [company-membership-management.md](company-membership-management.md) y [adr/0001-grpc-service-discovery-dns.md](adr/0001-grpc-service-discovery-dns.md).

**El sistema no está listo para producción.** Faltan tres cosas:
- Desplegar gRPC con TLS/mTLS: el código existe y está probado, pero el entorno local sigue en `PLAINTEXT`.
- Desplegar HTTPS para Keycloak y el Gateway.
- Una suite E2E única que recorra los 21 escenarios a través del Gateway. Ver [Escenarios E2E](#escenarios-e2e).

## Observaciones

| Id | Observación | Estado | Evidencia |
|---|---|---|---|
| OBS-SEC-001 | gRPC sin TLS | **Implementada y probada; no desplegada** | `sanigest.grpc.tls` admite `PLAINTEXT`, `TLS` y `MUTUAL_TLS`. El perfil `prod` rechaza `PLAINTEXT`. Hay pruebas con certificados efímeros generados en la propia prueba. El `compose.yml` local sigue en `PLAINTEXT` (ver [grpc-tls.md](grpc-tls.md)). |
| OBS-SEC-002 | Hostname canónico y HTTPS | **Parcial** | `KC_HOSTNAME` fija el emisor y el realm usa `sslRequired: external`. No hay HTTPS en local; es un requisito de despliegue. |
| OBS-SEC-005 | Validación JWT en el Gateway | **Resuelta** | `GatewaySecurityTest`. |
| OBS-SEC-006 | Audiencia específica | **Resuelta y migrada** | El provisionador idempotente (`infrastructure/keycloak/provision-realm.sh`) añadió el mapper `sanigest-api` al realm existente sin recrearlo. |
| OBS-SEC-007 | Configuración stateless | **Resuelta** | Sin cambios en esta entrega. |
| OBS-SEC-008 | Conversión de roles globales | **Revisada, sin cambios** | Ningún endpoint depende de `PLATFORM_ADMIN`. |
| OBS-SEC-009 | Identidad propia entre servicios | **Implementada y verificada en vivo** | Las llamadas usan Client Credentials con un cliente confidencial por servicio. El token de servicio va en `x-service-authorization`; se comprueban `aud`, el scope `sanigest.<svc>.delegated` y la matriz llamador/destino por `azp`. Además se exige el JWT del usuario: cada llamada es delegada. La verificación con grpcurl dentro de Docker está en [service-to-service-auth.md](service-to-service-auth.md). |
| OBS-CONFIG-004 | Issuer dinámico | **Verificada en vivo** | El token se pidió desde el contenedor del Gateway a `http://keycloak:8080` y su `iss` fue `http://localhost:8080/realms/sanigest`, igual a `KEYCLOAK_ISSUER_URI`. |
| OBS-INFRA-006 | Health check de Keycloak | **Verificada en vivo** | Tras recrear el contenedor llega a `healthy` (`/dev/tcp` a `:9000/health/ready`). El provisionador espera a `service_healthy`. |
| OBS-INFRA-007 | Mailpit con versión fija | **Resuelta** | `v1.35.1`. |
| OBS-ARCH-001 | gRPC sin Eureka | **Decidida (ADR 0001)** | Se usa DNS del orquestador; Eureka no se añade a gRPC. Ver [adr/0001-grpc-service-discovery-dns.md](adr/0001-grpc-service-discovery-dns.md). |
| BUG-TEST-004 | Cierre forzado de la JVM en pruebas | **Corregida** | Se localizó con volcados de hilos, sin subir el timeout. En `mvn clean verify` ya no aparece `Surefire is going to kill self fork JVM`. |

## Matriz de cobertura

| Requisito | Implementado | Pruebas |
|---|---|---|
| Sincronización de identidad en el bootstrap: campos gestionados por Keycloak, `iat` obsoleto ignorado, correo único (409), sin reactivar suspendidos | User Service | `UserProvisioningIntegrationTest` (casos con nombre que sustituyen a `shouldPreserveOriginalProfile`), ver [auth-architecture.md](auth-architecture.md#identidad-interna-y-sincronización-con-keycloak) |
| Aceptar una invitación con el correo verificado actual | Company Service, vía `GetCurrentUser` | `AcceptInvitationServiceTest`, `AcceptInvitationGrpcIntegrationTest` |
| Ciclo de vida real con Keycloak: Authorization Code + PKCE, token caducado, rotación y reutilización del refresh token, logout, cuenta deshabilitada, cambio de contraseña, recuperación por correo, correo no verificado | Realm sin Direct Access Grants | `KeycloakAuthLifecycleIntegrationTest` (9/9, Keycloak 26.8.2 + Mailpit en Testcontainers) |
| Client Credentials entre servicios y matriz llamador/destino | Sí | Pruebas de `security` y servicios; verificación en vivo |
| TLS/mTLS en gRPC | Sí, sin desplegar | Pruebas de `grpc-communication` y `security` |
| Autorización distribuida (`CheckPermissions`) | Sí | `CompanyManagementGrpcIntegrationTest` |
| Migración idempotente del realm con dry-run | `keycloak-provisioner` (compose) | Ver tabla siguiente |
| Rechazar una invitación (*decline*) | `POST /invitations/{id}/decline`, idempotente | Integración, gRPC, Gateway y Postman |
| Reincorporación: `REMOVED` (vuelve por invitación) frente a `SUSPENDED` (solo se reactiva) | Sí | `CompanyManagementIntegrationTest` |
| Anular correos obsoletos al revocar, reenviar, aceptar, rechazar o expirar, también con eventos fuera de orden | Evento `company.invitation.closed` v1, tabla `invitation_closures`, supersesión por `expiresAt` | `InvitationObsolescenceIntegrationTest` (18 ejecuciones, incluida la carrera con `markDeliveryStarted` ×10) y `CompanyInvitationDeliveryE2ETest` |
| Garantías de outbox/inbox | Al menos una vez, con deduplicación por `eventId`; no se promete un único correo | [company-outbox.md](company-outbox.md#garantías) |
| Resto de la matriz anterior: JWT, RBAC, OWNER único, BOLA/IDOR, paginación, auditoría y concurrencia | Sin cambios | Sigue pasando en `mvn clean verify` |

### Migración del realm (verificada)

| Escenario | Dry-run | Aplicar | Segunda ejecución | Usuarios |
|---|---|---|---|---|
| Realm existente (volumen persistente) | 6 cambios, ninguno aplicado | 35 | 0 | 2 antes y 2 después |
| Importación limpia (contenedor desechable) | 4 | 31 | 0 | — |
| Rotación de un secreto | — | 1 | 0 | — |
| Secreto corto o con caracteres no permitidos | — | rechazado (exit 1) | — | — |

Al importar limpio aparecía un fallo anterior a esta rama: *Unable to find composite realm role: uma_authorization*. Se corrigió añadiendo `offline_access` y `uma_authorization` a `realm-sanigest.json`.

## Escenarios E2E

Se ejecutaron con imágenes reconstruidas desde el código actual (`-Dsanigest.e2e.notification-image=sanigest-seminario-2-notification-service:latest`).

| # | Escenario | Estado | Evidencia |
|---|---|---|---|
| 1 | Registro, verificación, login y bootstrap | Parcial | El login y la verificación los cubre `KeycloakAuthLifecycleIntegrationTest` con Keycloak real; el bootstrap, `UserProvisioningIntegrationTest`. No se encadenan a través del Gateway. |
| 2 | Empresa y membresía OWNER | Integración | `CompanyManagementIntegrationTest`, Postman |
| 3–4 | Invitación a un usuario nuevo o existente | Integración | Company Service + Postman |
| 5 | Entrega real con Kafka y Mailpit | **E2E real** | `CompanyInvitationDeliveryE2ETest` (`@Order(1)`), `CompanyToNotificationE2ETest` |
| 6 | Aceptación | Integración | `AcceptInvitationGrpcIntegrationTest` |
| 7 | Revocación | **E2E real** | `CompanyInvitationDeliveryE2ETest` (`@Order(2)`): la entrega que llega después del cierre nunca se envía |
| 8 | Reenvío e invalidación del token anterior | Integración | `CompanyInvitationResendTest`, `InvitationObsolescenceIntegrationTest` |
| 9 | Rechazo | Integración + Postman | — |
| 10 | Expiración | Integración | `InvitationObsolescenceIntegrationTest` y Company Service |
| 11–15 | Varias empresas, roles distintos, suspensión y reactivación, remoción y reincorporación, transferencia | Integración | `CompanyManagementIntegrationTest`, `CompanyManagementGrpcIntegrationTest` |
| 16 | Autenticación entre microservicios | **Verificada en vivo** | Tokens de Client Credentials reales y grpcurl contra el stack de Docker |
| 17 | Autorización distribuida | Integración | `CompanyManagementGrpcIntegrationTest` |
| 18 | Rechazo de acceso gRPC directo | **Verificada en vivo** | Llamadas grpcurl que devuelven Unauthenticated o PermissionDenied |
| 19 | Rotación del refresh token | **Keycloak real** | `KeycloakAuthLifecycleIntegrationTest` |
| 20 | Sincronización de identidad | Integración | `UserProvisioningIntegrationTest` |
| 21 | Resiliencia ante dependencias caídas | Integración | Deadline y `UNAVAILABLE` en `CompanyServiceClientTest`, `UserServiceClientTest`, `CurrentUserResolverTest` y Gateway; no se probó con contenedores detenidos |

**Por qué no hay una suite única de 21 escenarios a través del Gateway.** No hay un bloqueo técnico: el login PKCE automatizado (`Browser` + `LocalhostCookies` en `KeycloakAuthLifecycleIntegrationTest`) funciona contra Keycloak real sin Direct Access Grants. Lo que falta es el arnés que levante en Testcontainers el stack completo (Keycloak, provisionador, cinco servicios, tres PostgreSQL, Kafka y Mailpit) y recorra los escenarios en secuencia. Ese arnés no se construyó en esta entrega. Los escenarios marcados como «Integración» están verificados por capas, pero no de extremo a extremo.

## Pendiente

1. Construir la suite E2E por el Gateway reutilizando el `Browser` PKCE de `KeycloakAuthLifecycleIntegrationTest`.
2. Desplegar TLS/mTLS en gRPC y HTTPS en Keycloak y el Gateway; distribuir y rotar los certificados.
3. Endpoints de administración de plataforma (`PLATFORM_ADMIN`), cuando haga falta el primero.

## Suite E2E full-stack (21 escenarios) — 2026-12-15

Resultado: **21/21 PASS** (`SaniGestFullStackE2ETest`, ~160 s). Stack aislado con Testcontainers (red propia, credenciales
efímeras, sin volúmenes de desarrollo): Keycloak + PostgreSQL, config, eureka, gateway, user, company, notification
(cada uno con su PostgreSQL), Kafka y Mailpit. Keycloak se aprovisiona con el mismo `provision-realm.sh` del entorno real.
Logs de los servicios en `services/gateway-service/target/e2e-logs/`.

```bash
mvn -B -ntp install -DskipTests && docker compose build
mvn -B -ntp test -pl services/gateway-service -Dtest=SaniGestFullStackE2ETest -Dsanigest.e2e.images=true
```

Sin `-Dsanigest.e2e.images` la suite se omite (aparece como *skipped*), por eso `mvn verify` no la ejecuta.
En GitHub la ejecuta cada noche el workflow E2E ([ci.md](ci.md)).

Observaciones:
- **Sincronización de identidad con el mismo `iat`**: user-service ignora un token cuyo `iat` (granularidad 1 s) es igual al
  último aplicado. No revierte cambios, pero un cambio en Keycloak seguido de un login en el mismo segundo no se aplica hasta
  el siguiente token. Riesgo residual aceptado; cerrarlo exige consultar Keycloak (Admin API) en el desempate.
- **Correo que deja de estar verificado**: Keycloak no emite tokens a esa cuenta (realm con `verifyEmail`), así que no llega
  a user-service.
- **Reutilización de refresh token**: Keycloak rechaza el token consumido e invalida la sesión.
