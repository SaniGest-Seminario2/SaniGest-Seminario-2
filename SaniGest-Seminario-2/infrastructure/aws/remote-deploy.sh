#!/bin/bash
# Despliegue en la EC2. Lo ejecuta GitHub Actions por SSM Run Command (.github/workflows/deploy.yml) desde el
# checkout del commit a desplegar, con la sesión de GHCR ya abierta:
#   remote-deploy.sh <registry> <image-tag> <dominio> <region> <dev|prod>
#
# Secretos: se generan aquí la primera vez y viven solo en /opt/sanigest/state/secrets.env (disco cifrado) y en el
# parámetro SecureString /sanigest/prod/secrets (copia de consulta). No pasan por GitHub ni por Terraform.
# No regenerarlos: las bases de datos ya existentes conservan las contraseñas con que se crearon.
set -euo pipefail
umask 077

REGISTRY=${1:?registry}
IMAGE_TAG=${2:?image tag}
DOMAIN=${3:?dominio}
REGION=${4:?region}
ENVIRONMENT=${5:?ambiente}

[[ "$DOMAIN" =~ ^[a-z0-9.-]+$ ]] || { echo "Dominio invalido" >&2; exit 1; }
[[ "$IMAGE_TAG" =~ ^[A-Za-z0-9._-]+$ ]] || { echo "Tag invalido" >&2; exit 1; }

# Los simuladores (compose.dev.yml) solo existen en dev; un ambiente desconocido no despliega.
case "$ENVIRONMENT" in
  dev) COMPOSE_FILES=compose.yml:compose.prod.yml:compose.dev.yml ;;
  prod) COMPOSE_FILES=compose.yml:compose.prod.yml ;;
  *) echo "Ambiente invalido (dev | prod)" >&2; exit 1 ;;
esac

BACKEND_DIR=$(cd "$(dirname "$0")/../.." && pwd)
STATE_DIR=/opt/sanigest/state
SECRETS=$STATE_DIR/secrets.env
install -d -m 700 "$STATE_DIR"

hex() { openssl rand -hex "$1"; }
SECRETS_CHANGED=false

if [ ! -f "$SECRETS" ]; then
  echo "Generando secretos (primer despliegue)"
  cat > "$SECRETS" <<EOF
KEYCLOAK_ADMIN_USERNAME=admin
KEYCLOAK_ADMIN_PASSWORD=$(hex 16)
KEYCLOAK_DB_PASSWORD=$(hex 16)
COMPANY_DB_PASSWORD=$(hex 16)
USER_DB_PASSWORD=$(hex 16)
CUSTOMER_DB_PASSWORD=$(hex 16)
PURCHASING_DB_PASSWORD=$(hex 16)
CATALOG_DB_PASSWORD=$(hex 16)
NOTIFICATION_DB_PASSWORD=$(hex 16)
INVITATION_ENCRYPTION_KEY=$(openssl rand -base64 32)
GATEWAY_SERVICE_CLIENT_SECRET=$(hex 32)
COMPANY_SERVICE_CLIENT_SECRET=$(hex 32)
CUSTOMER_SERVICE_CLIENT_SECRET=$(hex 32)
PURCHASING_SERVICE_CLIENT_SECRET=$(hex 32)
CATALOG_SERVICE_CLIENT_SECRET=$(hex 32)
MAILPIT_UI_AUTH=admin:$(hex 12)
EOF
  SECRETS_CHANGED=true
fi

# Un servicio incorporado después del primer despliegue: añade solo los secretos que falten, sin tocar los existentes.
ensure_secret() {
  grep -q "^$1=" "$SECRETS" && return 0
  echo "Generando secreto nuevo: $1"
  printf '%s=%s\n' "$1" "$(hex "$2")" >> "$SECRETS"
  SECRETS_CHANGED=true
}
ensure_secret CATALOG_DB_PASSWORD 16
ensure_secret CATALOG_SERVICE_CLIENT_SECRET 32
ensure_secret BILLING_DB_PASSWORD 16
ensure_secret BILLING_SERVICE_CLIENT_SECRET 32
ensure_secret ANALYTICS_DB_PASSWORD 16
ensure_secret ANALYTICS_SERVICE_CLIENT_SECRET 32
ensure_secret ASSISTANT_SERVICE_CLIENT_SECRET 32
ensure_secret USER_SERVICE_CLIENT_SECRET 32

if [ "$SECRETS_CHANGED" = "true" ]; then
  # Copia de consulta. Si falla (permisos, red), el despliegue sigue: el original está en el disco.
  aws ssm put-parameter --region "$REGION" --name /sanigest/prod/secrets --type SecureString --overwrite \
    --value "file://$SECRETS" >/dev/null || echo "AVISO: no se pudo guardar la copia en SSM" >&2
fi

# .env = secretos + valores que dependen del ambiente, el dominio y el commit. Se reescribe en cada despliegue.
# COMPOSE_FILE: cualquier "docker compose" en esta carpeta, también a mano, usa los archivos de este ambiente.
{
  cat "$SECRETS"
  cat <<EOF
COMPOSE_FILE=$COMPOSE_FILES
IMAGE_REGISTRY=$REGISTRY
IMAGE_TAG=$IMAGE_TAG
SANIGEST_DOMAIN=$DOMAIN
KEYCLOAK_PUBLIC_URL=https://auth.$DOMAIN
KEYCLOAK_ISSUER_URI=https://auth.$DOMAIN/realms/sanigest
GATEWAY_CORS_ALLOWED_ORIGINS=https://$DOMAIN
SANIGEST_FRONTEND_BASE_URL=https://$DOMAIN
EOF
} > "$BACKEND_DIR/.env"

cd "$BACKEND_DIR"
docker compose pull --quiet
docker compose up -d --no-build --remove-orphans

# Espera a que el gateway esté listo (implica config, eureka y Keycloak aprovisionado). Hasta 15 minutos.
echo "Esperando al gateway..."
for _ in $(seq 1 90); do
  cid=$(docker compose ps -q gateway-service || true)
  status=$( [ -n "$cid" ] && docker inspect -f '{{.State.Health.Status}}' "$cid" 2>/dev/null || echo starting)
  if [ "$status" = "healthy" ]; then
    echo "Gateway listo"
    docker compose ps --format 'table {{.Service}}\t{{.Status}}'
    docker image prune -f >/dev/null
    exit 0
  fi
  sleep 10
done

echo "El gateway no quedo listo a tiempo" >&2
docker compose ps --format 'table {{.Service}}\t{{.Status}}' >&2
docker compose logs --tail 40 gateway-service keycloak keycloak-provisioner >&2 || true
exit 1
