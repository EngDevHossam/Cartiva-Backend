#!/bin/sh
set -eu
cd "$(dirname "$0")"
if [ ! -e .env ]; then
  umask 077
  printf 'DB_PASSWORD=%s\nJWT_SECRET=%s\n' "$(openssl rand -hex 24)" "$(openssl rand -hex 32)" >.env
fi
docker compose up --build -d
