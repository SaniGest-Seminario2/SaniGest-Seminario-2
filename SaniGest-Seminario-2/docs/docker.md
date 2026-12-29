# Entorno local con Docker

Todo el backend y su infraestructura se levantan con Docker Compose desde [compose.yml](../compose.yml). El frontend se ejecuta aparte con `npm run dev`.

## Requisitos

- Docker Desktop (o Docker Engine) con Docker Compose v2.
- Unos 8 GB de RAM libres para Docker: son 9 servicios Java, 7 PostgreSQL, Kafka y Keycloak.

## Primer arranque

```bash
cd SaniGest-Seminario-2
cp .env.example .env
```

Rellena en `.env` los valores obligatorios (no tienen default; Compose se niega a arrancar si faltan):

| Variable | Cómo generarla |
|---|---|
| `KEYCLOAK_DB_PASSWORD`, `COMPANY_DB_PASSWORD`, `USER_DB_PASSWORD`, `CUSTOMER_DB_PASSWORD`, `PURCHASING_DB_PASSWORD`, `CATALOG_DB_PASSWORD`, `BILLING_DB_PASSWORD`, `NOTIFICATION_DB_PASSWORD` | Cualquier contraseña local |
| `KEYCLOAK_ADMIN_USERNAME`, `KEYCLOAK_ADMIN_PASSWORD` | Credenciales de la consola de Keycloak |
| `INVITATION_ENCRYPTION_KEY` | `openssl rand -base64 32` (no regenerarla si hay invitaciones pendientes) |
| `GATEWAY_SERVICE_CLIENT_SECRET`, `COMPANY_SERVICE_CLIENT_SECRET`, `CUSTOMER_SERVICE_CLIENT_SECRET`, `PURCHASING_SERVICE_CLIENT_SECRET`, `CATALOG_SERVICE_CLIENT_SECRET`, `BILLING_SERVICE_CLIENT_SECRET`, `ANALYTICS_SERVICE_CLIENT_SECRET`, `ASSISTANT_SERVICE_CLIENT_SECRET`, `USER_SERVICE_CLIENT_SECRET` | `openssl rand -hex 32` (mínimo 32 caracteres) |

Después:

```bash
docker compose up -d --build
docker compose ps          # esperar a que los servicios estén "healthy"
```

El primer arranque tarda varios minutos: Maven compila cada servicio dentro de su imagen.

## Contenedores

| Contenedor | Imagen / build | Puerto en el host | Función |
|---|---|---|---|
| `gateway-service` | `services/gateway-service/Dockerfile` | 8082 | API REST pública |
| `config-service` | `services/config-service` | 8081 | Configuración (monta `config-data/` en solo lectura) |
| `eureka-service` | `services/eureka-service` | 8761 | Descubrimiento de servicios |
| `company-service` | `services/company-service/Dockerfile` | — (interno) | Empresas, RBAC, invitaciones, outbox |
| `user-service` | `services/user-service/Dockerfile` | — (interno) | Usuarios |
| `customer-service` | `services/customer-service/Dockerfile` | — (interno) | Clientes |
| `purchasing-service` | `services/purchasing-service/Dockerfile` | — (interno) | Compras: proveedores |
| `catalog-service` | `services/catalog-service/Dockerfile` | — (interno) | Catálogo: productos y servicios |
| `billing-service` | `services/billing-service/Dockerfile` | — (interno) | Facturación: facturas de venta y NCF |
| `notification-service` | `services/notification-service/Dockerfile` | — (interno) | Correos (consumidor Kafka) |
| `company-db`, `user-db`, `customer-db`, `purchasing-db`, `catalog-db`, `billing-db`, `notification-db`, `keycloak-db` | `postgres:17` | — (interno) | Una base de datos por servicio |
| `kafka` | `apache/kafka:4.1.1` (KRaft, sin ZooKeeper) | 9092 | Broker de eventos |
| `kafka-init` | `apache/kafka:4.1.1` | — | Crea el topic `company.invitation.delivery.v1` y termina |
| `keycloak` | `quay.io/keycloak/keycloak:26.8.2` | 8080 | Identidad; importa `infrastructure/keycloak/realm-sanigest.json` |
| `keycloak-provisioner` | `quay.io/keycloak/keycloak:26.8.2` | — | Migra el realm (clientes de servicio, scopes) en cada `up` y termina |
| `mailpit` | `axllent/mailpit` | 8025 | Captura los correos (no salen a Internet) |

Los puertos se publican solo en `127.0.0.1`. Los servicios de negocio no exponen puertos: se usan a través del gateway. Los puertos se pueden cambiar en `.env` (`GATEWAY_PORT`, `KEYCLOAK_PORT`, `MAILPIT_PORT`…).

## Orden de arranque

Compose respeta las dependencias mediante healthchecks (readiness de Actuator):

1. Bases de datos, Kafka, Mailpit.
2. `config-service` y `eureka-service` (obligatorios para los demás).
3. `keycloak` → `keycloak-provisioner`.
4. `user-service`, `company-service`, `customer-service`, `purchasing-service`, `catalog-service`, `billing-service`, `notification-service`.
5. `gateway-service`.

Kafka y Mailpit no bloquean el arranque de los servicios: el outbox y el worker de entrega reintentan cuando estén disponibles.

