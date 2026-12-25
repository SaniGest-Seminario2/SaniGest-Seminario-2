#!/usr/bin/env bash
# Comprueba que Docker Compose se interpreta sin errores (local, dev y producción) y que cada servicio que se construye
# está en .github/images.json. Usa los valores de .env.example, así que también detecta variables sin documentar.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/../.."
# shellcheck source=.github/scripts/log.sh
source .github/scripts/log.sh

backend=SaniGest-Seminario-2
env_file=$(mktemp)
trap 'rm -f "$env_file"' EXIT
# Las variables vacías del ejemplo (secretos que genera cada uno) reciben un valor ficticio.
sed -E 's/^([A-Z0-9_]+)=[[:space:]]*$/\1=ci-placeholder/' "$backend/.env.example" > "$env_file"
# Valores que solo existen en producción: los escribe remote-deploy.sh.
cat >> "$env_file" <<'VARS'
IMAGE_REGISTRY=ghcr.io/example
IMAGE_TAG=ci
SANIGEST_DOMAIN=example.test
MAILPIT_UI_AUTH=ci:ci
VARS

compose() { docker compose --project-directory "$backend" --env-file "$env_file" "$@"; }

log_title "Docker Compose"
compose -f "$backend/compose.yml" -f "$backend/compose.override.yml" config --quiet
log_ok "Local (compose.yml + compose.override.yml)"
compose -f "$backend/compose.yml" -f "$backend/compose.prod.yml" config --quiet
log_ok "Producción (compose.yml + compose.prod.yml)"
compose -f "$backend/compose.yml" -f "$backend/compose.prod.yml" -f "$backend/compose.dev.yml" config --quiet
log_ok "Dev (compose.yml + compose.prod.yml + compose.dev.yml)"

# Las variables obligatorias (${X:?...}) sin las que "compose up" fallaría en AWS: remote-deploy.sh debe escribirlas todas.
log_title "Variables del despliegue"
required=$(grep -hoE '[$][{][A-Z0-9_]+:[?]' "$backend"/compose.yml "$backend"/compose.prod.yml "$backend"/compose.dev.yml \
  | tr -d '${:?' | sort -u)
provided=$(sed -nE 's/^(ensure_secret )?([A-Z0-9_]+)[= ].*/\2/p' "$backend/infrastructure/aws/remote-deploy.sh" | sort -u)
absent=$(comm -23 <(echo "$required") <(echo "$provided"))
if [ -n "$absent" ]; then
  log_error "remote-deploy.sh no define: ${absent//$'\n'/, }"
  exit 1
fi
log_ok "remote-deploy.sh define todas las obligatorias"

log_title "Imágenes"
services=$(compose -f "$backend/compose.yml" config --format json \
  | jq -r '.services | to_entries[] | select(.value.build) | .key')
missing=0
while IFS= read -r service; do
  case "$(jq -r --arg s "$service" '.[] | select(.name == $s) | .deploy' .github/images.json)" in
    true) log_ok "$service" ;;
    false) log_warn "$service se construye en local, pero no se despliega (deploy: false en .github/images.json)" ;;
    *)
      log_error "$service tiene build en compose.yml, pero no está en .github/images.json"
      missing=1
      ;;
  esac
done <<< "$services"
exit "$missing"
