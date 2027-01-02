#!/usr/bin/env bash
# Decides which parts of the CI a pull request needs, based on the files it changes.
# Writes java, analytics, assistant, document and frontend (true/false) to $GITHUB_OUTPUT.
#
# On a push or a manual run everything runs. On a pull request, HEAD is the merge commit and HEAD^1 the target branch
# (requires checkout with fetch-depth: 2). When in doubt, a backend file turns on the whole backend.
set -euo pipefail
# shellcheck source=.github/scripts/lib/log.sh
source "$(dirname "${BASH_SOURCE[0]}")/../lib/log.sh"

declare -A run=([java]=false [analytics]=false [assistant]=false [document]=false [frontend]=false)
enable() { local area; for area in "$@"; do run[$area]=true; done; }
backend() { enable java analytics assistant document; }
all()     { backend; enable frontend; }

if [ "${GITHUB_EVENT_NAME:-}" != "pull_request" ]; then
  all
else
  files=$(git -c core.quotepath=off diff --name-only --no-renames HEAD^1 HEAD)
  while IFS= read -r file; do
    case "$file" in
      .github/workflows/ci.yml | .github/actions/* | .github/scripts/*) all ;;
      .gitattributes) all ;;
      sanigest-frontend-seminario/*) enable frontend ;;
      # A Java test checks that every error code the Python services return exists.
      SaniGest-Seminario-2/services/analytics-service/app/*) enable analytics java ;;
      SaniGest-Seminario-2/services/assistant-service/app/*) enable assistant java ;;
      SaniGest-Seminario-2/services/document-service/app/*) enable document java ;;
      SaniGest-Seminario-2/services/analytics-service/*) enable analytics ;;
      SaniGest-Seminario-2/services/assistant-service/*) enable assistant ;;
      SaniGest-Seminario-2/services/document-service/*) enable document ;;
      # A frontend test checks that every error code is translated.
      SaniGest-Seminario-2/libraries/http-response/src/main/resources/*) all ;;
      # Another one, that the screens and the services give the movement categories and the CSV columns the same names.
      SaniGest-Seminario-2/services/*/src/main/resources/texts/* | */enums/category/MovementCategory.java) all ;;
      # And another, that every field of the audit log has a name on the screen.
      SaniGest-Seminario-2/services/*/mappers/*AuditSnapshotMapper.java | SaniGest-Seminario-2/services/*/outbox/*AuditOutbox.java) all ;;
      # The frontend generates its types from it.
      SaniGest-Seminario-2/services/gateway-service/openapi.json) all ;;
      SaniGest-Seminario-2/jmeter/*) ;;
      SaniGest-Seminario-2/infrastructure/* | SaniGest-Seminario-2/compose*.yml) ;;
      SaniGest-Seminario-2/.vscode/* | SaniGest-Seminario-2/.settings/* | SaniGest-Seminario-2/README.md) ;;
      SaniGest-Seminario-2/*) backend ;;
    esac
  done <<< "$files"
fi

log_title "What runs"
summary "### 🧭 What runs"
summary "| Area | |"
summary "|---|---|"
for area in java analytics assistant document frontend; do
  if [ "${run[$area]}" = true ]; then
    log_ok "$area"
    summary "| $area | ✅ |"
  else
    log_skip "$area (no changes)"
    summary "| $area | ⏭️ no changes |"
  fi
  echo "$area=${run[$area]}" >> "${GITHUB_OUTPUT:-/dev/null}"
done
