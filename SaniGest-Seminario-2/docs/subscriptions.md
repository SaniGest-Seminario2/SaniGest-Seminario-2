# Suscripciones

Cada **empresa** (no cada usuario) tiene una suscripción a SaniGest. Vive en company-service: se crea en la misma
transacción que la empresa y el solo lectura se decide donde ya se deciden los permisos.

## Planes

Criterio: **los dos planes operan el negocio completo**. Pro añade volumen, análisis y automatización, lo que gana valor
cuando el negocio crece. Nunca se cobra por exportar los datos ni por funciones fiscales, y un límite nunca borra ni oculta
algo que ya existe.

| | Básico | Pro |
|---|---|---|
| Precio mensual (provisional) | RD$1,500 | RD$3,500 |
| Usuarios activos, sin contar un contador | 3 | 15 |
| Facturas emitidas al mes | 300 | 2,000 |
| Preguntas al asistente al mes | 30 | 500 |
| Ventas, facturación con NCF, caja, inventario, compras, cobros y pagos | ✓ | ✓ |
| Facturación electrónica | ✓ | ✓ |
| Roles, dashboard, más vendidos y exportar a CSV | ✓ | ✓ |
| Proyección de ventas y alertas (caídas, clientes que dejaron de comprar) | | ✓ |
| Factura por correo al emitirla | | ✓ |
| Recordatorios de cobro por correo, a mano y automáticos | | ✓ |
| [Conciliación bancaria](bank-reconciliation.md) | | ✓ |

La prueba es del plan Pro. Los números están en `SubscriptionPlan` y los precios, en la configuración.

### Qué pasa en cada límite

Responde 429 con el motivo en `data`. Los meses son calendario, en hora dominicana.

| Límite | Cuenta | Al llegar |
|---|---|---|
| Usuarios | Miembros activos; al invitar, también las invitaciones vigentes. No cuentan los suspendidos ni un contador (ACCOUNTANT): el segundo sí | No se puede invitar, aceptar, reactivar ni pasar a otro rol al contador que no contaba. Nadie pierde el acceso, aunque se baje de plan |
| Facturas | Las emitidas en el mes (`invoice_usage`, billing-service). Los borradores no cuentan | No se emite, pero se guarda como borrador. No gasta NCF ni existencias |
| Asistente | Las respondidas (`assistant_usage`, company-service). Una que falla se devuelve | Espera al próximo mes. No responde con la suscripción vencida |

`CheckPermissions` lleva las facturas del plan (`max_invoices_per_month`), así que billing-service no hace otra llamada. La
proyección y las alertas son el permiso `INSIGHTS_READ`: exige el rol y el plan. Sin pasarela no se aplica ningún límite.

### Pasar de Básico a Pro

Es inmediato y cobra solo la diferencia por lo que queda del periodo: a mitad de mes, RD$1,000. La fecha de renovación no
cambia. Bajar a Básico se aplica en la próxima renovación, porque Pro ya está pagado.

## Estados

El estado no se guarda; se calcula de las fechas, así que vence a su hora aunque el proceso de renovación no corra.

