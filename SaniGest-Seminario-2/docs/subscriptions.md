# Suscripciones

Cada **empresa** (no cada usuario) tiene una suscripción a SaniGest. Vive en company-service: se crea en la misma
transacción que la empresa y el solo lectura se decide donde ya se deciden los permisos.

## Estados

El estado no se guarda; se calcula de las fechas, así que vence a su hora aunque el proceso de renovación no corra.

| Estado | Cuándo | ¿Puede escribir? |
|---|---|---|
| `TRIAL` | Prueba gratis del plan Pro (30 días) | Sí |
| `ACTIVE` | Periodo pagado vigente | Sí |
| `PAST_DUE` | Venció la prueba o se rechazó la renovación; 5 días de gracia | Sí |
| `READ_ONLY` | Terminó la gracia, o el RNC/cédula ya había usado su prueba | No |
| `CANCELED` | Canceló la renovación y terminó el periodo pagado | No |

En solo lectura quedan los permisos de consulta, `REPORTS_EXPORT` y los de suscripción
(`CompanyRolePermissions.ALLOWED_WHEN_READ_ONLY`). Un permiso nuevo queda bloqueado hasta agregarlo ahí. Los demás
servicios no cambian: reciben la decisión por `CheckPermissions`.

## Reglas

- Una sola prueba por RNC o cédula (`subscription_trials`). Las empresas anteriores reciben la suya al arrancar.
- Pagar antes de que termine la prueba no pierde los días restantes.
- La renovación cobra la tarjeta guardada. Si se rechaza, reintenta una vez al día durante la gracia.
- El cambio de plan se aplica en la próxima renovación. Cancelar conserva el periodo pagado y se puede deshacer.
- Solo el OWNER paga o cambia la renovación (`SUBSCRIPTION_MANAGE`); el ADMIN consulta (`SUBSCRIPTION_READ`).
- SaniGest nunca recibe el número de la tarjeta: guarda el token de la pasarela, la marca y los últimos 4 dígitos.

## API (gateway)

| Método | Ruta | Cuerpo |
|---|---|---|
| GET | `/companies/{id}/subscription` | — |
| POST | `/companies/{id}/subscription/checkouts` | `{"plan": "BASIC"}` |
| POST | `/companies/{id}/subscription/checkouts/{checkoutId}/confirm` | `{"result": "APPROVED"}` |
| PUT | `/companies/{id}/subscription/renewal` | `{"autoRenew": true, "plan": "PRO"}` |

Un pago rechazado responde 200 con `approved: false` y `declineReason`. Confirmar dos veces el mismo pago cobra una vez.
`GET /companies/{id}/permissions/me` incluye `readOnly`.

## Probar en local

`docker compose up` activa la pasarela simulada (`compose.override.yml`). En la app: **Empresa y equipo → Suscripción**.

| Tarjeta simulada | Resultado |
|---|---|
| `APPROVED` | Paga ahora y en cada renovación |
| `DECLINED` | Rechazo por fondos insuficientes |
| `RENEWAL_FAILS` | Paga ahora; la renovación se rechaza |

Para ver el ciclo en minutos, en `.env`:

```env
SUBSCRIPTION_TRIAL_DURATION=10m
SUBSCRIPTION_GRACE_DURATION=3m
SUBSCRIPTION_PERIOD=10m
SUBSCRIPTION_RETRY_INTERVAL=1m
SUBSCRIPTION_CHECK_INTERVAL=30s
```

y `docker compose up -d company-service`. Las duraciones se aplican a las pruebas y pagos nuevos: crea una empresa nueva,
con un RNC que no hayas usado.

## Pasarela

`PaymentGateway` tiene dos operaciones: confirmar el primer pago y cobrar una renovación. Siempre se llama sin transacción
abierta y con una clave de idempotencia. Hoy solo existe `SimulatedPaymentGateway`, que no se crea con el perfil `prod`.

Con `COMPANY_PAYMENT_GATEWAY=none` (el valor por defecto, y el de producción) no se puede pagar y **no se bloquea a nadie**.
Antes de activar una pasarela real hay que decidir qué pasa con las empresas cuya prueba ya venció: quedarían en solo
lectura de inmediato.

## Pendiente

- Pasarela real (Azul) y su página de pago.
- Precios definitivos: los de `config-data/company-service.yml` son provisionales.
- Aplicar los límites de cada plan (usuarios, facturas y asistente): hoy solo se muestran.
- Correos de vencimiento, pago y rechazo.
- Panel de plataforma para los dueños de SaniGest.
