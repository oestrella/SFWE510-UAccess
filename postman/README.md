# UAccess API checks

Start the [local stack](../README.md#run-locally). Import a collection and its environment, then run the collection once in the runner in its saved order. Keep credentials in local values.

| Collection | Environment | Accounts |
| --- | --- | --- |
| [API smoke](UAccess.postman_collection.json) | [Local](UAccess.local.postman_environment.json) | Administrator in `accessToken` |
| [Security and ownership](UAccess.phase2.postman_collection.json) | [Local](UAccess.phase2.local.postman_environment.json) | Administrator and two verified students in the three access token fields |
| [Messaging and tracing](UAccess.phase3.postman_collection.json) | [Local](UAccess.phase3.local.postman_environment.json), [AWS](UAccess.phase3.aws.postman_environment.json), or [Heroku](UAccess.phase3.heroku.postman_environment.json) | Administrator in `adminAccessToken` |

For hosted environments, use the public application HTTPS origin for `portalBase`, `courseBase`, and `enrollmentBase`. On AWS, append `/auth` to that origin for `identityBase`. On Heroku, use the separate identity app's HTTPS origin. The collections can create synthetic records and leave students and archived courses for inspection.

## Get access tokens

In Postman use **OAuth 2.0 → Authorization Code (With PKCE)** with the following settings. For local runs, `identityBase` is `http://localhost:8090`.

| Setting | Value |
| --- | --- |
| Client ID | `uaccess-postman` |
| Client secret | Leave blank |
| Callback | `https://oauth.pstmn.io/v1/callback` |
| Authorization URL | `{identityBase}/realms/uaccess/protocol/openid-connect/auth?prompt=login` |
| Token URL | `{identityBase}/realms/uaccess/protocol/openid-connect/token` |
| Scope and challenge | `openid profile email roles`, S256 |

Copy only the raw access token into the appropriate field. Tokens expire after five minutes. Register students in the portal and verify their email in Mailpit for local tests. The optional `python scripts/prepare_demo.py --refresh-tokens` creates local fixtures and writes a private environment under `tmp/demo-prep`.

The messaging collection verifies the JMS receipt for a real enrollment. Open `/trace/<p3TraceId>` in Jaeger using the collection's stored trace ID. See [load testing](../docs/stress.md) for the concurrent workflow.
