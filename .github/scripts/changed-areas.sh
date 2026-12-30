#!/usr/bin/env bash
# Decides which parts of the CI a pull request needs, based on the files it changes.
# Writes java, analytics, assistant and frontend (true/false) to $GITHUB_OUTPUT.
#
# On a push or a manual run everything runs. On a pull request, HEAD is the merge commit and HEAD^1 the target branch
# (requires checkout with fetch-depth: 2). When in doubt, a backend file turns on the whole backend.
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
      # The assistant tests read the permissions from this document.
      SaniGest-Seminario-2/docs/company-rbac.md) enable assistant ;;
      # A frontend test checks that every error code is translated.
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
