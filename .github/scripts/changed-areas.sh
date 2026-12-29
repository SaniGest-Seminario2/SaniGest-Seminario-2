#!/usr/bin/env bash
# Decide qué partes del CI hacen falta en un pull request, a partir de los archivos que cambia.
# Escribe java, analytics, assistant y frontend (true/false) en $GITHUB_OUTPUT.
#
# En push o ejecución manual se ejecuta todo. En un pull request, HEAD es el commit de fusión y HEAD^1 la rama destino
# (requiere checkout con fetch-depth: 2). Ante la duda, un archivo del backend activa todo el backend.
set -euo pipefail
# shellcheck source=.github/scripts/log.sh
source "$(dirname "${BASH_SOURCE[0]}")/log.sh"

declare -A run=([java]=false [analytics]=false [assistant]=false [frontend]=false)
enable() { local area; for area in "$@"; do run[$area]=true; done; }
backend() { enable java analytics assistant; }
all()     { backend; enable frontend; }

if [ "${GITHUB_EVENT_NAME:-}" != "pull_request" ]; then
  all
else
  files=$(git -c core.quotepath=off diff --name-only --no-renames HEAD^1 HEAD)
  while IFS= read -r file; do
    case "$file" in
      .github/workflows/ci.yml | .github/actions/* | .github/scripts/*) all ;;
      .gitattributes) backend ;;
      sanigest-frontend-seminario/*) enable frontend ;;
      SaniGest-Seminario-2/services/analytics-service/*) enable analytics ;;
      SaniGest-Seminario-2/services/assistant-service/*) enable assistant ;;
      # Las pruebas del asistente leen los permisos de este documento.
      SaniGest-Seminario-2/docs/company-rbac.md) enable assistant ;;
      # Una prueba del frontend comprueba que cada código de error esté traducido.
      SaniGest-Seminario-2/libraries/http-response/src/main/resources/*) all ;;
      SaniGest-Seminario-2/docs/* | SaniGest-Seminario-2/jmeter/*) ;;
      SaniGest-Seminario-2/infrastructure/* | SaniGest-Seminario-2/compose*.yml) ;;
      SaniGest-Seminario-2/.vscode/* | SaniGest-Seminario-2/.settings/* | SaniGest-Seminario-2/README.md) ;;
      SaniGest-Seminario-2/*) backend ;;
    esac
  done <<< "$files"
fi

log_title "Qué se ejecuta"
summary "### 🧭 Qué se ejecuta"
summary "| Área | |"
summary "|---|---|"
for area in java analytics assistant frontend; do
  if [ "${run[$area]}" = true ]; then
    log_ok "$area"
    summary "| $area | ✅ |"
  else
    log_skip "$area (sin cambios)"
    summary "| $area | ⏭️ sin cambios |"
  fi
  echo "$area=${run[$area]}" >> "${GITHUB_OUTPUT:-/dev/null}"
done
