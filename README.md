# UAccess by Osvaldo Estrella

A course catalog and enrollment system for SFWE 510 with a Spring Boot + Thymeleaf portal. The interface is inspired by UAccess and clearly identifies itself as an independent class project, unaffiliated with the University of Arizona.

Students can register, verify their email, sign in, search courses, enroll, review/drop enrollments, and reset a forgotten password. Administrators maintain courses and student records and manage enrollments. Keycloak handles passwords; the portal and both APIs enforce roles and student ownership.

## Start locally

Install Docker Desktop with Linux containers and Docker Compose v2. Use Windows PowerShell 5.1 or PowerShell 7 from this directory:

```powershell
./scripts/setup-portal.ps1
docker compose build
docker compose up --wait
```

OR for Git Bash, use the equivalent setup script below. It uses OpenSSL, which is included with Git Bash:

```bash
# Bash
bash scripts/setup-portal.sh
docker compose build
docker compose up --wait
```

Open **[UAccess](http://localhost:8080)**. Use the `localhost` hostname for sign-in. The stack has nine healthy containers.

The setup script generates private local credentials in `.env` and preserves existing non-placeholder values. Do not commit that file. Use `PORTAL_ADMIN_EMAIL` and `PORTAL_ADMIN_PASSWORD` from `.env` for the initial administrator login. Students can choose **Create a Project Account**.

Verification and reset messages appear in the **[local development email inbox](http://127.0.0.1:8025)**. Messages stay local; no external SMTP account is required. See the [portal guide](docs/portal.md) for student, administrator, password-recovery, and Postman workflows.

## Components

| Component | Purpose |
| --- | --- |
| Portal, port 8080 | Thymeleaf pages and a server-managed OIDC session |
| Course Service, port 8081 | Course catalog and its own PostgreSQL database |
| Enrollment Service, port 8082 | Students, identity ownership, enrollments, and its own PostgreSQL database |
| Config Server, port 8071 | External settings with dev/prod profiles |
| Keycloak, port 8090 | Authentication, registration, roles, verification, password recovery, and its own PostgreSQL database |
| Mailpit, port 8025 | Captures development email for local testing |

The Compose project is `uaccess-portal-dev`. It uses new database volumes and preserves the original Phase 1 volumes without migrating or deleting their records. Stop an older stack using the same ports before starting this one.

## Verify

For local Java builds, install JDK 21. The Maven wrapper is included:

```powershell
./mvnw.cmd verify
python scripts/verify_portal.py
```

`verify` includes PostgreSQL integration tests using Testcontainers, so Docker must be available. The optional Python check requires Python 3.10 or newer and uses only its standard library. It tests real registration, verification email, access restrictions, course creation, enroll/drop, password reset, and single-use reset links. It leaves disposable local records for inspection.

The [Postman collection](postman/UAccess.postman_collection.json) now requires an administrator bearer token for its complete workflow. Import the [environment](postman/UAccess.local.postman_environment.json) and follow the [OAuth setup](docs/portal.md#postman-and-python-checks). Existing Python smoke/operations checks read `UACCESS_ACCESS_TOKEN` from the environment.

## Stop, restart, and profiles

```powershell
docker compose down
docker compose up --wait
```

`down` retains volumes and saved accounts. Rebuild after editing Java code or templates. Keep existing `.env` values: persistent databases retain their original credentials.

To try the local production demonstration profile, stop development first:

```powershell
docker compose down
docker compose -f compose.yml -f compose.prod.yml up --wait
```

This selects `prod` for the business services, disables sample records and live refresh, and uses separate `uaccess-portal-prod` volumes. It remains a local demonstration; see the [deployment boundaries](docs/portal.md#profiles-and-later-phases).

## Documentation

- [Portal, security, registration, and password recovery](docs/portal.md)
- [API behavior](docs/api.md)
- [Architecture and data ownership](docs/architecture.md)
- [Configuration profiles and refresh](docs/configuration.md)
