#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 1 || ! "$1" =~ ^[a-zA-Z0-9]+([.-][a-zA-Z0-9]+)*\.[a-zA-Z0-9]+$ ]]; then
    printf '%s\n' 'Usage: bash scripts/setup-aws.sh PUBLIC_IPV4_OR_DNS_NAME' >&2
    exit 1
fi

project_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
env_path="$project_root/.env.aws"
if [[ -e "$env_path" ]]; then
    if grep -Fxq -- "AWS_PUBLIC_HOST=$1" "$env_path"; then
        printf '%s\n' '.env.aws already exists for this public host.'
        exit 0
    fi
    printf '%s\n' '.env.aws already exists for a different public host. See docs/aws.md.' >&2
    exit 1
fi

# Stage credentials in a private file before publishing them to Compose.
umask 077
temp_path="$(mktemp "$env_path.tmp.XXXXXX")"
trap 'rm -f -- "$temp_path"' EXIT
printf 'AWS_PUBLIC_HOST=%s\nARTEMIS_PASSWORD=%s\n' "$1" "$(openssl rand -hex 24)" > "$temp_path"
bash "$project_root/scripts/setup-portal.sh" "$temp_path" > /dev/null
ln -- "$temp_path" "$env_path"
printf '%s\n' 'AWS settings are ready in .env.aws.'
