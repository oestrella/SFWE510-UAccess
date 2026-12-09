#!/usr/bin/env bash
set -euo pipefail

# Add local identity settings without replacing existing database credentials
project_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
env_path="${1:-$project_root/.env}"

if ! command -v openssl >/dev/null 2>&1; then
    printf '%s\n' 'OpenSSL is required to generate credentials. Git Bash includes it.' >&2
    exit 1
fi


# Generate a secure random hex secret without printing it to the terminal
new_portal_secret() {
    openssl rand -hex "${1:-24}" | tr '[:lower:]' '[:upper:]'
}


# Choose the same initial values as the PowerShell setup script
default_value() {
    case "$1" in
        COURSE_DB_USER) printf '%s' 'course_app' ;;
        ENROLLMENT_DB_USER) printf '%s' 'enrollment_app' ;;
        IDENTITY_DB_USER) printf '%s' 'identity_app' ;;
        KEYCLOAK_ADMIN_USER) printf '%s' 'project-admin' ;;
        PORTAL_ADMIN_EMAIL) printf '%s' 'admin@uaccess.example.test' ;;
        PORTAL_CLIENT_SECRET) new_portal_secret 32 ;;
        *) new_portal_secret 24 ;;
    esac
}


keys=(
    COURSE_DB_USER
    COURSE_DB_PASSWORD
    ENROLLMENT_DB_USER
    ENROLLMENT_DB_PASSWORD
    IDENTITY_DB_USER
    IDENTITY_DB_PASSWORD
    KEYCLOAK_ADMIN_USER
    KEYCLOAK_ADMIN_PASSWORD
    PORTAL_CLIENT_SECRET
    PORTAL_ADMIN_EMAIL
    PORTAL_ADMIN_PASSWORD
)
seen=()

# Read the example only when there is no local settings file
input_path="$env_path"
if [[ ! -f "$input_path" ]]; then
    input_path="$project_root/.env.example"
fi

# Build a private temporary file so a failure leaves existing settings intact
umask 077
temp_path="$(mktemp "$env_path.tmp.XXXXXX")"
trap 'rm -f -- "$temp_path"' EXIT

first_line=1
while IFS= read -r line || [[ -n "$line" ]]; do
    # Accept Windows line endings and an optional UTF-8 marker on the first line
    line="${line%$'\r'}"
    if [[ "$first_line" == 1 ]]; then
        line="${line#$'\xef\xbb\xbf'}"
        first_line=0
    fi

    for index in "${!keys[@]}"; do
        key="${keys[$index]}"
        if [[ "$line" == "$key="* ]]; then
            seen[$index]=1
            value="${line#*=}"

            # Replace empty or example values, and keep every other value as written
            if [[ -z "${value//[[:space:]]/}" || "$value" == replace-with-* ]]; then
                line="$key=$(default_value "$key")"
            fi
            break
        fi
    done

    printf '%s\n' "$line" >> "$temp_path"
done < "$input_path"

# Add settings that were missing from an older local file
for index in "${!keys[@]}"; do
    if [[ "${seen[$index]:-0}" == 0 ]]; then
        key="${keys[$index]}"
        value="$(default_value "$key")"
        printf '%s=%s\n' "$key" "$value" >> "$temp_path"
    fi
done

# Replace the file only after every setting has been prepared successfully
mv -- "$temp_path" "$env_path"

printf '%s\n' \
    'Portal settings are ready in .env. Existing credentials were preserved.' \
    'Sign in using PORTAL_ADMIN_EMAIL and PORTAL_ADMIN_PASSWORD from that file.' \
    'Portal: http://localhost:8080   Local reset-email inbox: http://localhost:8025'
