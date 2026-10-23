# UAccess web portal

The portal is a separate Spring Boot + Thymeleaf application on port 8080. Its red/navy masthead, menus, cards, and banners follow the supplied UAccess references. It uses its own U monogram and a local campus illustration. Every portal and sign-in page includes the educational-project label and affiliation disclaimer.

## Start locally

From the repository root in Windows PowerShell 5.1 or PowerShell 7:

```powershell
./scripts/setup-portal.ps1
docker compose build
docker compose up --wait
```

The equivalent setup in Git Bash uses the included OpenSSL command:

```bash
bash scripts/setup-portal.sh
docker compose build
docker compose up --wait
```

The setup script creates `.env` if needed, generates private local credentials, replaces placeholder values, and preserves existing non-placeholder values. Keep `.env` private. The `uaccess-portal-dev` project uses separate volumes from the original `uaccess-phase1-dev` project; existing Phase 1 records are not migrated or deleted.

| Application | Address |
| --- | --- |
| Portal | http://localhost:8080 |
| Keycloak | http://localhost:8090 |
| Local email inbox | http://127.0.0.1:8025 |
| Course API | http://127.0.0.1:8081 |
| Enrollment API | http://127.0.0.1:8082 |
| Config Server | http://127.0.0.1:8071 |

Use **localhost** for sign-in: the OAuth redirects and token issuer use that hostname. Portal and identity ports listen on IPv4 and IPv6 loopback. There are nine containers: four Java applications, three PostgreSQL databases, Keycloak, and Mailpit.

## Student registration and recovery

1. Open the portal and select **Create a Project Account**.
2. Enter a fictitious email, first/last name, and a project password of at least 12 characters. Do not use a University NetID or password.
3. Open the local email inbox and follow the verification link for that address. Mailpit captures messages and does not deliver or relay them externally.
4. Sign in and open Student Center. On the first visit, Enrollment creates a record tied to the verified identity subject; later visits reuse that record.
5. Search **Course Catalog** by code/title and enroll. Use **Add / Drop Classes** to review enrollments and confirm a drop. Archiving a course retains existing enrollments.

For a forgotten password, choose **Forgot Your Password?**, continue to the sign-in page, and select **Forgot Password?**. Enter the project email and use the reset link captured in Mailpit. Reset links expire after ten minutes and cannot be reused. Recovery chooses a new password and never reveals the existing password. Responses do not disclose whether an email has an account.

**Personal Information** displays the student record. **Account & Password** opens Keycloak's account settings. Administrators correct student-record details; account details and student records are separate.

## Administrator access

Sign in with `PORTAL_ADMIN_EMAIL` and `PORTAL_ADMIN_PASSWORD` from `.env`. These are distinct from the Keycloak management credentials, `KEYCLOAK_ADMIN_USER` and `KEYCLOAK_ADMIN_PASSWORD`.

Administrators can create/edit courses, filter active/archived courses, archive/reactivate courses, list/create/edit students, and manage any student's enrollments. From **Manage Students**, open **Enrollments**, then **Find a class** to choose a course for that student.

Self-registration grants only `STUDENT`. Grant `ADMIN` intentionally in the Keycloak administration console in the `uaccess` realm. The portal has no self-promotion form. An administrator-created student record does not create a login account. Registration does not automatically claim an existing record with the same email; conflicts require administrator resolution. This prevents account creation from exposing someone else's enrollment history.

Realm import runs only when the realm does not already exist. Editing the realm JSON or regenerating `.env` does not rewrite an existing realm. Maintain existing users/passwords/client settings through Keycloak's console and retain existing database credentials.

The imported project administrator also receives the `account` client's `manage-account` and `view-profile` roles, which allow **Account & Password** to load and manage that account's own profile and credentials. For an existing realm created before this fix, assign these two client roles to the project administrator in Keycloak's user role mappings; restarting alone does not reimport the realm. Sign out and back in afterward to obtain updated tokens.

## Security and service boundaries

