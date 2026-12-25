#!/usr/bin/env bash
# Lanza remote-deploy.sh en la EC2 por SSM Run Command y espera el resultado. Lo ejecuta .github/workflows/deploy.yml.
# Entorno: INSTANCE_ID, REGION, DOMAIN, ENVIRONMENT (dev | prod), GH_TOKEN y las variables GITHUB_* de Actions.
set -euo pipefail
# shellcheck source=.github/scripts/log.sh
source "$(dirname "${BASH_SOURCE[0]}")/../../../.github/scripts/log.sh"

: "${INSTANCE_ID:?INSTANCE_ID}" "${REGION:?REGION}" "${DOMAIN:?DOMAIN}" "${ENVIRONMENT:?ENVIRONMENT}" "${GH_TOKEN:?GH_TOKEN}"

registry="ghcr.io/${GITHUB_REPOSITORY_OWNER,,}"
# Lo escapado (\$) se evalúa en la instancia; el resto, aquí.
script=$(cat <<REMOTE
set -euo pipefail
export HOME=/root
for _ in \$(seq 1 60); do docker compose version >/dev/null 2>&1 && break; sleep 10; done
mkdir -p /opt/sanigest/repo && cd /opt/sanigest/repo
[ -d .git ] || git init -q
git fetch -q --depth 1 "https://x-access-token:${GH_TOKEN}@github.com/${GITHUB_REPOSITORY}.git" "${GITHUB_SHA}"
git checkout -q --force FETCH_HEAD
echo "${GH_TOKEN}" | docker login ghcr.io -u x-access-token --password-stdin >/dev/null
trap 'docker logout ghcr.io >/dev/null' EXIT
bash SaniGest-Seminario-2/infrastructure/aws/remote-deploy.sh "${registry}" "${GITHUB_SHA}" "${DOMAIN}" "${REGION}" "${ENVIRONMENT}"
REMOTE
)

log_title "Desplegando ${GITHUB_SHA::7}"
params=$(jq -n --arg s "$script" '{commands: [$s], executionTimeout: ["2400"]}')
command_id=$(aws ssm send-command --instance-ids "$INSTANCE_ID" --document-name AWS-RunShellScript \
  --comment "SaniGest deploy ${GITHUB_SHA::7}" --parameters "$params" \
  --query 'Command.CommandId' --output text)
log_info "Comando SSM: $command_id"

invocation() {
  aws ssm get-command-invocation --command-id "$command_id" --instance-id "$INSTANCE_ID" --query "$1" --output text
}

status=Pending
for _ in $(seq 1 240); do
  sleep "${POLL_SECONDS:-10}"
  status=$(invocation Status 2>/dev/null || echo Pending)
  case "$status" in Pending | InProgress | Delayed) continue ;; *) break ;; esac
done

echo "::group::Salida de la instancia"
invocation StandardOutputContent
echo "::endgroup::"
echo "::group::Errores de la instancia"
invocation StandardErrorContent
echo "::endgroup::"

if [ "$status" != "Success" ]; then
  log_error "El despliegue terminó con estado $status"
  exit 1
fi
log_ok "Despliegue terminado"
