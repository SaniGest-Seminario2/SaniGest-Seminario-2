#!/usr/bin/env bash
# Elige qué imágenes de .github/images.json se construyen y escribe la matriz en $GITHUB_OUTPUT.
#   PUSH=true   → las que se despliegan ("deploy": true).
#   PUSH=false  → comprobación: en un pull request, solo las afectadas; si no, todas.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/../.."
# shellcheck source=.github/scripts/log.sh
source .github/scripts/log.sh

images=$(jq -c . .github/images.json)

if [ "${PUSH:-false}" = true ]; then
  images=$(jq -c 'map(select(.deploy))' <<< "$images")
elif [ "${GITHUB_EVENT_NAME:-}" = pull_request ]; then
  # Solo cuentan los archivos que definen una imagen (los mismos que disparan images.yml).
  changed=$(git -c core.quotepath=off diff --name-only --no-renames HEAD^1 HEAD \
    | grep -E '(Dockerfile|[.]dockerignore|pom[.]xml|pyproject[.]toml)$|^[.]github/(images[.]json|scripts/plan-images[.]sh|workflows/(build-)?images[.]yml)$' || true)
  # Un cambio dentro de la carpeta de una imagen afecta solo a esa imagen; cualquier otro (pom.xml de una librería,
  # .dockerignore común, los propios workflows) puede afectar a todas.
  images=$(jq -c --arg changed "$changed" '
    ($changed | split("\n") | map(select(. != ""))) as $files
    | map(. + {dir: (.dockerfile | sub("/Dockerfile$"; "/"))})
    | . as $all
    | if any($files[]; . as $f | all($all[]; .dir as $d | $f | startswith($d) | not))
      then $all
      else map(select(.dir as $d | any($files[]; startswith($d))))
      end
    | map(del(.dir))' <<< "$images")
fi

log_title "Imágenes a construir"
jq -r '.[].name' <<< "$images" | while IFS= read -r name; do log_ok "$name"; done
echo "matrix=$images" >> "${GITHUB_OUTPUT:-/dev/null}"
