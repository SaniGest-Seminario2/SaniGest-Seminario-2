#!/usr/bin/env bash
# Writes a .env from .env.example for a run that lasts as long as the runner:  write-env.sh <example> <output>
# The secrets the example leaves empty are random. The AI key stays empty: without it the assistant is off.
set -euo pipefail

example=$1 output=$2
while IFS= read -r line || [ -n "$line" ]; do
  case "${line%$'\r'}" in
    INVITATION_ENCRYPTION_KEY=) echo "INVITATION_ENCRYPTION_KEY=$(openssl rand -base64 32)" ;;
    *_CLIENT_SECRET=) echo "${line%$'\r'}$(openssl rand -hex 32)" ;;
    *) echo "${line%$'\r'}" ;;
  esac
done < "$example" > "$output"
