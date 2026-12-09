"""Render the Keycloak realm template used by the hosted identity image."""
import json
import sys
from pathlib import Path

realm = json.loads(Path("source.json").read_text(encoding="utf-8"))
realm["sslRequired"] = "all"
if "--mailpit" not in sys.argv[1:]:
    realm["smtpServer"] = {
        "host": "${SMTP_HOST}", "port": "${SMTP_PORT}", "from": "${SMTP_FROM}",
        "fromDisplayName": "UAccess Class Project", "ssl": "false", "starttls": "true",
        "auth": "true", "user": "${SMTP_USER}", "password": "${SMTP_PASSWORD}",
    }
portal = next(client for client in realm["clients"] if client["clientId"] == "uaccess-portal")
portal["redirectUris"] = ["${APP_PUBLIC_URL}/login/oauth2/code/keycloak"]
portal["webOrigins"] = ["${APP_PUBLIC_URL}"]
portal["attributes"]["post.logout.redirect.uris"] = "${APP_PUBLIC_URL}/"
Path("uaccess-realm.json").write_text(json.dumps(realm, indent=2) + "\n", encoding="utf-8")