## Datos de prueba (solo local)

`docker compose up` también carga `compose.override.yml`, que agrega el contenedor `dev-seed`
([infrastructure/dev-seed/seed.py](../infrastructure/dev-seed/seed.py)). Cuando todo está sano, por la API del
gateway (cada servicio aplica sus reglas y analítica se llena por los eventos):

- **Usuarios** (Keycloak, correo verificado, contraseña `SaniGestDemo2026` para todos):

  | Correo | Rol en Suministros Faro Este |
  |---|---|
  | `demo@sanigest.local` | OWNER |
  | `admin@sanigest.local` | ADMIN |
  | `facturador@sanigest.local` | BILLER |
  | `cajero@sanigest.local` | CASHIER |
  | `vendedor@sanigest.local` | SELLER |
  | `compras@sanigest.local` | PURCHASING_MANAGER |
  | `contador@sanigest.local` | ACCOUNTANT |
  | `lector@sanigest.local` | VIEWER |

  `plataforma@sanigest.local` no pertenece a ninguna empresa: abre el [panel de plataforma](platform-panel.md). La
  primera vez, Keycloak le pide configurar la verificación en dos pasos.

  Cada miembro entra por invitación del dueño y la acepta, así que los correos quedan en Mailpit
  (http://localhost:8025).
- **Empresa Suministros Faro Este**: tienda de suministros de oficina con 10 clientes, 13 proveedores, 10 artículos y tres meses completos
  de historia, más el actual. Lo que pasa cada día está en [plan.py](../infrastructure/dev-seed/plan.py) y cuadra entre módulos: se
  compra lo que se vende, a quien lo vende; el efectivo y las tarjetas se depositan; y cada usuario registra lo que le toca.
- **Fiscal**: NCF con sus rangos, comprobantes tradicionales hasta el mes anterior y e-CF (DGII simulada) desde el actual, retenciones a
  proveedores y de clientes, y el pago del IR-17 y del IT-1 del mes anterior.
- **Cobros y pagos**: saldos iniciales, pagos completos y parciales, y un cliente que no paga, para ver cuentas vencidas.
- **Con fecha de hoy**, porque no admiten otra: un turno de caja por día de arranque y, una sola vez, cotizaciones, facturas recurrentes,
  una nota de crédito, una recepción parcial y e-CF recibidos. También se concilia el banco y se cierran los meses hasta hace dos.
- **Todo es ficticio**: los RNC y las cédulas tienen un dígito verificador válido, pero son inventados (empiezan por 199 y 999).

Es idempotente: en los arranques siguientes solo completa lo que falte. La primera vez tarda unos 10–15 minutos porque
respeta el límite de escrituras del gateway; el progreso se ve con `docker compose logs -f dev-seed`. Variables
opcionales en `.env`: `DEV_SEED_ENABLED=false` (no ejecutarlo), `DEV_SEED_EMAIL`, `DEV_SEED_PASSWORD`,
`DEV_SEED_MONTHS` (meses de historia). Producción no lo carga: usa `-f compose.yml -f compose.prod.yml`. El cliente `sanigest-dev-seeder`
(con direct grants) y estos usuarios solo existen en el Keycloak local.

### Rehacer los datos

La semilla no toca la empresa "Comercial Demo" que creaba antes: deja la nueva al lado. Para empezar de cero, `docker compose
down -v` y `docker compose up -d`. Borra **todas** las bases locales, no solo la demo.

## Comandos útiles

```bash
docker compose logs -f gateway-service          # ver logs de un servicio
docker compose up -d --build company-service    # reconstruir un servicio tras cambiar código
docker compose restart notification-service     # reiniciar un servicio
docker compose stop                             # detener sin borrar nada
docker compose down                             # eliminar contenedores (conserva los datos)
docker compose down -v                          # eliminar también los volúmenes (borra las BD)
docker compose run --rm -e DRY_RUN=true keycloak-provisioner   # ver el plan de migración del realm
```

## Datos persistentes

Volúmenes con nombre: `company-db-data`, `user-db-data`, `customer-db-data`, `purchasing-db-data`, `catalog-db-data`, `billing-db-data`, `notification-db-data`, `keycloak-db-data`, `kafka-data`, `mailpit-data`.

Las contraseñas de PostgreSQL se aplican solo al crear el volumen: si cambias una en `.env`, borra el volumen (`docker compose down -v`) o ejecuta `ALTER USER` en la base de datos.

## Problemas frecuentes

- **`Define X en .env`**: falta una variable obligatoria en `.env`.
- **Un servicio queda `unhealthy`**: revisar `docker compose logs <servicio>`; normalmente `config-service` o la BD aún no estaban listas y el servicio se reinicia solo.
- **El login devuelve error de redirect**: el frontend debe correr en `http://localhost:3000`.
- **No llegan correos**: abrir Mailpit en http://localhost:8025 y revisar los logs de `notification-service`.
- **Puerto ocupado**: cambiarlo en `.env` (p. ej. `KEYCLOAK_PORT=8180`) y ajustar las URLs que dependen de él (`KEYCLOAK_ISSUER_URI`, `KEYCLOAK_PUBLIC_URL`, `VITE_KEYCLOAK_URL`).
