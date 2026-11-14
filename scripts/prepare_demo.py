#!/usr/bin/env python3
"""Prepare verified local demo students and a course, or refresh their Postman tokens

Credentials and optional tokens stay in the Git-ignored tmp/demo-prep directory
"""
import argparse
import base64
import datetime
import hashlib
import http.cookiejar
import json
from pathlib import Path
import secrets
import urllib.error
import urllib.parse
import urllib.request

import verify_portal as portal

ROOT = Path(__file__).resolve().parents[1]
PRIVATE = ROOT / "tmp" / "demo-prep"
ACCOUNTS = PRIVATE / "accounts.local.json"
CALLBACK = "https://oauth.pstmn.io/v1/callback"
COURSE = "http://localhost:8081/api/v1/courses"
ENROLLMENT = "http://localhost:8082/api/v1"


# Keep the OAuth code on this computer instead of visiting Postman's callback site
class StopAtCallback(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, request, file, code, message, headers, newurl):
        if newurl.startswith(CALLBACK):
            return None
        return super().redirect_request(request, file, code, message, headers, newurl)


# Save progress so a repeat run can reuse these demo accounts
def save(data):
    PRIVATE.mkdir(parents=True, exist_ok=True)
    ACCOUNTS.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")


# Read the administrator credentials without putting them in output or source control
def settings():
    values = {}
    for line in (ROOT / ".env").read_text(encoding="utf-8-sig").splitlines():
        if line and not line.startswith("#") and "=" in line:
            key, value = line.split("=", 1)
            values[key] = value.strip().strip("\"'")
    return values


# Use the same PKCE sign-in flow as Postman and keep its access token in memory
def access_token(email, password):
    session = portal.Session()
    jar = http.cookiejar.CookieJar(policy=portal.BrowserLocalhostCookies())
    session.client = urllib.request.build_opener(StopAtCallback(), urllib.request.HTTPCookieProcessor(jar))
    return token_from_session(session, email, password)


# Complete one fresh authorization request and exchange its code locally
def token_from_session(session, email, password):
    verifier = secrets.token_urlsafe(48)
    challenge = base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest()).decode().rstrip("=")
    state = secrets.token_urlsafe(24)
    query = {"client_id": "uaccess-postman", "redirect_uri": CALLBACK, "response_type": "code",
             "scope": "openid profile email roles", "code_challenge_method": "S256",
             "code_challenge": challenge, "state": state, "prompt": "login"}
    status, _, source = session.request(portal.IDENTITY + "/realms/uaccess/protocol/openid-connect/auth?" + urllib.parse.urlencode(query))
    if status != 200 or "kc-form-login" not in source:
        raise RuntimeError("Keycloak did not offer a fresh sign-in")
    form = portal.Page(source).form("kc-form-login")
    values = dict(form["values"], username=email, password=password)
    request = urllib.request.Request(form["action"], data=urllib.parse.urlencode(values).encode())
    try:
        response = session.client.open(request, timeout=20)
    except urllib.error.HTTPError as error:
        response = error
    with response:
        location = response.headers.get("Location", "")
        if response.status != 302 or not location.startswith(CALLBACK):
            raise RuntimeError("Demo sign-in failed or the account still needs verification")
    result = urllib.parse.parse_qs(urllib.parse.urlsplit(location).query)
    if result.get("state") != [state] or not result.get("code"):
        raise RuntimeError("OAuth state or authorization code did not match")
    values = {"grant_type": "authorization_code", "client_id": "uaccess-postman", "redirect_uri": CALLBACK,
              "code": result["code"][0], "code_verifier": verifier}
    request = urllib.request.Request(portal.IDENTITY + "/realms/uaccess/protocol/openid-connect/token",
                                     data=urllib.parse.urlencode(values).encode())
    with urllib.request.urlopen(request, timeout=20) as response:
        return json.load(response)["access_token"]


# Check setup claims here and let the business APIs verify the signed token too
def claims(token):
    section = token.split(".")[1]
    return json.loads(base64.urlsafe_b64decode(section + "=" * (-len(section) % 4)))


def api(token, method, url, expected=200, body=None):
    headers = {"Authorization": "Bearer " + token, "Accept": "application/json"}
    data = None
    if body is not None:
        headers["Content-Type"] = "application/json"
        data = json.dumps(body).encode()
    request = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        response = urllib.request.urlopen(request, timeout=20)
    except urllib.error.HTTPError as error:
        response = error
    with response:
        if response.status != expected:
            raise RuntimeError(f"{method} {urllib.parse.urlsplit(url).path}: expected {expected}, received {response.status}")
        payload = response.read()
        return json.loads(payload) if payload else None


# Register through the project and follow the email captured by Mailpit
def register(student, data):
    session = portal.Session()
    if not student.get("registered"):
        status, _, source = session.request(portal.PORTAL + "/register")
        if status != 200 or "kc-register-form" not in source:
            raise RuntimeError("Registration form is unavailable")
        status, _, source = session.submit(source, "kc-register-form", {
            "firstName": "Demo", "lastName": "Student " + student["label"],
            "email": student["email"], "password": student["password"], "password-confirm": student["password"],
        })
        if status != 200 or "kc-register-form" in source:
            raise RuntimeError("Demo registration did not complete")
        student["registered"] = True
        save(data)
    status, _, source = session.request(portal.email_link(student["email"], "verify"))
    if "kc-verify-email-form" in source:
        status, _, source = session.submit(source, "kc-verify-email-form", {})
    if status != 200:
        raise RuntimeError("Email verification did not complete")