```mermaid
flowchart LR
    Browser -->|Session + CSRF-protected forms| Portal[Thymeleaf portal]
    Browser -->|Sign-in / register / reset| Identity[Keycloak]
    Portal -->|Bearer access token| Course[Course API]
    Portal -->|Bearer access token| Enrollment[Enrollment API]
    Enrollment -->|Same bearer token| Course
    Identity --> Mail[Local Mailpit inbox]
    Identity --> IdentityDB[(Identity PostgreSQL)]
    Course --> CourseDB[(Course PostgreSQL)]
    Enrollment --> EnrollmentDB[(Enrollment PostgreSQL)]
```

Keycloak handles passwords. The portal uses OIDC authorization code flow and keeps access/refresh tokens server-side. Sessions use HttpOnly cookies, session-fixation protection, and CSRF protection. Logout signs out of the portal and Keycloak.

The APIs validate JWT signature, issuer, audience (`uaccess-api`), expiration, and a nonempty subject. Course reads require `STUDENT` or `ADMIN`; course writes and student administration require `ADMIN`. Enrollment operations require `ADMIN` or ownership through the verified identity subject.

`GET /api/v1/me` reads the caller's student record. `POST /api/v1/me` provisions it for an email-verified account. The migration adds a unique `identity_subject` column and leaves existing rows unlinked. Never use email alone to establish ownership. The OAuth clients include Keycloak's `basic` scope so access tokens contain their subject.

Flyway records a checksum for each applied SQL migration, including its comments. Keep applied migration files unchanged, even during comment or formatting updates. V3 retains its original comment to match existing databases; its account-linking behavior is explained above. Put later schema changes in a new migration version.

If an older image reports a V3 checksum mismatch after the migration file has been restored, rebuild the Enrollment service and start again:

```powershell
docker compose build enrollment-service
docker compose up --wait
```

This uses the existing database volumes and preserves saved accounts, students, and enrollments.

The portal calls APIs instead of sharing databases. Enrollment relays the bearer token to Course. If Course is down, enrollment lists show unavailable course details and retain their records; dropping still works. Creating an enrollment fails when Course cannot validate it.

## Postman and Python checks

The Postman collection inherits bearer authentication from `{{accessToken}}`. Obtain an administrator access token with Postman's **OAuth 2.0 / Authorization Code (With PKCE)** flow:

- Authorization URL: `http://localhost:8090/realms/uaccess/protocol/openid-connect/auth`
- Token URL: `http://localhost:8090/realms/uaccess/protocol/openid-connect/token`
- Client ID: `uaccess-postman`; public client, no secret
- Callback: `https://oauth.pstmn.io/v1/callback`
- Scope: `openid profile email roles`; PKCE: `S256`

Set `accessToken` to that access token. Do not commit it. Python smoke/operational checks use the `UACCESS_ACCESS_TOKEN` environment variable. Health probes remain unauthenticated; business APIs return 401 without a token and 403 for insufficient permissions.

```powershell
mvn verify
python scripts/verify_portal.py
```

Maven covers rendered templates, CSRF, roles, ownership, signed JWT validation, and real PostgreSQL integration. Docker is required for Testcontainers. The standard-library Python test exercises real registration, verification email, provisioning, administrator course creation, search/enroll/drop, duplicates, recovery, and rejection of reused reset links. It leaves disposable development records for inspection and never prints passwords/tokens. Its cookie jar matches the documented browser localhost Secure-cookie exception; no server SSL policy is changed.

## Profiles and later phases

Stop development before running `docker compose -f compose.yml -f compose.prod.yml up --wait`, because both profiles use the same ports. This selects the business services' production demonstration profiles and a separate `uaccess-portal-prod` project with separate databases. Initial identity credentials are applied when each profile's identity database is first created.

Both variants are local demonstrations. Public hosting requires HTTPS, secure portal cookies (`PORTAL_SECURE_COOKIE=true`), production Keycloak settings, real SMTP, deployment-specific issuer/redirect URLs, and private service networking. A separate Spring Cloud Gateway, Eureka discovery, load balancing, and stress testing remain later Phase 2 work. JMS, tracing, and cloud deployment remain Phase 3 work.
