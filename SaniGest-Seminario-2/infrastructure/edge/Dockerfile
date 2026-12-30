# "edge" image: Caddy (TLS + reverse proxy) with the frontend build.
# Context = monorepo root:  docker build -f SaniGest-Seminario-2/infrastructure/edge/Dockerfile .
# The public URLs are fixed at build time: Vite replaces them as literals.
FROM node:22-alpine AS frontend

WORKDIR /app
COPY sanigest-frontend-seminario/package.json sanigest-frontend-seminario/package-lock.json ./
RUN npm ci

COPY sanigest-frontend-seminario/ ./

ARG VITE_API_URL
ARG VITE_KEYCLOAK_URL
ARG VITE_KEYCLOAK_REALM=sanigest
ARG VITE_KEYCLOAK_CLIENT_ID=sanigest-local
RUN test -n "$VITE_API_URL" && test -n "$VITE_KEYCLOAK_URL" && npm run build

FROM caddy:2-alpine

COPY SaniGest-Seminario-2/infrastructure/edge/Caddyfile /etc/caddy/Caddyfile
COPY --from=frontend /app/dist /srv