# Use an approved active course without editing unrelated catalog records
def prepare_course(token):
    occupied = False
    for active in ["true", "false"]:
        catalog = api(token, "GET", COURSE + "?active=" + active + "&search=SFWE510")
        for course in catalog["content"]:
            occupied = occupied or course["courseCode"] == "SFWE510"
            sample_code = course["courseCode"] == "SFWE510" or course["courseCode"].startswith("SFWE510-DEMO")
            if sample_code and course["title"] == "Cloud Native Software Engineering" and course["credits"] == 3:
                if not course["active"]:
                    api(token, "PATCH", COURSE + "/" + course["id"] + "/status", body={"active": True})
                    course["active"] = True
                return course
    return api(token, "POST", COURSE, 201, {
        "courseCode": "SFWE510-DEMO" + secrets.token_hex(3).upper() if occupied else "SFWE510",
        "title": "Cloud Native Software Engineering", "credits": 3,
        "description": "Course from the supplied list, prepared for the class presentation",
    })


# Write a ready-to-import environment only when fresh tokens are requested
def write_environment(tokens):
    source = ROOT / "postman" / "UAccess.phase2.local.postman_environment.json"
    environment = json.loads(source.read_text(encoding="utf-8"))
    environment["name"] = "UAccess Phase 2 - prepared demo (local secrets)"
    for value in environment["values"]:
        if value["key"] in tokens:
            value["value"] = tokens[value["key"]]
            value["type"] = "secret"
    output = PRIVATE / "UAccess.demo.local.postman_environment.json"
    output.write_text(json.dumps(environment, indent=2) + "\n", encoding="utf-8")
    print("Fresh Postman environment: tmp/demo-prep/UAccess.demo.local.postman_environment.json")
    print("Access tokens expire after five minutes; refresh again immediately before the demo")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--refresh-tokens", action="store_true")
    args = parser.parse_args()
    data = json.loads(ACCOUNTS.read_text(encoding="utf-8")) if ACCOUNTS.exists() else {"students": []}
    local = settings()
    admin = access_token(local["PORTAL_ADMIN_EMAIL"], local["PORTAL_ADMIN_PASSWORD"])
    if "ADMIN" not in claims(admin).get("realm_access", {}).get("roles", []):
        raise RuntimeError("The configured project administrator lacks the ADMIN role")
    tokens = {"adminAccessToken": admin}
    for label in ["A", "B"]:
        student = next((s for s in data["students"] if s["label"] == label), None)
        if student is None:
            student = {"label": label, "email": "demo-" + label.lower() + "-" + secrets.token_hex(3) + "@example.test",
                       "password": secrets.token_urlsafe(24)}
            data["students"].append(student)
            save(data)
        if not student.get("verified"):
            register(student, data)
        token = access_token(student["email"], student["password"])
        identity = claims(token)
        roles = identity.get("realm_access", {}).get("roles", [])
        if not identity.get("email_verified") or "STUDENT" not in roles or "ADMIN" in roles:
            raise RuntimeError("A demo account is not a verified STUDENT-only identity")
        student["verified"] = True
        profile = api(token, "POST", ENROLLMENT + "/me")
        student["studentId"] = profile["id"]
        student["studentNumber"] = profile["studentNumber"]
        student["name"] = profile["name"]
        api(token, "GET", ENROLLMENT + "/students", 403)
        session = portal.Session()
        portal.login(session, student["email"], student["password"])
        if session.request(portal.PORTAL + "/admin/students")[0] != 403:
            raise RuntimeError("A demo student could access administrator pages")
        portal.verify_account(session)
        tokens["student" + label + "AccessToken"] = token
        save(data)
        print("Student " + label + ": verified email, student role, portal sign-in, and account access confirmed")
    first, second = data["students"]
    for student, other in [(first, second), (second, first)]:
        token = tokens["student" + student["label"] + "AccessToken"]
        api(token, "GET", ENROLLMENT + "/students/" + other["studentId"] + "/enrollments", 403)
        own = api(token, "GET", ENROLLMENT + "/students/" + student["studentId"] + "/enrollments")
        student["enrollmentCount"] = own["totalElements"]
    course = prepare_course(admin)
    data["course"] = {k: course[k] for k in ["id", "courseCode", "title", "credits", "active"]}
    data["checkedAt"] = datetime.datetime.now(datetime.timezone.utc).isoformat()
    save(data)
    if args.refresh_tokens:
        write_environment(tokens)
    print("Active demo course: " + course["courseCode"] + " - " + course["title"] + " (3 credits)")
    print("Private account details: tmp/demo-prep/accounts.local.json")
    print("Passwords and tokens were not printed")


if __name__ == "__main__":
    main()
