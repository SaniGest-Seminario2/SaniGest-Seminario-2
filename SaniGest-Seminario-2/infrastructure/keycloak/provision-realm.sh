#!/bin/bash
# Idempotent provisioning/migration of the "sanigest" realm (OBS-SEC-009, item 10).
#
# realm-sanigest.json is only imported when the realm does NOT exist. This script brings an already persisted realm
# (or a freshly imported one) to the state the current code requires, without recreating it:
#   - security token settings (15 min access token, refresh token rotation without reuse);
#   - languages of Keycloak's screens and emails: Spanish (default) and English;
#   - public clients sanigest-local and sanigest-postman: PKCE S256, no direct grants, sanigest-api audience mapper
#     (created if missing, with the same definition as the import JSON);
#   - PLATFORM_ADMIN role and amr claim (platform panel);
#   - service client scopes sanigest.user.delegated, sanigest.company.delegated, sanigest.customer.delegated,
#     sanigest.purchasing.delegated, sanigest.catalog.delegated, sanigest.billing.delegated,
#     sanigest.analytics.delegated, sanigest.assistant.delegated and sanigest.document.internal
#     with their audience mapper;
#   - confidential clients per service (client credentials) sanigest-gateway-service, sanigest-company-service,
#     sanigest-customer-service, sanigest-purchasing-service, sanigest-catalog-service, sanigest-billing-service,
#     sanigest-analytics-service and sanigest-assistant-service,
#     sanigest-user-service (this one also with password grant and manage-users, for the password change),
#     with secrets taken ONLY from environment variables and without the USER role on their service account.
#
# Guarantees: it never deletes the realm, users, credentials or clients; it does not touch human users; it prints no
# secrets (they travel to kcadm over stdin, not in arguments); each step compares before writing, so a second run
# changes nothing. DRY_RUN=true only reads and lists the pending changes.
#
# It runs inside the Keycloak image (which has bash, sed, grep and kcadm.sh; no curl, awk or python):
#   docker compose run --rm keycloak-provisioner            # applies
#   docker compose run --rm -e DRY_RUN=true keycloak-provisioner   # only shows the plan
set -euo pipefail
umask 077

