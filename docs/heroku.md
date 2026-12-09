# Deploy to Heroku from GitHub

The workflow builds two images from the same Git revision and releases them to separate Cedar apps. The web app runs the gateway and application services. The identity app runs Keycloak. Keep one web dyno for the in-memory portal sessions. [Heroku Container Registry](https://devcenter.heroku.com/articles/container-registry-and-runtime)

## Set up Heroku

Create two Cedar apps in the same region. Set each app's stack to `container` with `heroku stack:set container --app <app-name>`. Provide three PostgreSQL databases, a durable Artemis Core broker over TLS, an authenticated OTLP HTTP receiver with a Jaeger query UI, and SMTP for identity email.

In each app's **Settings → Config Vars**, configure the following. Use complete HTTPS origins without a trailing slash and keep secrets in Config Vars. Heroku supplies `PORT`.

| App | Config Vars |
| --- | --- |
| Web identity | `APP_PUBLIC_URL`, `IDENTITY_PUBLIC_URL`, `PORTAL_CLIENT_SECRET` |
| Web databases | `COURSE_DB_URL`, `COURSE_DB_USER`, `COURSE_DB_PASSWORD`, `ENROLLMENT_DB_URL`, `ENROLLMENT_DB_USER`, `ENROLLMENT_DB_PASSWORD` |
| Web messaging and traces | `ARTEMIS_BROKER_URL`, `ARTEMIS_USER`, `ARTEMIS_PASSWORD`, `TRACING_ENDPOINT` |
| Keycloak | `KC_HOSTNAME`, `APP_PUBLIC_URL`, `PORTAL_CLIENT_SECRET`, `KC_DB_URL`, `KC_DB_USERNAME`, `KC_DB_PASSWORD` |
| Keycloak accounts and email | `KC_BOOTSTRAP_ADMIN_USERNAME`, `KC_BOOTSTRAP_ADMIN_PASSWORD`, `PORTAL_ADMIN_EMAIL`, `PORTAL_ADMIN_PASSWORD`, `SMTP_HOST`, `SMTP_PORT`, `SMTP_FROM`, `SMTP_USER`, `SMTP_PASSWORD` |

Use JDBC URLs with PostgreSQL SSL. Keycloak's `KC_HOSTNAME` matches the web app's `IDENTITY_PUBLIC_URL`. Both apps use the same `APP_PUBLIC_URL` and `PORTAL_CLIENT_SECRET`. The OTLP URL includes `/v1/traces`. Set provider-specific headers through the Spring property `management.opentelemetry.tracing.export.otlp.headers` in `SPRING_APPLICATION_JSON`. Keycloak imports the realm on a fresh database. Update SMTP or callback settings directly in Keycloak for an existing realm.

## Release from GitHub Actions

In **Settings → Secrets and variables → Actions**, add a `HEROKU_API_KEY` repository secret. Add repository variables `HEROKU_EMAIL`, `HEROKU_WEB_APP`, `HEROKU_IDENTITY_APP`, `HEROKU_WEB_URL`, and `HEROKU_IDENTITY_URL`. Enter app names for the app variables and their public HTTPS origins for the URL variables.

Once the workflow is on the default branch, use **Actions → Deploy to Heroku → Run workflow**. The job builds and uploads both images, releases Keycloak, checks its issuer, then releases the web app and checks gateway readiness. [Run a GitHub workflow manually](https://docs.github.com/en/actions/how-tos/manage-workflow-runs/manually-run-a-workflow)

After deployment, verify sign-in, registration, and recovery, then run the [hosted Postman collection](../postman/README.md) and [enrollment load test](stress.md#enrollment-load-jms-and-traces). To roll back application code, redeploy the previous known-good image and keep the additive Flyway tables.
