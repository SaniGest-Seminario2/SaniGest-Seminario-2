#!/usr/bin/env bash
# Descarga imágenes de contenedor antes de usarlas:  pull-images.sh postgres:17 redis:8-alpine ...
#
# Docker Hub rechaza a menudo las descargas anónimas de los runners compartidos (401 "incorrect username or password"
# y 429 en auth.docker.io), y Testcontainers no reintenta: falla todo el reactor. Se descargan antes desde
# mirror.gcr.io (espejo público de Docker Hub, sin límite ni credenciales) y se etiquetan con el nombre original: con
# la imagen ya en el runner, nadie la vuelve a descargar. Docker Hub queda como respaldo.
set -euo pipefail
# shellcheck source=.github/scripts/log.sh
source "$(dirname "${BASH_SOURCE[0]}")/log.sh"

pull() {
  local image="$1" ref="$1" attempt
  # Con registro propio (quay.io/..., ghcr.io/...) no hay espejo.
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
