#!/usr/bin/env bash
set -euo pipefail

cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.."
exec docker compose --env-file .env.aws -f compose.yml -f compose.prod.yml \
    -f compose.phase3.yml -f compose.aws.yml "$@"
