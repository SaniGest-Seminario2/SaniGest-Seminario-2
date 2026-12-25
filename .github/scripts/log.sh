#!/usr/bin/env bash
# Salida con color para los workflows. Uso: source .github/scripts/log.sh
# GitHub Actions interpreta los códigos ANSI aunque la salida no sea una terminal.

if [ -n "${NO_COLOR:-}" ]; then
  _reset='' _bold='' _dim='' _red='' _green='' _yellow='' _blue='' _cyan=''
else
  _reset=$'\e[0m' _bold=$'\e[1m' _dim=$'\e[90m' _red=$'\e[31m' _green=$'\e[32m'
  _yellow=$'\e[33m' _blue=$'\e[34m' _cyan=$'\e[36m'
fi

log_title() { printf '\n%s%s━━ %s ━━%s\n' "$_bold" "$_cyan" "$*" "$_reset"; }
log_info()  { printf '%sℹ%s  %s\n' "$_blue" "$_reset" "$*"; }
log_ok()    { printf '%s✔  %s%s\n' "$_green" "$*" "$_reset"; }
log_skip()  { printf '%s⏭  %s%s\n' "$_dim" "$*" "$_reset"; }

# Además de verse en el log, aparecen como anotación en el resumen de la ejecución.
log_warn()  { printf '%s⚠  %s%s\n' "$_yellow" "$*" "$_reset"; printf '::warning::%s\n' "$*"; }
log_error() { printf '%s✖  %s%s\n' "$_red" "$*" "$_reset"; printf '::error::%s\n' "$*"; }

# Añade una línea al resumen (pestaña Summary). Fuera de Actions no hace nada.
summary() { printf '%s\n' "$*" >> "${GITHUB_STEP_SUMMARY:-/dev/null}"; }
