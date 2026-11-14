#!/usr/bin/env python3
"""Measure authenticated local API load and an optional Course outage/recovery

Run from the repository root with UACCESS_ACCESS_TOKEN set to an admin access token
Uses the Python standard library and keeps credentials out of its JSON report
"""
import argparse
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
import datetime
import http.client
import json
import math
import os
from pathlib import Path
import platform
import subprocess
import time
import urllib.parse
import uuid


# Reuse one HTTP connection per service in each virtual user's worker
class Client:
    def __init__(self, token):
        self.token = token
        self.connections = {}


    def request(self, method, url, body=None, extra_headers=None):
        parsed = urllib.parse.urlsplit(url)
        https = parsed.scheme == "https"
        server = (parsed.scheme, parsed.hostname, parsed.port or (443 if https else 80))
        connection = self.connections.get(server)
        if connection is None:
            connection_type = http.client.HTTPSConnection if https else http.client.HTTPConnection
            connection = connection_type(*server[1:], timeout=5)
            self.connections[server] = connection
        headers = {"Authorization": "Bearer " + self.token, "Accept": "application/json"}
        if extra_headers:
            headers.update(extra_headers)
        data = None
        if body is not None:
            headers["Content-Type"] = "application/json"
            data = json.dumps(body).encode()
        start = time.perf_counter()
        try:
            path = parsed.path + ("?" + parsed.query if parsed.query else "")
            connection.request(method, path, body=data, headers=headers)
            response = connection.getresponse()
            payload = response.read()
            result = json.loads(payload) if payload else None
            return response.status, result, (time.perf_counter() - start) * 1000
        except (OSError, http.client.HTTPException, ValueError):
            connection.close()
            self.connections.pop(server, None)
            return 0, None, (time.perf_counter() - start) * 1000


    def close(self):
        for connection in self.connections.values():
            connection.close()


# Keep setup and cleanup failures visible instead of treating them as load results
def require(client, method, url, expected, body=None):
    status, result, _ = client.request(method, url, body)
    if status != expected:
        code = result.get("code") if isinstance(result, dict) else None
        raise RuntimeError(f"{method} {urllib.parse.urlsplit(url).path}: expected {expected}, got {status}, code={code}")
    return result


# Use the nearest-rank percentile so every reported value comes from a measured request
def percentile(values, percent):
    ordered = sorted(values)
    return round(ordered[max(0, math.ceil(len(ordered) * percent) - 1)], 2) if ordered else 0


def summarize(samples, elapsed):
    durations = [sample[2] for sample in samples]
    errors = sum(not sample[3] for sample in samples)
    return {
        "requests": len(samples),
        "elapsed_seconds": round(elapsed, 3),
        "requests_per_second": round(len(samples) / elapsed, 2),
        "unexpected_errors": errors,
        "error_rate": round(errors / len(samples), 5) if samples else 1,
        "p50_ms": percentile(durations, .5),
        "p95_ms": percentile(durations, .95),
        "p99_ms": percentile(durations, .99),
        "max_ms": round(max(durations), 2) if durations else 0,
        "statuses": dict(Counter(str(sample[1]) for sample in samples)),
    }


# Each worker waits for its last response before sending the next request
def run_stage(token, users, seconds, operations, p95_limit, error_limit):
    start = time.perf_counter()
    deadline = start + seconds

    def worker(number):
        client = Client(token)
        samples = []
        index = number
        try:
            while time.perf_counter() < deadline:
                label, method, url, expected, body, code = operations[index % len(operations)]
                status, result, elapsed = client.request(method, url, body)
                valid = status == expected
                if code:
                    valid = valid and isinstance(result, dict) and result.get("code") == code
                elif method == "GET":
                    valid = valid and isinstance(result, dict) and isinstance(result.get("content"), list)
                samples.append((label, status, elapsed, valid))
                index += 1
        finally:
            client.close()
        return samples

    with ThreadPoolExecutor(max_workers=users) as pool:
        samples = [sample for batch in pool.map(worker, range(users)) for sample in batch]
    elapsed = time.perf_counter() - start
    summary = summarize(samples, elapsed)
    summary["virtual_users"] = users
    summary["target_seconds"] = seconds
    summary["thresholds_passed"] = summary["p95_ms"] <= p95_limit and summary["error_rate"] <= error_limit
    summary["operations"] = {
        label: summarize([sample for sample in samples if sample[0] == label], elapsed)
        for label in sorted({sample[0] for sample in samples})
    }
    return summary


