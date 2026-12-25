# Panel de plataforma

Pantallas para los **dueños de SaniGest**, no para las empresas registradas. Solo consulta: empresas, suscripciones,
cobros y consumo. No muestra ventas, clientes ni facturas de ninguna empresa. En la web: `/platform`.

## Acceso

Hacen falta las dos cosas, y las comprueban company-service y billing-service en cada llamada (`PlatformAccess`):

1. El rol de realm `PLATFORM_ADMIN` de Keycloak. Ninguna empresa, invitación ni API de SaniGest puede asignarlo, y no da
   permisos dentro de ninguna empresa.
2. Que la sesión haya pasado por el código de verificación: `amr` contiene `otp` en el access token. Tener el código
   configurado no basta. Vale 10 horas; después, o si se acaba de configurar, la web pide iniciar sesión de nuevo.

Sin el rol, la API responde 403 y la web "Página no encontrada".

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
| `GET /platform/payments?result=APPROVED\|DECLINED&page&size` | Cobros de las suscripciones |
| `GET /platform/accesses?page&size` | Registro de accesos |

`situation`: `TRIAL_ENDING`, `RENEWAL_FAILED` o `CANCELLATION`.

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

`platform_accesses` guarda quién, cuándo, qué y por qué. Abrir una empresa se anota siempre, con su motivo; las pantallas
generales, una vez por persona y hora. Un trigger rechaza modificar, borrar o vaciar la tabla. Si no se puede anotar, no se
muestra nada.

## Pendiente

- Extender la prueba, suspender y reactivar una empresa.
- Entrada de soporte a una empresa, con su permiso, por tiempo limitado y registrada.
