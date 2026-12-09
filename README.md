# UAccess

UAccess is a course catalog and enrollment system. Students can register, verify their email, search the catalog, and add or drop enrollments. Administrators maintain courses and student records.

NGINX routes requests to the Thymeleaf portal, Keycloak, and the Course and Enrollment APIs. Each API has its own PostgreSQL database. Enrollment validates courses over HTTP and records enrollment events in a transactional outbox for Artemis JMS delivery. OpenTelemetry sends traces to Jaeger.

## Run locally

Use Docker Desktop with Linux containers and Compose v2. From the repository root in PowerShell:

```powershell
./scripts/setup-portal.ps1
docker compose -f compose.yml -f compose.phase3.yml up --build --wait
```

In Git Bash, use `bash scripts/setup-portal.sh` for the first command. Open the [portal](http://localhost:8080), [Mailpit inbox](http://127.0.0.1:8025), or [Jaeger](http://127.0.0.1:16686). Use `localhost` for sign-in. The administrator credentials are `PORTAL_ADMIN_EMAIL` and `PORTAL_ADMIN_PASSWORD` in your local `.env`.

Run the same Compose command with `down` in place of `up --build --wait` to stop the stack and retain data. Add `-f compose.prod.yml` before `-f compose.phase3.yml` to run with production API settings and separate volumes. Stop the development stack first to free the ports.

## Verify

```powershell
./mvnw.cmd verify
python scripts/verify_portal.py
```

Maven uses JDK 21 and Docker for PostgreSQL integration tests. The Python checks require Python 3.10 or later. See [Postman setup](postman/README.md) for authenticated API tests and [load testing](docs/stress.md) for replica discovery, outage recovery, and enrollment traces.

## Documentation

- [Architecture and data ownership](docs/architecture.md)
- [API reference](docs/api.md)
- [Portal and identity](docs/portal.md)
- [Configuration profiles](docs/configuration.md)
- [AWS EC2 deployment](docs/aws.md)
- [Heroku deployment from GitHub](docs/heroku.md)