| Estado | Cuándo | ¿Puede escribir? |
|---|---|---|
| `TRIAL` | Prueba gratis del plan Pro (30 días) | Sí |
| `ACTIVE` | Periodo pagado vigente | Sí |
| `PAST_DUE` | Venció la prueba o se rechazó la renovación; 5 días de gracia | Sí |
| `READ_ONLY` | Terminó la gracia, o el RNC/cédula ya había usado su prueba | No |
| `CANCELED` | Canceló la renovación y terminó el periodo pagado | No |
| `SUSPENDED` | La suspendió SaniGest ([platform-panel.md](platform-panel.md#suspender-y-reactivar)). No se arregla pagando | No |

En solo lectura quedan los permisos de consulta, `REPORTS_EXPORT`, los de suscripción y los necesarios para dejar válida una
factura ya emitida que la DGII rechazó: `CUSTOMERS_UPDATE` e `INVOICES_RESEND` (`CompanyRolePermissions.ALLOWED_WHEN_READ_ONLY`). Un permiso nuevo queda bloqueado hasta agregarlo ahí. Los demás
servicios no cambian: reciben la decisión por `CheckPermissions`.

## Reglas

- Una sola prueba por RNC o cédula (`subscription_trials`). Las empresas anteriores reciben la suya al arrancar.
- Pagar antes de que termine la prueba no pierde los días restantes.
- La renovación cobra la tarjeta guardada. Si se rechaza, reintenta una vez al día durante la gracia.
- Pagar el Básico durante la prueba aplica sus límites desde ese momento.
- Bajar de plan se aplica en la próxima renovación. Cancelar conserva el periodo pagado y se puede deshacer.
- SaniGest puede dar a una empresa Pro sin costo: no vence ni se cobra ([platform-panel.md](platform-panel.md#pro-sin-costo)).
- SaniGest puede extender una prueba, o suspender y reactivar una empresa, desde el mismo panel.
- Solo el OWNER paga o cambia la renovación (`SUBSCRIPTION_MANAGE`); el ADMIN consulta (`SUBSCRIPTION_READ`).
- SaniGest nunca recibe el número de la tarjeta: guarda el token de la pasarela, la marca y los últimos 4 dígitos.

## Correos

Llegan al correo registrado de la empresa: los vencimientos ocurren sin ningún usuario conectado y company-service no
guarda el correo del propietario. Salen en el idioma de la configuración de la empresa.

| Aviso | Cuándo |
|---|---|
| `TRIAL_ENDING` | 3 días antes de que termine la prueba (`SUBSCRIPTION_REMINDER`) |
| `TRIAL_ENDED` | Terminó la prueba y empezó la gracia |
| `PLAN_ENDING` | 3 días antes de que termine un plan con la renovación cancelada |
| `READ_ONLY` | La empresa quedó en solo lectura |
| `PAYMENT_APPROVED` | Cada cobro aprobado: primer pago, paso a Pro o renovación |
| `RENEWAL_DECLINED` | Primer rechazo de una renovación. Los reintentos diarios no repiten el correo |
| `SUPPORT_REQUEST` | La empresa escribió a SaniGest. Llega a `SUPPORT_EMAIL` y se responde a quien lo escribió (`Reply-To`) |

- Cada aviso de vencimiento sale una vez por periodo (`company_subscriptions.last_notice`, que se borra al pagar).
- No se avisa de un rechazo al pagar en pantalla, ni a una empresa creada sin prueba: ya lo ven en el momento.
- Una empresa que lleva más de un día en solo lectura no recibe el aviso: evita un envío masivo al activar los pagos.
- Sin pasarela no hay avisos de vencimiento, porque nada se bloquea.
- El aviso se guarda en el outbox en la misma transacción que el cobro o el cambio. Contrato
  `company.subscription.notice` v1 (`SubscriptionNoticeEvent`), topic `company.subscription-notifications.v1`
  (`COMPANY_SUBSCRIPTION_NOTIFICATIONS_TOPIC`), clave = companyId. Notification Service usa la plantilla
  `subscription-notice` v1.

## API (gateway)

| Método | Ruta | Cuerpo |
|---|---|---|
| GET | `/companies/{id}/subscription` | — |
| POST | `/companies/{id}/subscription/checkouts` | `{"plan": "BASIC"}` |
| POST | `/companies/{id}/subscription/checkouts/{checkoutId}/confirm` | `{"result": "APPROVED"}` |
| PUT | `/companies/{id}/subscription/renewal` | `{"autoRenew": true, "plan": "PRO"}` |
| POST | `/companies/{id}/subscription/support` | `{"message": "..."}` (10 a 1000 caracteres) |

`support` envía un mensaje a SaniGest. Lo usan el propietario y los administradores, también con la empresa suspendida; uno
cada 10 minutos por empresa (429). Responde 202. En la web, el botón está en el aviso de empresa suspendida.

Un pago rechazado responde 200 con `approved: false` y `declineReason`. Confirmar dos veces el mismo pago cobra una vez.
`GET /companies/{id}/permissions/me` incluye `readOnly`.

`GET .../subscription` incluye el consumo (`activeUsers`, `assistantQuestionsUsed`) y `upgradePrice`: lo que cuesta pasar a
Pro ahora, o `null`. El mismo `POST .../checkouts` con `PRO` abre ese pago (`upgrade: true`). Las facturas del mes están en
`GET /companies/{id}/invoices/usage` (`{"used": 12, "max": 300}`; exige `SALES_READ`).

## Probar en local

`docker compose up` activa la pasarela simulada (`compose.override.yml`). En la app: al registrar una empresa
(**Elige cómo empezar**: prueba gratis o pagar) y, después, en **Empresa y equipo → Suscripción**.

| Tarjeta | Resultado |
|---|---|
| Visa 4242 (`APPROVED`) | Paga ahora y en cada renovación |
| Visa 0002 (`DECLINED`) | Rechazo por fondos insuficientes |
| Mastercard 0341 (`RENEWAL_FAILS`) | Paga ahora; la renovación se rechaza |

Para ver el ciclo en minutos, en `.env`:

```env
SUBSCRIPTION_TRIAL_DURATION=10m
SUBSCRIPTION_GRACE_DURATION=3m
SUBSCRIPTION_PERIOD=10m
SUBSCRIPTION_RETRY_INTERVAL=1m
SUBSCRIPTION_CHECK_INTERVAL=30s
SUBSCRIPTION_REMINDER=3m
```

y `docker compose up -d company-service`. Las duraciones se aplican a las pruebas y pagos nuevos: crea una empresa nueva,
con un RNC que no hayas usado. Los correos se ven en Mailpit (http://localhost:8025).

## Pasarela

`PaymentGateway` tiene dos operaciones: confirmar el primer pago y cobrar una renovación. Siempre se llama sin transacción
abierta y con una clave de idempotencia. Hoy solo existe `SimulatedPaymentGateway`, que no se crea con el perfil `prod`
y solo se activa en local y en dev (`compose.dev.yml`).

Con `COMPANY_PAYMENT_GATEWAY=none` (el valor por defecto, y el de producción) no se puede pagar y **no se bloquea a nadie**, salvo
a quien SaniGest suspenda.
Antes de activar una pasarela real hay que decidir qué pasa con las empresas cuya prueba ya venció: quedarían en solo
lectura de inmediato.

## Pendiente

- Pasarela real (Azul) y su página de pago.
- Precios definitivos: los de `config-data/company-service.yml` son provisionales.
