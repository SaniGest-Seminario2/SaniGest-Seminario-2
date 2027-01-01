#!/usr/bin/env bash
# Chooses which images from .github/images.json are built and writes the matrix to $GITHUB_OUTPUT.
#   PUSH=true   → the ones that are deployed ("deploy": true).
#   PUSH=false  → check: on a pull request, only the affected ones; otherwise, all of them.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/../../.."
# shellcheck source=.github/scripts/lib/log.sh
source .github/scripts/lib/log.sh

images=$(jq -c . .github/images.json)

if [ "${PUSH:-false}" = true ]; then
  images=$(jq -c 'map(select(.deploy))' <<< "$images")
elif [ "${GITHUB_EVENT_NAME:-}" = pull_request ]; then
  # Only the files that define an image count (the same ones that trigger images.yml).
  changed=$(git -c core.quotepath=off diff --name-only --no-renames HEAD^1 HEAD \
    | grep -E '(Dockerfile|[.]dockerignore|pom[.]xml|pyproject[.]toml)$|^[.]github/(images[.]json|scripts/plan/images[.]sh|workflows/(build-)?images[.]yml)$' || true)
  # A change inside an image's folder affects only that image; any other (a library's pom.xml, the shared
  # .dockerignore, the workflows themselves) may affect all of them.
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

log_title "Images to build"
jq -r '.[].name' <<< "$images" | while IFS= read -r name; do log_ok "$name"; done
echo "matrix=$images" >> "${GITHUB_OUTPUT:-/dev/null}"
