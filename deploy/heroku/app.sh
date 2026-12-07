#!/usr/bin/env bash
set -euo pipefail

for key in PORT APP_PUBLIC_URL IDENTITY_PUBLIC_URL PORTAL_CLIENT_SECRET \
    COURSE_DB_URL COURSE_DB_USER COURSE_DB_PASSWORD \
    ENROLLMENT_DB_URL ENROLLMENT_DB_USER ENROLLMENT_DB_PASSWORD \
    ARTEMIS_BROKER_URL ARTEMIS_USER ARTEMIS_PASSWORD TRACING_ENDPOINT; do
    if [[ -z "${!key:-}" ]]; then
        echo "Set $key before starting UAccess" >&2
        exit 1
    fi
done
if [[ ! "$PORT" =~ ^[0-9]+$ || ! "$APP_PUBLIC_URL" =~ ^https://[a-zA-Z0-9.-]+$ \
    || ! "$IDENTITY_PUBLIC_URL" =~ ^https://[a-zA-Z0-9.-]+$ ]]; then
    echo "Set PORT and use HTTPS origins without paths for the app and identity URLs" >&2
    exit 1
fi

export APP_PUBLIC_HOST="${APP_PUBLIC_URL#https://}"
export PORTAL_URL="$APP_PUBLIC_URL"
export IDENTITY_INTERNAL_URL="$IDENTITY_PUBLIC_URL"
export IDENTITY_ISSUER="$IDENTITY_PUBLIC_URL/realms/uaccess"
export IDENTITY_JWK_URL="$IDENTITY_ISSUER/protocol/openid-connect/certs"
export PORTAL_SECURE_COOKIE=true SERVER_FORWARD_HEADERS_STRATEGY=framework
export COURSE_API_URL=http://127.0.0.1:18080 ENROLLMENT_API_URL=http://127.0.0.1:18080
export CONFIG_SERVER_URL=http://127.0.0.1:18071 CONFIG_REPO_LOCATION=file:/app/config-repo/
export SERVER_ADDRESS=127.0.0.1 TRACING_ENABLED=true DEMO_ENABLED=false MESSAGING_ENABLED=true
export SPRING_PROFILES_ACTIVE=prod

envsubst '$PORT $APP_PUBLIC_HOST' < /app/nginx.conf.template > /tmp/nginx.conf
children=()
stop_children() {
    if ((${#children[@]})); then
        kill -TERM "${children[@]}" 2>/dev/null || true
        wait "${children[@]}" 2>/dev/null || true
    fi
}
trap stop_children EXIT
trap 'exit 143' TERM
trap 'exit 130' INT

nginx -c /tmp/nginx.conf -g 'daemon off;' &
children+=("$!")
SPRING_PROFILES_ACTIVE=native SERVER_PORT=18071 java -Xmx192m -jar /app/config-server.jar &
config_pid=$!
children+=("$config_pid")
for ((attempt=0; attempt<60; attempt++)); do
    if curl -fsS --max-time 1 "$CONFIG_SERVER_URL/actuator/health/readiness" >/dev/null 2>&1; then
        break
    fi
    if ! kill -0 "$config_pid" 2>/dev/null || ((attempt == 59)); then
        echo "Config Server did not become ready" >&2
        exit 1
    fi
    sleep 1
done

SERVER_PORT=18081 java -Xmx256m -jar /app/course-service.jar &
children+=("$!")
SERVER_PORT=18082 java -Xmx256m -jar /app/enrollment-service.jar &
children+=("$!")
SERVER_PORT=18083 java -Xmx256m -jar /app/portal.jar &
children+=("$!")

wait -n "${children[@]}" || true
echo "A required UAccess process exited" >&2
exit 1
