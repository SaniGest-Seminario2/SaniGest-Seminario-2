#!/bin/bash
# Grants or removes access to the platform panel (docs/platform-panel.md): the PLATFORM_ADMIN realm role. It is the
# only way besides the Keycloak console: no company, invitation or SaniGest API can assign it.
#
#   docker compose run --rm --entrypoint /bin/bash -v ./infrastructure/keycloak:/opt/platform:ro \
#     keycloak-provisioner /opt/platform/platform-admin.sh grant person@example.com
#   ... revoke person@example.com      removes the role and closes their sessions
#   ... list                           who has it
#
# grant requires a verified email and two-step verification already set up: if it is missing, the person is asked for
# it at their next login and the role is NOT granted. That way nobody with only the password can register their own
# phone.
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
case "$action" in grant|revoke) [ -n "$email" ] || fail "specify the email";; list) ;; *) fail "usage: grant|revoke <email> | list";; esac

"$KCADM" config credentials --config "$CONFIG" --server "$KEYCLOAK_URL" --realm master \
  --user "${KEYCLOAK_ADMIN_USERNAME:?}" --password "${KEYCLOAK_ADMIN_PASSWORD:?}" >/dev/null 2>&1 \
  || fail "could not authenticate against $KEYCLOAK_URL"

if [ "$action" = list ]; then
  kc get "roles/$ROLE/users" -r "$REALM" --fields email,enabled --format csv --noquotes
  exit 0
fi

user=$(kc get users -r "$REALM" -q "email=$email" -q exact=true --fields id,emailVerified --format csv --noquotes)
[ -n "$user" ] || fail "there is no account with that email"
[ "$(wc -l <<<"$user")" = 1 ] || fail "there is more than one account with that email"
IFS=, read -r id verified <<<"$user"

if [ "$action" = revoke ]; then
  kc remove-roles -r "$REALM" --uid "$id" --rolename "$ROLE"
  # The current access token lasts at most 15 minutes; without a session it is not renewed.
  kc create "users/$id/logout" -r "$REALM" -b '{}' >/dev/null
  echo "Access revoked."
  exit 0
fi

[ "$verified" = true ] || fail "the account does not have a verified email"
if ! kc get "users/$id/credentials" -r "$REALM" --fields type --format csv --noquotes | grep -qx otp; then
  pending=$(kc get "users/$id" -r "$REALM" --fields requiredActions | tr -d ' \r\n' | sed -n 's/.*"requiredActions":\[\([^]]*\)\].*/\1/p')
  case "$pending" in
    *CONFIGURE_TOTP*) ;;
    *) kc update "users/$id" -r "$REALM" -s "requiredActions=[${pending:+$pending,}\"CONFIGURE_TOTP\"]" ;;
  esac
  fail "the account does not have two-step verification. It will be requested at the next login; then run this command again"
fi
kc add-roles -r "$REALM" --uid "$id" --rolename "$ROLE"
echo "Access granted. They must log out and log in again."