def compose(*arguments):
    return subprocess.check_output(["docker", "compose", *arguments], text=True, timeout=180)


# Poll readiness with a deadline so a failed restart cannot wait forever
def wait_course(client, course_url, timeout=60):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        status, result, _ = client.request("GET", course_url + "/actuator/health/readiness")
        if status == 200 and result and result.get("status") == "UP":
            return
        time.sleep(.25)
    raise RuntimeError("Course did not become ready within the restart deadline")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--users", default="1,10,25,50")
    parser.add_argument("--seconds", type=int, default=10)
    parser.add_argument("--p95-limit-ms", type=float, default=1000)
    parser.add_argument("--max-error-rate", type=float, default=.01)
    parser.add_argument("--course-url", default="http://127.0.0.1:8081")
    parser.add_argument("--enrollment-url", default="http://127.0.0.1:8082")
    parser.add_argument("--outage", action="store_true")
    parser.add_argument("--output", default="tmp/stress-results.json")
    args = parser.parse_args()
    users = [int(value) for value in args.users.split(",")]
    if not users or any(value < 1 or value > 100 for value in users) or not 1 <= args.seconds <= 60:
        parser.error("Use 1-100 virtual users and 1-60 seconds per stage")
    for url in [args.course_url, args.enrollment_url]:
        parsed = urllib.parse.urlsplit(url)
        if parsed.scheme != "http" or parsed.hostname not in ["localhost", "127.0.0.1"]:
            parser.error("This demonstration uses local HTTP service addresses")
    token = os.environ.get("UACCESS_ACCESS_TOKEN", "").strip()
    if not token:
        parser.error("Set UACCESS_ACCESS_TOKEN to a fresh project administrator access token")
    client = Client(token)
    marker = uuid.uuid4().hex[:14].upper()
    report = {
        "started_at": datetime.datetime.now(datetime.timezone.utc).isoformat(),
        "engine": "Python standard-library HTTP/1.1 connections, closed-loop virtual users",
        "python": platform.python_version(),
        "platform": platform.system(),
        "logical_cpus": os.cpu_count(),
        "scope": "Authenticated local API load at the configured URLs",
        "course_url": args.course_url,
        "enrollment_url": args.enrollment_url,
        "thresholds": {"p95_ms": args.p95_limit_ms, "max_unexpected_error_rate": args.max_error_rate},
        "stages": [],
    }
    courses = []
    enrollment_ids = []
    student = None
    try:
        # Create only fictitious records owned by this test run
        student = require(client, "POST", args.enrollment_url + "/api/v1/students", 201, {
            "studentNumber": "LOAD" + marker, "name": "Fictitious load-test student",
            "email": "load" + marker.lower() + "@example.test",
        })
        path = args.enrollment_url + "/api/v1/students/" + student["id"] + "/enrollments"
        # Use supplied course titles with unique codes so seed courses stay separate
        for course_code, title, suffix in [
            ("SFWE509", "Cloud Computing Principles and Practices", "A"),
            ("SFWE510", "Cloud Native Software Engineering", "B"),
        ]:
            courses.append(require(client, "POST", args.course_url + "/api/v1/courses", 201, {
                "courseCode": course_code + "-LOAD" + marker + suffix, "title": title,
                "description": "Supplied course list sample for the local stress test",
                "credits": 3,
            }))
        joined = require(client, "POST", path, 201, {"courseId": courses[0]["id"]})
        enrollment_ids.append(joined["id"])
        operations = [
            ("catalog", "GET", args.course_url + "/api/v1/courses?search=LOAD" + marker, 200, None, None),
            ("local_enrollments", "GET", path, 200, None, None),
        ]
        run_stage(token, 1, 2, operations, args.p95_limit_ms, args.max_error_rate)
        for count in users:
            stage = run_stage(token, count, args.seconds, operations, args.p95_limit_ms, args.max_error_rate)
            report["stages"].append(stage)
            print(f"{count} users: {stage['requests']} requests, {stage['requests_per_second']} req/s, "
                  f"p95 {stage['p95_ms']} ms, unexpected errors {stage['unexpected_errors']}", flush=True)
        if args.outage:
            replicas = len(compose("ps", "-q", "--status", "running", "course-service").splitlines())
            if replicas == 0:
                raise RuntimeError("No running Course replicas in the current Compose project")
            report["course_replicas_before_outage"] = replicas
            try:
                compose("stop", "course-service")
                outage_operations = [
                    ("local_enrollments", "GET", path, 200, None, None),
                    ("blocked_registration", "POST", path, 503, {"courseId": courses[1]["id"]}, "COURSE_UNAVAILABLE"),
                ]
                outage = run_stage(token, 10, 5, outage_operations, args.p95_limit_ms, args.max_error_rate)
                assert require(client, "GET", path, 200)["totalElements"] == 1, "Failed registrations wrote a row"
                require(client, "DELETE", path + "/" + enrollment_ids[0], 204)
                enrollment_ids.clear()
                assert require(client, "GET", path, 200)["totalElements"] == 0, "Drop failed during the outage"
                outage["drop_during_outage_status"] = 204
                outage["failed_registrations_created_rows"] = False
                report["outage"] = outage
            finally:
                recovery_start = time.perf_counter()
                compose("up", "-d", "--no-build", "--scale", f"course-service={replicas}", "course-service")
                wait_course(client, args.course_url)
            deadline = time.monotonic() + 30
            while True:
                status, result, _ = client.request("POST", path, {"courseId": courses[1]["id"]})
                if status == 201:
                    enrollment_ids.append(result["id"])
                    break
                if status != 503 or time.monotonic() >= deadline:
                    raise RuntimeError("Registration did not recover after Course restarted")
                time.sleep(.25)
            report["recovery"] = {"registration_status": 201,
                                  "seconds_until_registration": round(time.perf_counter() - recovery_start, 3)}
            print("Outage: local reads stayed available, new registrations returned controlled 503, drop returned 204", flush=True)
            print(f"Recovery: registration succeeded after {report['recovery']['seconds_until_registration']} seconds", flush=True)
    finally:
        # The APIs retain students and courses, so drop enrollments and archive test courses
        if student:
            path = args.enrollment_url + "/api/v1/students/" + student["id"] + "/enrollments"
            for enrollment_id in enrollment_ids:
                require(client, "DELETE", path + "/" + enrollment_id, 204)
        for course in courses:
            require(client, "PATCH", args.course_url + "/api/v1/courses/" + course["id"] + "/status", 200, {"active": False})
        client.close()
        report["completed_at"] = datetime.datetime.now(datetime.timezone.utc).isoformat()
        report["cleanup"] = {"enrollments_dropped": True, "courses_archived": len(courses),
                             "fictitious_student_retained": student is not None}
        output = Path(args.output)
        output.parent.mkdir(parents=True, exist_ok=True)
        output.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    if any(not stage["thresholds_passed"] for stage in report["stages"]):
        raise SystemExit("One or more predefined load thresholds failed; inspect the saved measurements")
    if "outage" in report and not report["outage"]["thresholds_passed"]:
        raise SystemExit("One or more outage thresholds failed; inspect the saved measurements")


if __name__ == "__main__":
    main()
