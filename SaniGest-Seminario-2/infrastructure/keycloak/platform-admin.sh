#!/bin/bash
# Da o quita el acceso al panel de plataforma (docs/platform-panel.md): el rol de realm PLATFORM_ADMIN. Es la unica via
# junto con la consola de Keycloak: ninguna empresa, invitacion ni API de SaniGest puede asignarlo.
#
#   docker compose run --rm --entrypoint /bin/bash -v ./infrastructure/keycloak:/opt/platform:ro \
#     keycloak-provisioner /opt/platform/platform-admin.sh grant persona@ejemplo.com
#   ... revoke persona@ejemplo.com     quita el rol y cierra sus sesiones
#   ... list                           quien lo tiene
#
# grant exige correo verificado y la verificacion en dos pasos ya configurada: si falta, se la pide a la persona en su
# proximo inicio de sesion y NO da el rol. Asi nadie con solo la contrasena puede registrar su propio telefono.
set -euo pipefail
umask 077

KCADM=${KCADM:-/opt/keycloak/bin/kcadm.sh}
KEYCLOAK_URL=${KEYCLOAK_URL:-http://keycloak:8080}
REALM=${REALM:-sanigest}
ROLE=PLATFORM_ADMIN
CONFIG=$(mktemp)
trap 'rm -f "$CONFIG"' EXIT

fail() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }
kc() { "$KCADM" "$@" --config "$CONFIG"; }

action=${1:-}; email=${2:-}
case "$action" in grant|revoke) [ -n "$email" ] || fail "indica el correo";; list) ;; *) fail "uso: grant|revoke <correo> | list";; esac

"$KCADM" config credentials --config "$CONFIG" --server "$KEYCLOAK_URL" --realm master \
  --user "${KEYCLOAK_ADMIN_USERNAME:?}" --password "${KEYCLOAK_ADMIN_PASSWORD:?}" >/dev/null 2>&1 \
  || fail "no se pudo autenticar contra $KEYCLOAK_URL"

if [ "$action" = list ]; then
  kc get "roles/$ROLE/users" -r "$REALM" --fields email,enabled --format csv --noquotes
  exit 0
fi

user=$(kc get users -r "$REALM" -q "email=$email" -q exact=true --fields id,emailVerified --format csv --noquotes)
[ -n "$user" ] || fail "no existe ninguna cuenta con ese correo"
[ "$(wc -l <<<"$user")" = 1 ] || fail "hay mas de una cuenta con ese correo"
IFS=, read -r id verified <<<"$user"

if [ "$action" = revoke ]; then
  kc remove-roles -r "$REALM" --uid "$id" --rolename "$ROLE"
  # El access token vigente dura como maximo 15 minutos; sin sesion no se renueva.
  kc create "users/$id/logout" -r "$REALM" -b '{}' >/dev/null
  echo "Acceso retirado."
  exit 0
fi

[ "$verified" = true ] || fail "la cuenta no tiene el correo verificado"
if ! kc get "users/$id/credentials" -r "$REALM" --fields type --format csv --noquotes | grep -qx otp; then
  pending=$(kc get "users/$id" -r "$REALM" --fields requiredActions | tr -d ' \r\n' | sed -n 's/.*"requiredActions":\[\([^]]*\)\].*/\1/p')
  case "$pending" in
    *CONFIGURE_TOTP*) ;;
    *) kc update "users/$id" -r "$REALM" -s "requiredActions=[${pending:+$pending,}\"CONFIGURE_TOTP\"]" ;;
  esac
  fail "la cuenta no tiene verificacion en dos pasos. Se le pedira al iniciar sesion; despues repite este comando"
fi
kc add-roles -r "$REALM" --uid "$id" --rolename "$ROLE"
echo "Acceso concedido. Debe cerrar sesion y volver a entrar."
