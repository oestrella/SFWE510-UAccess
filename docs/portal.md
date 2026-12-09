# Portal and identity

The Thymeleaf portal uses a server-managed OIDC session. Keycloak handles registration, email verification, password reset, and account settings. NGINX routes browser and API traffic. The APIs validate signed bearer tokens and enforce roles and student ownership. See the [architecture](architecture.md) and [local setup](../README.md#run-locally).

## Accounts

Create a student account from the portal, verify the email in Mailpit during local development, and sign in. The first visit provisions a student record tied to the verified Keycloak subject. Existing student records can be linked by an administrator. Email equality alone does not establish ownership.

Use **Forgot Your Password?** to request a one-time reset link. To manage your existing credentials, open **Account & Password**. Self-registration assigns only the `STUDENT` role. Sign in as the administrator with the local `PORTAL_ADMIN_EMAIL` and `PORTAL_ADMIN_PASSWORD` values to maintain courses and students.

Keycloak imports the realm only on initial startup. For an older realm, verify that the portal and Postman clients have the `basic` default client scope and that the administrator has `manage-account` and `view-profile` on the `account` client. Retain database credentials for persistent stacks.

## Postman and Python checks

Follow [Postman setup](../postman/README.md#get-access-tokens) for OAuth tokens and API tests. Use `python scripts/verify_portal.py` to test registration, verification, access control, enrollment, and recovery with temporary records. See [Heroku deployment](heroku.md) for hosted identity configuration.
