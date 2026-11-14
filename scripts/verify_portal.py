#!/usr/bin/env python3
"""Exercise the local portal, real Keycloak, and Mailpit using disposable test records.

Uses only the Python standard library. Credentials and tokens are never printed.
Run after `docker compose up --wait`. Leaves its test account/course for inspection.
"""
import html
import base64
import hashlib
from html.parser import HTMLParser
import http.cookiejar
import json
from pathlib import Path
import re
import secrets
import time
import urllib.error
import urllib.parse
import urllib.request

PORTAL = "http://localhost:8080"
IDENTITY = "http://localhost:8090"
MAIL = "http://localhost:8025"


# Read form values and links from the HTML returned by the application
class Page(HTMLParser):
    # Start the parser and collect the forms and links from this page
    def __init__(self, source):
        super().__init__()
        self.forms, self.links = [], []
        self.current = None
        self.feed(source)


    # Save form fields, including hidden CSRF values, and clickable links
    def handle_starttag(self, tag, attrs):
        a = dict(attrs)
        if tag == "form":
            self.current = {"action": a.get("action", ""), "id": a.get("id", ""), "values": {}}
            self.forms.append(self.current)
        elif tag == "input" and self.current is not None and a.get("name"):
            self.current["values"][a["name"]] = a.get("value", "")
        elif tag == "a" and a.get("href"):
            self.links.append(a)


    # Stop collecting fields when the form ends
    def handle_endtag(self, tag):
        if tag == "form":
            self.current = None


    # Find a form by its ID or by part of its submit URL
    def form(self, containing):
        return next(f for f in self.forms if containing in f["action"] or containing == f["id"])


class BrowserLocalhostCookies(http.cookiejar.DefaultCookiePolicy):
    def return_ok_secure(self, cookie, request):
        # Browsers allow Secure cookies on localhost. Match that local-only rule here.
        # https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Set-Cookie
        # This changes only the test cookie jar; server settings stay the same
        if (
            urllib.parse.urlsplit(request.full_url).hostname == "localhost"
            and cookie.domain == "localhost.local"
        ):
            return True
        return super().return_ok_secure(cookie, request)


# Keep a separate cookie jar for each pretend browser user
class Session:
    # Keep cookies across requests just as a browser does
    def __init__(self):
        jar = http.cookiejar.CookieJar(policy=BrowserLocalhostCookies())
        self.client = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(jar))


    # Send a GET request, or send a form POST when values are supplied
    def request(self, url, values=None):
        data = urllib.parse.urlencode(values).encode() if values is not None else None
        try:
            response = self.client.open(urllib.request.Request(url, data=data), timeout=20)
        except urllib.error.HTTPError as error:
            response = error
        with response:
            return response.status, response.geturl(), response.read().decode("utf-8")


    # Keep hidden form values and add the values entered by the test
    def submit(self, source, containing, values):
        form = Page(source).form(containing)
        return self.request(
            urllib.parse.urljoin(PORTAL, form["action"]), dict(form["values"], **values)
        )


# Submit the real Keycloak sign-in form and follow the return to the portal
def login(session, email, password):
    status, _, source = session.request(PORTAL + "/oauth2/authorization/keycloak")
    assert status == 200 and "kc-form-login" in source, "Sign-in form unavailable"
    status, url, source = session.submit(
        source, "kc-form-login", {"username": email, "password": password}
    )
    assert status == 200 and url.startswith(PORTAL), "Sign-in did not return to the portal"
    return source


# Check the account console using its normal sign-in and PKCE flow
def verify_account(session):
    verifier = secrets.token_urlsafe(48)
    challenge = (
        base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest()).decode().rstrip("=")
    )
    state = secrets.token_urlsafe(24)
    redirect = IDENTITY + "/realms/uaccess/account/"
    parameters = {
        "client_id": "account-console",
        "redirect_uri": redirect,
        "response_type": "code",
        "scope": "openid",
        "state": state,
        "code_challenge": challenge,
        "code_challenge_method": "S256",
    }
    _, url, _ = session.request(
        IDENTITY + "/realms/uaccess/protocol/openid-connect/auth?" + urllib.parse.urlencode(parameters)
    )
    query = urllib.parse.parse_qs(urllib.parse.urlsplit(url).query)
    assert query.get("state") == [state] and query.get("code"), "Account console sign-in failed"

    # Exchange the one-time code without printing the access token
    values = {
        "grant_type": "authorization_code",
        "client_id": "account-console",
        "redirect_uri": redirect,
        "code": query["code"][0],
        "code_verifier": verifier,
    }
    data = urllib.parse.urlencode(values).encode()
    with urllib.request.urlopen(
        IDENTITY + "/realms/uaccess/protocol/openid-connect/token", data=data, timeout=20
    ) as response:
        token = json.load(response)["access_token"]

    # Loading the profile requires the account's self-service permissions
    request = urllib.request.Request(
        redirect + "?userProfileMetadata=true",
        headers={"Authorization": "Bearer " + token, "Accept": "application/json"},
    )
    with urllib.request.urlopen(request, timeout=20) as response:
        assert response.status == 200, "Account console could not load the account profile"
        assert json.load(response).get("email"), "Account console returned no account profile"


