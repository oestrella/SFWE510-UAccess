#!/usr/bin/env bash
set -euo pipefail

for key in PORT KC_HOSTNAME KC_DB_URL KC_DB_USERNAME KC_DB_PASSWORD \
    KC_BOOTSTRAP_ADMIN_USERNAME KC_BOOTSTRAP_ADMIN_PASSWORD \
    APP_PUBLIC_URL PORTAL_CLIENT_SECRET PORTAL_ADMIN_EMAIL PORTAL_ADMIN_PASSWORD \
    SMTP_HOST SMTP_PORT SMTP_FROM SMTP_USER SMTP_PASSWORD; do
    if [[ -z "${!key:-}" ]]; then
        echo "Set $key before starting UAccess identity" >&2
        exit 1
    fi
done
if [[ ! "$PORT" =~ ^[0-9]+$ || ! "$KC_HOSTNAME" =~ ^https://[a-zA-Z0-9.-]+$ \
    || ! "$APP_PUBLIC_URL" =~ ^https://[a-zA-Z0-9.-]+$ ]]; then
    echo "Set PORT and use HTTPS origins without paths for the app and identity URLs" >&2
    exit 1
fi
exec /opt/keycloak/bin/kc.sh start --optimized --import-realm --http-enabled=true \
    --http-port="$PORT" --proxy-headers=xforwarded
