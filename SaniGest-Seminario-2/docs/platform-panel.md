# Panel de plataforma

Pantallas para los **dueños de SaniGest**, no para las empresas registradas: empresas, suscripciones, cobros y consumo. No muestra ventas, clientes ni facturas de ninguna empresa. En la web: `/platform`.

## Acceso

Hacen falta las dos cosas, y las comprueban company-service y billing-service en cada llamada (`PlatformAccess`):

1. El rol de realm `PLATFORM_ADMIN` de Keycloak. Ninguna empresa, invitación ni API de SaniGest puede asignarlo, y no da
   permisos dentro de ninguna empresa.
2. Que la sesión haya pasado por el código de verificación: `amr` contiene `otp` en el access token. Tener el código
   configurado no basta. Vale 10 horas; después, o si se acaba de configurar, la web pide iniciar sesión de nuevo.

Sin el rol, la API responde 403 y la web "Página no encontrada".

Una cuenta con el rol **no puede registrar empresas** (`CreateCompany` responde `PERMISSION_DENIED`, aunque la sesión no
tenga el código). La cuenta de SaniGest solo administra. Si un dueño tiene además una empresa, la registra con otra cuenta,
como cualquier cliente, y desde el panel le da Pro sin costo.

### Dar y quitar el acceso

Desde `SaniGest-Seminario-2`:

```bash
docker compose run --rm --entrypoint /bin/bash -v ./infrastructure/keycloak:/opt/platform:ro \
  keycloak-provisioner /opt/platform/platform-admin.sh grant persona@ejemplo.com
```

`revoke <correo>` quita el rol y cierra sus sesiones (el token vigente dura como máximo 15 minutos). `list` muestra quién lo
tiene. En Git Bash, anteponer `MSYS_NO_PATHCONV=1`.

`grant` exige correo verificado y verificación en dos pasos ya configurada. Si falta, se la pide a la persona en su próximo
inicio de sesión y no da el rol: hay que repetir el comando. Así nadie que solo sepa la contraseña registra su teléfono.

En local, `dev-seed` crea `plataforma@sanigest.local` con el rol y la petición de configurar el código. Ese atajo es solo
para local.

**Límite conocido:** quien controle el correo de la persona puede restablecer la contraseña y, según el flujo de Keycloak,
también el código. Hay que revisarlo antes de producción.

## API

| Endpoint | Qué devuelve |
|---|---|
| `GET /platform/summary` | Empresas por estado, ingreso, altas y cancelaciones de seis meses, conversión de las pruebas |
| `GET /platform/companies?q&status&plan&situation&page&size` | Empresas con plan, estado, usuarios, consumo del mes y última actividad |
| `POST /platform/companies/{id}/open` `{"reason": "..."}` | Ficha de una empresa y sus últimos cobros. Exige el motivo (5 a 200 caracteres) |
| `PUT /platform/companies/{id}/complimentary` `{"complimentary": true, "reason": "..."}` | Da (`true`) o quita (`false`) Pro sin costo. Devuelve la ficha |
| `PUT /platform/companies/{id}/trial` `{"endsOn": "2027-01-31", "reason": "..."}` | Extiende la prueba hasta el final de ese día. Devuelve la ficha |
| `PUT /platform/companies/{id}/suspension` `{"suspended": true, "reason": "..."}` | Suspende (`true`) o reactiva (`false`) la empresa. Devuelve la ficha |
| `GET /platform/payments?result=APPROVED\|DECLINED&page&size` | Cobros de las suscripciones |
| `GET /platform/accesses?page&size` | Registro de accesos |

`situation`: `TRIAL_ENDING`, `RENEWAL_FAILED`, `CANCELLATION` o `COMPLIMENTARY`.

## Pro sin costo

Excepción por empresa, pensada para las de los propios dueños (`company_subscriptions.complimentary`). Se da y se quita desde
la ficha, con motivo, y queda en el registro.

- Mientras dure: plan Pro con sus límites, siempre activa, sin cobros, sin avisos de vencimiento y sin opciones de pago.
- Al darla se cancelan los próximos cobros. Lo ya pagado no se devuelve.
- Al quitarla vuelve a lo que le quedaba de prueba o de periodo pagado, sin renovación automática. Si ya no le queda nada,
  tiene los días de gracia para pagar antes de quedar en solo lectura.
- Cuenta como activa, pero no en el ingreso esperado ni en las pruebas que terminan pagando.

## Extender la prueba

Para empresas sin plan pagado, también si la prueba ya venció. Se elige la nueva fecha de fin: posterior a la actual y a no más
de 90 días de hoy. No se puede con Pro sin costo ni con la empresa suspendida (409).

## Suspender y reactivar

`company_subscriptions.suspended`. No borra nada.

- Mientras dure: la empresa queda en solo lectura (puede consultar y exportar), no se le cobra, no puede pagar y no recibe
  avisos de vencimiento. Vale aunque no haya pasarela de pago y aunque tenga Pro sin costo.
- La prueba o el periodo pagado siguen corriendo. No se devuelve lo pagado.
- Al reactivarla vuelve a lo que le quedaba, con su renovación automática como estaba. Si ya terminó, no se cobra nada: tiene
  los días de gracia para pagar.
- El propietario y los administradores ven el motivo que se escribió al suspender; el resto del equipo, solo que la empresa
  está en solo lectura. El motivo de reactivar es interno. No se le envía ningún correo.
- Desde ese aviso pueden escribir a SaniGest. El mensaje llega a `SUPPORT_EMAIL` (en local, a Mailpit) con un enlace a esta
  ficha, y al responder el correo se contesta a quien escribió.

## Qué significa cada dato

- **Ingreso mensual esperado**: precio del plan que se cobrará a cada empresa que paga y tiene la renovación activa.
- **Cobrado**: pagos aprobados en el mes, hora de Santo Domingo.
- **Cancelación**: desactivar la renovación automática.
- **Pruebas que terminan pagando**: de las pruebas que vencieron o pagaron antes, cuántas tienen un pago aprobado.
- **Pruebas por vencer**: terminan en los próximos 7 días.
- **Renovaciones fallidas**: tarjeta rechazada y todavía sin pagar.
- **Última actividad**: último uso de la empresa por alguno de sus usuarios, con hasta 10 minutos de margen
  (`company_activity`). Se cuenta desde que existe el panel; antes aparece "Sin actividad registrada".
- **Facturas del mes**: solo la cantidad, que da billing-service. Si no responde, el panel muestra el resto y "No disponible".

## Registro de accesos

`platform_accesses` guarda quién, cuándo, qué y por qué. Abrir una empresa y cualquier cambio sobre ella
se anotan siempre, con su motivo; las pantallas generales, una vez por persona y hora. Un trigger rechaza modificar, borrar o vaciar la tabla. Si no se puede anotar, no se
muestra nada.

## Pendiente

- Entrada de soporte a una empresa, con su permiso, por tiempo limitado y registrada.