# Wait for Mailpit to capture the correct account email and return its action link
def email_link(email, subject_fragment):
    deadline = time.monotonic() + 30
    while time.monotonic() < deadline:
        with urllib.request.urlopen(MAIL + "/api/v1/messages", timeout=10) as response:
            messages = json.load(response).get("messages", [])
        for message in messages:
            if subject_fragment.lower() not in message["Subject"].lower():
                continue
            if not any(to["Address"].lower() == email.lower() for to in message["To"]):
                continue
            with urllib.request.urlopen(
                MAIL + "/api/v1/message/" + message["ID"], timeout=10
            ) as response:
                detail = json.load(response)
            for link in Page(detail.get("HTML", "")).links:
                if link["href"].startswith(IDENTITY + "/realms/uaccess/login-actions/action-token"):
                    return html.unescape(link["href"])
        time.sleep(0.4)
    raise AssertionError("Expected local verification/reset email was not captured")


# Exercise registration, enrollment, and password recovery against the local stack
def main():
    # Read the local administrator credentials without printing them
    settings = {}
    for line in (
        (Path(__file__).resolve().parents[1] / ".env").read_text(encoding="utf-8-sig").splitlines()
    ):
        if line and not line.startswith("#") and "=" in line:
            key, value = line.split("=", 1)
            settings[key] = value.strip().strip("\"'")
    # Use a fresh student account so this check can be repeated
    run = secrets.token_hex(5)
    email, password = "portal-test-" + run + "@example.test", secrets.token_urlsafe(24)
    student = Session()
    status, _, registration = student.request(PORTAL + "/register")
    assert status == 200 and "kc-register-form" in registration, "Registration form unavailable"
    status, _, source = student.submit(
        registration,
        "kc-register-form",
        {
            "firstName": "Portal",
            "lastName": "Test " + run,
            "email": email,
            "password": password,
            "password-confirm": password,
        },
    )
    assert status == 200, "Registration failed"
    status, _, source = student.request(email_link(email, "verify"))
    # Keycloak can ask for confirmation when a verification link is opened in another context
    if "kc-verify-email-form" in source:
        status, _, source = student.submit(source, "kc-verify-email-form", {})
    status, center_url, source = student.request(PORTAL + "/center")
    if "kc-form-login" in source:
        source = login(student, email, password)
    assert status == 200 and "Make room" in source, (
        "Verified student dashboard unavailable: status="
        + str(status)
        + ", path="
        + urllib.parse.urlsplit(center_url).path
        + ", heading="
        + str(re.findall(r"<h1[^>]*>(.*?)</h1>", source, re.S))
    )
    assert "INDEPENDENT COURSE PROJECT" in source
    assert (
        student.request(PORTAL + "/admin/courses")[0] == 403
    ), "Student entered administrator area"
    print(
        "PASS: registration, verification email, student provisioning, dashboard, and role restriction"
    )

    # Create a course as an administrator, then enroll and drop it as a student
    admin = Session()
    source = login(admin, settings["PORTAL_ADMIN_EMAIL"], settings["PORTAL_ADMIN_PASSWORD"])
    assert "Course Administration" in source
    verify_account(admin)
    verify_account(student)
    print("PASS: administrator and student Account & Password access")
    _, _, form = admin.request(PORTAL + "/admin/courses/new")
    # Keep each test separate while using a course from the supplied list
    code = "SFWE510-PORTAL" + run.upper()
    status, _, source = admin.submit(
        form,
        "/admin/courses/new",
        {
            "courseCode": code,
            "title": "Cloud Native Software Engineering",
            "description": "SFWE 510 sample for portal verification",
            "credits": "3",
        },
    )
    assert status == 200 and "Course saved." in source
    _, _, catalog = student.request(PORTAL + "/courses?search=" + code)
    status, _, enrollments = student.submit(catalog, "/enrollments/add", {})
    assert status == 200 and "You have been enrolled" in enrollments
    status, _, duplicate = student.submit(catalog, "/enrollments/add", {})
    assert status == 200 and "already enrolled" in duplicate.lower()
    status, _, dropped = student.submit(enrollments, "/drop", {})
    assert status == 200 and "The course has been dropped." in dropped
    print(
        "PASS: administrator course creation, student search/enroll, duplicate rejection, and drop"
    )

    # Request a password reset and check that its link works only once
    recovery = Session()
    _, _, source = recovery.request(PORTAL + "/oauth2/authorization/keycloak")
    reset = next(a["href"] for a in Page(source).links if "reset-credentials" in a["href"])
    _, _, source = recovery.request(urllib.parse.urljoin(IDENTITY, reset))
    status, _, source = recovery.submit(source, "kc-reset-password-form", {"username": email})
    assert status == 200
    reset_url = email_link(email, "reset")
    status, _, source = recovery.request(reset_url)
    new_password = secrets.token_urlsafe(24)
    status, _, source = recovery.submit(
        source,
        "kc-passwd-update-form",
        {"password-new": new_password, "password-confirm": new_password},
    )
    assert status == 200, "Password reset submission failed"
    assert "Make room" in login(
        Session(), email, new_password
    ), "Reset password did not allow sign-in"
    replay_status, _, replay = Session().request(reset_url)
    assert "kc-passwd-update-form" not in replay, "Password reset link could be reused"
    print("PASS: reset email, new-password sign-in, and single-use reset link")
    print("Portal verification complete. Test records remain in the local development databases.")


if __name__ == "__main__":
    main()
