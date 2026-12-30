#!/usr/bin/env bash
# Looks for known vulnerabilities:  audit.sh <title> osv|pip <folder>
#   osv: the folder contains package-lock.json or SBOM *.cdx.json (OSV-Scanner)
#   pip: the folder contains a pyproject.toml (pip-audit)
# On a pull request it warns without failing; on any other event it fails if it finds any.
set -euo pipefail
# shellcheck source=.github/scripts/log.sh
source "$(dirname "${BASH_SOURCE[0]}")/log.sh"

title=$1 tool=$2 dir=$3
report=$(mktemp)
trap 'rm -f "$report"' EXIT

log_title "Dependencias · $title"
code=0
case "$tool" in
  osv)
    docker run --rm -v "$(realpath "$dir"):/audit:ro" ghcr.io/google/osv-scanner:v2.3.5 \
      scan source -r /audit --format markdown > "$report" || code=$?
    ;;
  pip) pip-audit --progress-spinner off --format markdown "$dir" > "$report" || code=$? ;;
  *) log_error "Herramienta desconocida: $tool"; exit 2 ;;
esac
cat "$report"

# Both tools use 1 for "there are vulnerabilities". pip-audit also uses it when it fails, but then there is no table.
if [ "$code" -eq 0 ]; then
  log_ok "Sin vulnerabilidades conocidas"
  summary "### ✅ $title: sin vulnerabilidades conocidas"
elif [ "$code" -eq 1 ] && grep -q '^|' "$report"; then
  summary "### ⚠️ $title: dependencias con vulnerabilidades conocidas"
  summary ""
  summary "$(cat "$report")"
  if [ "${GITHUB_EVENT_NAME:-}" = pull_request ]; then
    log_warn "$title: hay dependencias con vulnerabilidades conocidas (detalle en el resumen)"
  else
    log_error "$title: hay dependencias con vulnerabilidades conocidas (detalle en el resumen)"
    exit 1
  fi
else
  log_error "$title: la herramienta de análisis falló (código $code)"
  exit 1
fi
