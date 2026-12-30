#!/usr/bin/env bash
# Downloads container images before they are used:  pull-images.sh postgres:17 redis:8-alpine ...
#
# Docker Hub often rejects anonymous downloads from shared runners (401 "incorrect username or password" and 429 on
# auth.docker.io), and Testcontainers does not retry: the whole reactor fails. They are downloaded beforehand from
# mirror.gcr.io (public Docker Hub mirror, with no limit or credentials) and tagged with the original name: with the
# image already on the runner, nobody downloads it again. Docker Hub remains as a fallback.
set -euo pipefail
# shellcheck source=.github/scripts/log.sh
source "$(dirname "${BASH_SOURCE[0]}")/log.sh"

pull() {
  local image="$1" ref="$1" attempt
  # With its own registry (quay.io/..., ghcr.io/...) there is no mirror.
  if [[ "${image%%/*}" == *.* && "$image" == */* ]]; then
    ref=""
  elif [[ "$image" != */* ]]; then
    ref="library/$image"
  fi

  for attempt in 1 2 3; do
    if [ -n "$ref" ] && docker pull -q "mirror.gcr.io/$ref" >/dev/null; then
      docker tag "mirror.gcr.io/$ref" "$image"
      log_ok "$image (mirror.gcr.io)"
      return 0
    fi
    if docker pull -q "$image" >/dev/null; then
      log_ok "$image"
      return 0
    fi
    if [ "$attempt" -lt 3 ]; then
      log_info "Reintentando $image (intento $attempt de 3)"
      sleep $((attempt * 15))
    fi
  done
  log_error "No se pudo descargar $image"
  return 1
}

log_title "Imágenes de contenedor"
for image in "$@"; do
  pull "$image"
done