KCADM=${KCADM:-/opt/keycloak/bin/kcadm.sh}
KEYCLOAK_URL=${KEYCLOAK_URL:-http://keycloak:8080}
REALM=${REALM:-sanigest}
DRY_RUN=${DRY_RUN:-false}
API_AUDIENCE=${SANIGEST_API_AUDIENCE:-sanigest-api}
USER_SERVICE_AUDIENCE=${USER_SERVICE_AUDIENCE:-sanigest-user-service}
COMPANY_SERVICE_AUDIENCE=${COMPANY_SERVICE_AUDIENCE:-sanigest-company-service}
CUSTOMER_SERVICE_AUDIENCE=${CUSTOMER_SERVICE_AUDIENCE:-sanigest-customer-service}
PURCHASING_SERVICE_AUDIENCE=${PURCHASING_SERVICE_AUDIENCE:-sanigest-purchasing-service}
CATALOG_SERVICE_AUDIENCE=${CATALOG_SERVICE_AUDIENCE:-sanigest-catalog-service}
BILLING_SERVICE_AUDIENCE=${BILLING_SERVICE_AUDIENCE:-sanigest-billing-service}
ANALYTICS_SERVICE_AUDIENCE=${ANALYTICS_SERVICE_AUDIENCE:-sanigest-analytics-service}
ASSISTANT_SERVICE_AUDIENCE=${ASSISTANT_SERVICE_AUDIENCE:-sanigest-assistant-service}
DOCUMENT_SERVICE_AUDIENCE=${DOCUMENT_SERVICE_AUDIENCE:-sanigest-document-service}
GATEWAY_CLIENT_ID=${GATEWAY_SERVICE_CLIENT_ID:-sanigest-gateway-service}
COMPANY_CLIENT_ID=${COMPANY_SERVICE_CLIENT_ID:-sanigest-company-service}
CUSTOMER_CLIENT_ID=${CUSTOMER_SERVICE_CLIENT_ID:-sanigest-customer-service}
PURCHASING_CLIENT_ID=${PURCHASING_SERVICE_CLIENT_ID:-sanigest-purchasing-service}
CATALOG_CLIENT_ID=${CATALOG_SERVICE_CLIENT_ID:-sanigest-catalog-service}
BILLING_CLIENT_ID=${BILLING_SERVICE_CLIENT_ID:-sanigest-billing-service}
ANALYTICS_CLIENT_ID=${ANALYTICS_SERVICE_CLIENT_ID:-sanigest-analytics-service}
ASSISTANT_CLIENT_ID=${ASSISTANT_SERVICE_CLIENT_ID:-sanigest-assistant-service}
USER_CLIENT_ID=${USER_SERVICE_CLIENT_ID:-sanigest-user-service}
USER_SCOPE=sanigest.user.delegated
COMPANY_SCOPE=sanigest.company.delegated
CUSTOMER_SCOPE=sanigest.customer.delegated
PURCHASING_SCOPE=sanigest.purchasing.delegated
CATALOG_SCOPE=sanigest.catalog.delegated
BILLING_SCOPE=sanigest.billing.delegated
ANALYTICS_SCOPE=sanigest.analytics.delegated
ASSISTANT_SCOPE=sanigest.assistant.delegated
# Without "delegated": it receives no user. It calls nobody either, so it has no client of its own.
DOCUMENT_SCOPE=sanigest.document.internal
WAIT_SECONDS=${KEYCLOAK_WAIT_SECONDS:-180}
MIN_SECRET_LENGTH=32

CONFIG=$(mktemp)
WORK=$(mktemp -d)
trap 'rm -rf "$CONFIG" "$WORK"' EXIT
PENDING=0

log() { printf '%s\n' "$*" >&2; }
fail() { log "ERROR: $*"; exit 1; }
kc() { "$KCADM" "$@" --config "$CONFIG"; }

# Records a needed change; in DRY_RUN it does not apply it. Returns 0 if it must be applied.
change() {
  PENDING=$((PENDING + 1))
  if [ "$DRY_RUN" = "true" ]; then
    log "[dry-run] $*"
    return 1
  fi
  log "[apply] $*"
  return 0
}

require_secret() {
  local name=$1 value=${!1:-}
  [ -n "$value" ] || fail "$name is required (define it in .env; it has no default value)"
  [ ${#value} -ge $MIN_SECRET_LENGTH ] || fail "$name must have at least $MIN_SECRET_LENGTH characters"
  case "$value" in *[!A-Za-z0-9._~-]*) fail "$name only allows the characters [A-Za-z0-9._~-]";; esac
}

# Finds a resource's id by the exact value of a field (no regex: compares in bash).
find_id() {
  local path=$1 field=$2 value=$3 id name
  while IFS=, read -r id name; do
    if [ "$name" = "$value" ]; then printf '%s' "$id"; return 0; fi
  done < <(kc get "$path" -r "$REALM" --fields "id,$field" --format csv --noquotes)
  return 0
}

field() { kc get "$1" -r "$REALM" --fields "$2" --format csv --noquotes; }

audience_mapper_json() {
  cat <<JSON
{"name":"$1","protocol":"openid-connect","protocolMapper":"oidc-audience-mapper","consentRequired":false,
 "config":{"included.custom.audience":"$2","id.token.claim":"false","access.token.claim":"true",
 "introspection.token.claim":"true","lightweight.claim":"false"}}
JSON
}

# Ensures an audience mapper on a client or client scope (path = clients/<id> or client-scopes/<id>).
ensure_audience_mapper() {
  local owner=$1 mapper=$2 audience=$3 label=$4 id current
  id=$(find_id "$owner/protocol-mappers/models" name "$mapper")
  if [ -z "$id" ]; then
    if change "$label: create mapper $mapper (aud=$audience)"; then
      audience_mapper_json "$mapper" "$audience" | kc create "$owner/protocol-mappers/models" -r "$REALM" -f - >/dev/null
    fi
    return 0
  fi
  current=$(field "$owner/protocol-mappers/models/$id" 'config(included.custom.audience)')
  current=${current##*,}
  if [ "$current" != "$audience" ]; then
    if change "$label: fix the audience of mapper $mapper"; then
      audience_mapper_json "$mapper" "$audience" | sed "s/^{/{\"id\":\"$id\",/" \
        | kc update "$owner/protocol-mappers/models/$id" -r "$REALM" -f - >/dev/null
    fi
  fi
}

wait_for_keycloak() {
  local deadline=$((SECONDS + WAIT_SECONDS))
  [ -n "${KEYCLOAK_ADMIN_USERNAME:-}" ] && [ -n "${KEYCLOAK_ADMIN_PASSWORD:-}" ] \
    || fail "KEYCLOAK_ADMIN_USERNAME and KEYCLOAK_ADMIN_PASSWORD are required"
  until "$KCADM" config credentials --config "$CONFIG" --server "$KEYCLOAK_URL" --realm master \
      --user "$KEYCLOAK_ADMIN_USERNAME" --password "$KEYCLOAK_ADMIN_PASSWORD" >/dev/null 2>&1; do
    [ $SECONDS -lt $deadline ] || fail "could not authenticate against $KEYCLOAK_URL within ${WAIT_SECONDS}s"
    sleep 3
  done
}

ensure_realm_settings() {
  local values lifespan revoke reuse frontend locales
  values=$(kc get "realms/$REALM" --fields accessTokenLifespan,revokeRefreshToken,refreshTokenMaxReuse --format csv --noquotes)
  IFS=, read -r lifespan revoke reuse <<<"$values"
  if [ "$lifespan" != "900" ] || [ "$revoke" != "true" ] || [ "$reuse" != "0" ]; then
    if change "realm: accessTokenLifespan=900, revokeRefreshToken=true, refreshTokenMaxReuse=0"; then
      kc update "realms/$REALM" -s accessTokenLifespan=900 -s revokeRefreshToken=true -s refreshTokenMaxReuse=0
    fi
  fi
  # The frontend requests the language on every login (ui_locales); without "en" here, Keycloak would ignore it.
  locales=$(kc get "realms/$REALM" --fields internationalizationEnabled,supportedLocales,defaultLocale | tr -d ' \r\n')
  if [[ "$locales" != *'"internationalizationEnabled":true'* || "$locales" != *'"defaultLocale":"es"'* \
    || "$locales" != *'"en"'* ]]; then
    if change "realm: languages es (default) and en"; then
      kc update "realms/$REALM" -s internationalizationEnabled=true -s 'supportedLocales=["es","en"]' -s defaultLocale=es
    fi
  fi
  # The hostname is a server option (KC_HOSTNAME). A frontendUrl on the realm would change the issuer: it only warns.
  frontend=$(kc get "realms/$REALM" --fields 'attributes(frontendUrl)' --format csv --noquotes || true)
  if [ -n "${frontend//,/}" ]; then
    log "WARNING: the realm defines frontendUrl; the issuer may not match KEYCLOAK_ISSUER_URI. Check it by hand."
  fi
}

public_client_json() {
  local client_id=$1 name=$2 redirect=$3 web_origins=$4 logout=$5
  cat <<JSON
{"clientId":"$client_id","name":"$name","enabled":true,"protocol":"openid-connect","publicClient":true,
 "standardFlowEnabled":true,"directAccessGrantsEnabled":false,"implicitFlowEnabled":false,
 "serviceAccountsEnabled":false,"authorizationServicesEnabled":false,"frontchannelLogout":true,
 "redirectUris":["$redirect"],"webOrigins":[$web_origins],
 "attributes":{"pkce.code.challenge.method":"S256","use.refresh.tokens":"true"$logout},
 "defaultClientScopes":["basic","profile","email","roles"]}
JSON
}

ensure_public_client() {
  local client_id=$1 id values pkce direct implicit
  id=$(find_id clients clientId "$client_id")
  if [ -z "$id" ]; then
    if change "client $client_id: create (public, PKCE S256)"; then
      case "$client_id" in
        sanigest-local) public_client_json sanigest-local "SaniGest Local" "http://localhost:3000/" \
          '"http://localhost:3000"' ',"post.logout.redirect.uris":"http://localhost:3000/"' ;;
        *) public_client_json sanigest-postman "SaniGest Postman" "https://oauth.pstmn.io/v1/callback" '' '' ;;
      esac | kc create clients -r "$REALM" -f - >/dev/null
      id=$(find_id clients clientId "$client_id")
    else
      return 0
    fi
  fi
  values=$(kc get "clients/$id" -r "$REALM" \
    --fields 'attributes(pkce.code.challenge.method),directAccessGrantsEnabled,implicitFlowEnabled' --format csv --noquotes)
  IFS=, read -r pkce direct implicit <<<"$values"
  if [ "$pkce" != "S256" ] || [ "$direct" != "false" ] || [ "$implicit" != "false" ]; then
    if change "client $client_id: PKCE S256, no direct grants or implicit flow"; then
      kc update "clients/$id" -r "$REALM" -s 'attributes."pkce.code.challenge.method"=S256' \
        -s directAccessGrantsEnabled=false -s implicitFlowEnabled=false
    fi
  fi
  ensure_audience_mapper "clients/$id" sanigest-api-audience "$API_AUDIENCE" "client $client_id"
}

# Public deployment (docs/deploy-aws.md): PUBLIC_APP_URL (https://domain, no trailing slash) is added to
# sanigest-local's redirect URIs, web origins and post-logout, keeping the localhost ones for development.
ensure_public_app_url() {
  local url=${PUBLIC_APP_URL:-} id current
  [ -n "$url" ] || return 0
  [[ "$url" =~ ^https://[A-Za-z0-9.-]+$ ]] || fail "PUBLIC_APP_URL must be https://<domain> with no path or trailing slash"
  id=$(find_id clients clientId sanigest-local)
  [ -n "$id" ] || return 0
  current=$(kc get "clients/$id" -r "$REALM" --fields redirectUris,webOrigins,attributes)
  if grep -qF "\"$url/\"" <<<"$current" && grep -qF "\"$url\"" <<<"$current" \
    && grep -qF "##$url/" <<<"$current"; then
    return 0
  fi
  if change "client sanigest-local: allow $url"; then
    kc update "clients/$id" -r "$REALM" \
      -s "redirectUris=[\"http://localhost:3000/\",\"$url/\"]" \
      -s "webOrigins=[\"http://localhost:3000\",\"$url\"]" \
      -s "attributes.\"post.logout.redirect.uris\"=http://localhost:3000/##$url/"
  fi
}

# Platform panel (docs/platform-panel.md). The role is only assigned by hand (platform-admin.sh); this ensures that
# it exists and that the access token says whether the session went through the verification code: amr claim with the
# value "otp".
ensure_platform_access() {
  local id executions execution provider config mapper
  if ! kc get roles -r "$REALM" --fields name --format csv --noquotes | grep -qx PLATFORM_ADMIN; then
    if change "role PLATFORM_ADMIN: create"; then
      kc create roles -r "$REALM" -s name=PLATFORM_ADMIN -s 'description=SaniGest global administrator' >/dev/null
    fi
  fi
  executions=$(kc get authentication/flows/browser/executions -r "$REALM" \
    --fields id,providerId,authenticationConfig --format csv --noquotes)
  while IFS=, read -r execution provider config; do
    [ "$provider" = "auth-otp-form" ] && [ -z "$config" ] || continue
    if change "browser flow: the verification code is reported as amr=otp"; then
      # maxAge = ssoSessionMaxLifespan: valid for as long as the session lasts.
      kc create "authentication/executions/$execution/config" -r "$REALM" -f - >/dev/null <<JSON
{"alias":"sanigest-otp-reference","config":{"default.reference.value":"otp","default.reference.maxAge":"36000"}}
JSON
    fi
  done <<<"$executions"
  id=$(find_id clients clientId sanigest-local)
  [ -n "$id" ] || return 0
  mapper=$(find_id "clients/$id/protocol-mappers/models" name sanigest-amr)
  if [ -z "$mapper" ] && change "client sanigest-local: create mapper sanigest-amr"; then
    kc create "clients/$id/protocol-mappers/models" -r "$REALM" -f - >/dev/null <<JSON
{"name":"sanigest-amr","protocol":"openid-connect","protocolMapper":"oidc-amr-mapper","consentRequired":false,
 "config":{"id.token.claim":"false","access.token.claim":"true","introspection.token.claim":"true"}}
JSON
  fi
}

ensure_service_scope() {
  local scope=$1 audience=$2 id include
  id=$(find_id client-scopes name "$scope")
  if [ -z "$id" ]; then
    if change "client scope $scope: create (aud=$audience)"; then
      kc create client-scopes -r "$REALM" -f - >/dev/null <<JSON
{"name":"$scope","description":"Delegated service-to-service calls (aud $audience)","protocol":"openid-connect",
 "attributes":{"include.in.token.scope":"true","display.on.consent.screen":"false"}}
JSON
      id=$(find_id client-scopes name "$scope")
    else
      return 0
    fi
  fi
  include=$(field "client-scopes/$id" 'attributes(include.in.token.scope)')
  if [ "${include##*,}" != "true" ]; then
    if change "client scope $scope: include.in.token.scope=true"; then
      kc update "client-scopes/$id" -r "$REALM" -s 'attributes."include.in.token.scope"=true'
    fi
  fi
  ensure_audience_mapper "client-scopes/$id" "$audience-audience" "$audience" "client scope $scope"
}

# Leaves the client with only the desired default scopes (plus the built-in service_account) and no optional scope:
# the service token carries only the audiences of the services that client may call.
reconcile_scopes() {
  local client_uuid=$1 client_id=$2; shift 2
  local wanted=" $* " sid sname scope_id
  for scope in "$@"; do
    scope_id=$(find_id client-scopes name "$scope")
    [ -n "$scope_id" ] || { [ "$DRY_RUN" = "true" ] && continue; fail "client scope $scope does not exist"; }
    if [ -z "$(find_id "clients/$client_uuid/default-client-scopes" name "$scope")" ]; then
      if change "client $client_id: assign default scope $scope"; then
        kc update "clients/$client_uuid/default-client-scopes/$scope_id" -r "$REALM" -n
      fi
    fi
  done
  while IFS=, read -r sid sname; do
    case "$wanted" in *" $sname "*) continue;; esac
    # service_account is the built-in scope that Keycloak reattaches to every client with a service account
    # (client_id/clientHost claims, no audiences or roles): removing it would only cause changes on every run.
    [ "$sname" = "service_account" ] && continue
    if change "client $client_id: remove default scope $sname"; then
      kc delete "clients/$client_uuid/default-client-scopes/$sid" -r "$REALM"
    fi
  done < <(kc get "clients/$client_uuid/default-client-scopes" -r "$REALM" --fields id,name --format csv --noquotes)
  while IFS=, read -r sid sname; do
    if change "client $client_id: remove optional scope $sname"; then
      kc delete "clients/$client_uuid/optional-client-scopes/$sid" -r "$REALM"
    fi
  done < <(kc get "clients/$client_uuid/optional-client-scopes" -r "$REALM" --fields id,name --format csv --noquotes)
}

# DIRECT_GRANTS=true (sanigest-user-service only) enables the password grant, used to check the current password.
ensure_service_client() {
  local client_id=$1 secret_var=$2; shift 2
  local direct_wanted=${DIRECT_GRANTS:-false}
  local secret=${!secret_var} id values public sa standard direct implicit full current
  id=$(find_id clients clientId "$client_id")
  if [ -z "$id" ]; then
    if change "client $client_id: create (confidential, client credentials only)"; then
      kc create clients -r "$REALM" -f - >/dev/null <<JSON
{"clientId":"$client_id","name":"$client_id (servicio)","enabled":true,"protocol":"openid-connect",
 "publicClient":false,"clientAuthenticatorType":"client-secret","secret":"$secret",
 "serviceAccountsEnabled":true,"standardFlowEnabled":false,"directAccessGrantsEnabled":$direct_wanted,
 "implicitFlowEnabled":false,"frontchannelLogout":false,"fullScopeAllowed":false,
 "attributes":{"use.refresh.tokens":"false","client_credentials.use_refresh_token":"false"}}
JSON
      id=$(find_id clients clientId "$client_id")
    else
      return 0
    fi
  fi
  values=$(kc get "clients/$id" -r "$REALM" --fields \
    publicClient,serviceAccountsEnabled,standardFlowEnabled,directAccessGrantsEnabled,implicitFlowEnabled,fullScopeAllowed \
    --format csv --noquotes)
  IFS=, read -r public sa standard direct implicit full <<<"$values"
  if [ "$public" != "false" ] || [ "$sa" != "true" ] || [ "$standard" != "false" ] || [ "$direct" != "$direct_wanted" ] \
      || [ "$implicit" != "false" ] || [ "$full" != "false" ]; then
    if change "client $client_id: confidential, service account, no browser flows, directAccessGrants=$direct_wanted, fullScopeAllowed=false"; then
      kc update "clients/$id" -r "$REALM" -s publicClient=false -s serviceAccountsEnabled=true \
        -s standardFlowEnabled=false -s directAccessGrantsEnabled="$direct_wanted" -s implicitFlowEnabled=false \
        -s fullScopeAllowed=false
    fi
  fi
  # The secret is compared in memory; it is never written to the output or to process arguments.
  current=$(kc get "clients/$id/client-secret" -r "$REALM" --fields value --format csv --noquotes || true)
  if [ "$current" != "$secret" ]; then
    if change "client $client_id: update secret from $secret_var (value not shown)"; then
      printf '{"secret":"%s"}' "$secret" | kc update "clients/$id" -r "$REALM" -m -f -
    fi
  fi
  unset current
  reconcile_scopes "$id" "$client_id" "$@"
  # The service account is not a SaniGest user: without the USER role inherited from default-roles-<realm>.
  local sa_user="service-account-$client_id"
  if kc get "users" -r "$REALM" -q "username=$sa_user" -q exact=true --fields id --format csv --noquotes | grep -q .; then
    if kc get-roles -r "$REALM" --uusername "$sa_user" --fields name --format csv --noquotes \
        | grep -qx "default-roles-$REALM"; then
      if change "service account $sa_user: remove default-roles-$REALM"; then
        kc remove-roles -r "$REALM" --uusername "$sa_user" --rolename "default-roles-$REALM"
      fi
    fi
  fi
}

# realm-management's manage-users role for the service account and for the client's scope (fullScopeAllowed=false). It
# is the narrowest role that allows reset-password; it gives no access to clients or to the realm configuration.
ensure_manage_users() {
  local client_id=$1 sa_user="service-account-$1" id rm_id role_id
  id=$(find_id clients clientId "$client_id")
  [ -n "$id" ] || return 0
  rm_id=$(find_id clients clientId realm-management)
  if ! kc get-roles -r "$REALM" --uusername "$sa_user" --cclientid realm-management --fields name --format csv \
      --noquotes | grep -qx manage-users; then
    if change "service account $sa_user: assign realm-management/manage-users"; then
      kc add-roles -r "$REALM" --uusername "$sa_user" --cclientid realm-management --rolename manage-users
    fi
  fi
  if [ -z "$(find_id "clients/$id/scope-mappings/clients/$rm_id" name manage-users)" ]; then
    if change "client $client_id: allow realm-management/manage-users in its scope"; then
      role_id=$(field "clients/$rm_id/roles/manage-users" id)
      printf '[{"id":"%s","name":"manage-users"}]' "$role_id" \
        | kc create "clients/$id/scope-mappings/clients/$rm_id" -r "$REALM" -f - >/dev/null
    fi
  fi
}

# User Service: password change (docs/user-profile.md). No scopes from other services. kc-admin-api is Keycloak's
# built-in scope without which the administration API answers 401.
ensure_user_service_client() {
  DIRECT_GRANTS=true ensure_service_client "$USER_CLIENT_ID" USER_SERVICE_CLIENT_SECRET basic kc-admin-api
  ensure_manage_users "$USER_CLIENT_ID"
}

main() {
  case "$DRY_RUN" in true|false) ;; *) fail "DRY_RUN must be true or false";; esac
  require_secret GATEWAY_SERVICE_CLIENT_SECRET
  require_secret COMPANY_SERVICE_CLIENT_SECRET
  require_secret CUSTOMER_SERVICE_CLIENT_SECRET
  require_secret PURCHASING_SERVICE_CLIENT_SECRET
  require_secret CATALOG_SERVICE_CLIENT_SECRET
  require_secret BILLING_SERVICE_CLIENT_SECRET
  require_secret ANALYTICS_SERVICE_CLIENT_SECRET
  require_secret ASSISTANT_SERVICE_CLIENT_SECRET
  require_secret USER_SERVICE_CLIENT_SECRET
  wait_for_keycloak
  kc get "realms/$REALM" --fields realm --format csv --noquotes >/dev/null 2>&1 \
    || fail "realm $REALM does not exist: start Keycloak with --import-realm before provisioning"
  log "Realm $REALM at $KEYCLOAK_URL (dry-run=$DRY_RUN)"

  ensure_realm_settings
  ensure_public_client sanigest-local
  ensure_public_client sanigest-postman
  ensure_public_app_url
  ensure_platform_access
  ensure_service_scope "$USER_SCOPE" "$USER_SERVICE_AUDIENCE"
  ensure_service_scope "$COMPANY_SCOPE" "$COMPANY_SERVICE_AUDIENCE"
  ensure_service_scope "$CUSTOMER_SCOPE" "$CUSTOMER_SERVICE_AUDIENCE"
  ensure_service_scope "$PURCHASING_SCOPE" "$PURCHASING_SERVICE_AUDIENCE"
  ensure_service_scope "$CATALOG_SCOPE" "$CATALOG_SERVICE_AUDIENCE"
  ensure_service_scope "$BILLING_SCOPE" "$BILLING_SERVICE_AUDIENCE"
  ensure_service_scope "$ANALYTICS_SCOPE" "$ANALYTICS_SERVICE_AUDIENCE"
  ensure_service_scope "$ASSISTANT_SCOPE" "$ASSISTANT_SERVICE_AUDIENCE"
  ensure_service_scope "$DOCUMENT_SCOPE" "$DOCUMENT_SERVICE_AUDIENCE"
  ensure_service_client "$GATEWAY_CLIENT_ID" GATEWAY_SERVICE_CLIENT_SECRET basic "$USER_SCOPE" "$COMPANY_SCOPE" \
    "$CUSTOMER_SCOPE" "$PURCHASING_SCOPE" "$CATALOG_SCOPE" "$BILLING_SCOPE" "$ANALYTICS_SCOPE" \
    "$ASSISTANT_SCOPE" "$DOCUMENT_SCOPE"
  ensure_service_client "$COMPANY_CLIENT_ID" COMPANY_SERVICE_CLIENT_SECRET basic "$USER_SCOPE"
  ensure_service_client "$CUSTOMER_CLIENT_ID" CUSTOMER_SERVICE_CLIENT_SECRET basic "$USER_SCOPE" "$COMPANY_SCOPE"
  ensure_service_client "$PURCHASING_CLIENT_ID" PURCHASING_SERVICE_CLIENT_SECRET basic "$USER_SCOPE" "$COMPANY_SCOPE" \
    "$CATALOG_SCOPE"
  ensure_service_client "$CATALOG_CLIENT_ID" CATALOG_SERVICE_CLIENT_SECRET basic "$USER_SCOPE" "$COMPANY_SCOPE" \
    "$PURCHASING_SCOPE"
  ensure_service_client "$BILLING_CLIENT_ID" BILLING_SERVICE_CLIENT_SECRET basic "$USER_SCOPE" "$COMPANY_SCOPE" \
    "$CUSTOMER_SCOPE" "$CATALOG_SCOPE"
  # Analytics Service only checks permissions in Company Service.
  ensure_service_client "$ANALYTICS_CLIENT_ID" ANALYTICS_SERVICE_CLIENT_SECRET basic "$COMPANY_SCOPE"
  # Assistant Service: reads only; each target service's matrix limits the specific methods.
  ensure_service_client "$ASSISTANT_CLIENT_ID" ASSISTANT_SERVICE_CLIENT_SECRET basic "$COMPANY_SCOPE" \
    "$CUSTOMER_SCOPE" "$CATALOG_SCOPE" "$BILLING_SCOPE" "$ANALYTICS_SCOPE"
  ensure_user_service_client

  if [ "$DRY_RUN" = "true" ]; then
    log "Pending changes: $PENDING (none applied)"
  else
    log "Changes applied: $PENDING"
  fi
}

main "$@"
