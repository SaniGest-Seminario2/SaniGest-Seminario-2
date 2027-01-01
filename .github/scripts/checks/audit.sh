#!/usr/bin/env bash
# Looks for known vulnerabilities:  audit.sh <title> osv|pip <folder>
#   osv: the folder contains package-lock.json or SBOM *.cdx.json (OSV-Scanner)
#   pip: the folder contains a pyproject.toml (pip-audit)
# On a pull request it warns without failing; on any other event it fails if it finds any.
set -euo pipefail
# shellcheck source=.github/scripts/lib/log.sh
source "$(dirname "${BASH_SOURCE[0]}")/../lib/log.sh"

title=$1 tool=$2 dir=$3
report=$(mktemp)
trap 'rm -f "$report"' EXIT

log_title "Dependencies · $title"
code=0
case "$tool" in
  osv)
    docker run --rm -v "$(realpath "$dir"):/audit:ro" ghcr.io/google/osv-scanner:v2.3.5 \
      scan source -r /audit --format markdown > "$report" || code=$?
    ;;
  pip) pip-audit --progress-spinner off --format markdown "$dir" > "$report" || code=$? ;;
  *) log_error "Unknown tool: $tool"; exit 2 ;;
esac
cat "$report"

# Both tools use 1 for "there are vulnerabilities". pip-audit also uses it when it fails, but then there is no table
# (pip-audit's has no border).
if [ "$code" -eq 0 ]; then
  log_ok "No known vulnerabilities"
  summary "### ✅ $title: no known vulnerabilities"
elif [ "$code" -eq 1 ] && grep -q '^--- | ---\|^|' "$report"; then
  summary "### ⚠️ $title: dependencies with known vulnerabilities"
  summary ""
  summary "$(cat "$report")"
  if [ "${GITHUB_EVENT_NAME:-}" = pull_request ]; then
    log_warn "$title: dependencies with known vulnerabilities (details in the summary)"
  else
    log_error "$title: dependencies with known vulnerabilities (details in the summary)"
    exit 1
  fi
else
  log_error "$title: the scanning tool failed (exit code $code)"
  exit 1
fi
