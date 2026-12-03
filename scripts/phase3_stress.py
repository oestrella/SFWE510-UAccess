#!/usr/bin/env python3
"""Create and drop real enrollments under load, then verify JMS receipts and trace correlation."""
import argparse
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import secrets
import time
import urllib.error
import urllib.parse
import urllib.request

from stress import Client, require, summarize


def run_worker(token, enrollment_url, student, course_id, iterations):
    client = Client(token)
    samples = []
    enrollments = []
    path = f"{enrollment_url}/api/v1/students/{student['id']}/enrollments"
    try:
        for _ in range(iterations):
            trace_id = secrets.token_hex(16)
            parent_id = secrets.token_hex(8)
            status, result, elapsed = client.request(
                "POST", path, {"courseId": course_id},
                {"traceparent": f"00-{trace_id}-{parent_id}-01"},
            )
            created = status == 201 and isinstance(result, dict) and "id" in result
            samples.append(("enroll", status, elapsed, created))
            if not created:
                continue
            enrollment_id = result["id"]
            enrollments.append({"enrollmentId": enrollment_id, "traceId": trace_id})
            status, _, elapsed = client.request("DELETE", f"{path}/{enrollment_id}")
            samples.append(("drop", status, elapsed, status == 204))
    finally:
        client.close()
    return samples, enrollments


def wait_for_receipts(client, enrollment_url, enrollments):
    receipts = []
    deadline = time.monotonic() + 90
    for enrollment in enrollments:
        url = f"{enrollment_url}/api/v1/enrollment-events/{enrollment['enrollmentId']}"
        while True:
            status, receipt, _ = client.request("GET", url)
            if status == 200:
                if receipt["traceId"] != enrollment["traceId"]:
                    raise RuntimeError(f"JMS trace did not match enrollment {enrollment['enrollmentId']}")
                receipts.append(receipt)
                break
            if status != 404 or time.monotonic() >= deadline:
                raise RuntimeError(f"JMS receipt for {enrollment['enrollmentId']}: HTTP {status}")
            time.sleep(.25)
    return receipts


def verify_jaeger(base, trace_id):
    url = f"{base.rstrip('/')}/api/v3/traces/{trace_id}"
    deadline = time.monotonic() + 30
    while time.monotonic() < deadline:
        try:
            with urllib.request.urlopen(url, timeout=5) as response:
                resources = json.load(response).get("result", {}).get("resourceSpans", [])
        except urllib.error.HTTPError as error:
            if error.code != 404:
                raise
            resources = []
        services = {attribute["value"]["stringValue"] for resource in resources
                    for attribute in resource["resource"]["attributes"] if attribute["key"] == "service.name"}
        spans = [span for resource in resources for scope in resource["scopeSpans"] for span in scope["spans"]]
        names = {span["name"] for span in spans}
        expected_spans = {"uaccess.enrollment.created send", "uaccess.enrollment.created process"}
        if {"course-service", "enrollment-service"} <= services and expected_spans <= names:
            return {"services": sorted(services), "operations": sorted(names), "spanCount": len(spans)}
        time.sleep(.5)
    raise RuntimeError(f"Jaeger trace {trace_id} did not contain both services and JMS spans")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--course-url", default="http://127.0.0.1:8081")
    parser.add_argument("--enrollment-url", default="http://127.0.0.1:8082")
    parser.add_argument("--jaeger-url", help="Optional Jaeger query URL, including a private tunnel URL")
    parser.add_argument("--users", type=int, default=4)
    parser.add_argument("--iterations", type=int, default=4)
    parser.add_argument("--output", default="tmp/phase3-stress.json")
    args = parser.parse_args()
    if not 1 <= args.users <= 20 or not 1 <= args.iterations <= 20:
        parser.error("Use 1–20 users and 1–20 iterations")
    for url in (args.course_url, args.enrollment_url):
        parts = urllib.parse.urlsplit(url)
        local_http = parts.scheme == "http" and parts.hostname in ("localhost", "127.0.0.1", "::1")
        if not parts.hostname or parts.username or parts.password or parts.query or parts.fragment:
            parser.error("Use a service base URL without credentials, a query or a fragment")
        if not (parts.scheme == "https" or local_http):
            parser.error("Use HTTPS for hosted services")
    token = os.environ.get("UACCESS_ACCESS_TOKEN", "").strip()
    if not token:
        parser.error("Set UACCESS_ACCESS_TOKEN to a fresh project administrator access token")

    run_id = secrets.token_hex(5).upper()
    course_base, enrollment_base = args.course_url.rstrip("/"), args.enrollment_url.rstrip("/")
    client = Client(token)
    course = None
    report = {"runId": run_id, "startedAt": datetime.now(timezone.utc).isoformat(),
              "users": args.users, "iterationsPerUser": args.iterations}
    try:
        course = require(client, "POST", f"{course_base}/api/v1/courses", 201, {
            "courseCode": "SFWE510-P3" + run_id, "title": "Phase 3 enrollment load", "credits": 3,
        })
        students = [
            require(client, "POST", f"{enrollment_base}/api/v1/students", 201, {
                "studentNumber": f"P3{run_id}{number}", "name": f"Phase 3 test student {number}",
                "email": f"phase3-{run_id.lower()}-{number}@example.test",
            }) for number in range(args.users)
        ]
        start = time.perf_counter()
        with ThreadPoolExecutor(max_workers=args.users) as pool:
            futures = [pool.submit(run_worker, token, enrollment_base, student, course["id"], args.iterations)
                       for student in students]
            results = [future.result() for future in futures]
        elapsed = time.perf_counter() - start
        samples = [sample for batch, _ in results for sample in batch]
        enrollments = [enrollment for _, batch in results for enrollment in batch]
        report["operations"] = {
            operation: summarize([sample for sample in samples if sample[0] == operation], elapsed)
            for operation in ("enroll", "drop")
        }
        if any(not sample[3] for sample in samples):
            raise RuntimeError("Unexpected enrollment or drop results")
        receipts = wait_for_receipts(client, enrollment_base, enrollments)
        report["jmsReceipts"] = len(receipts)
        report["sampleReceipt"] = receipts[0]
        if args.jaeger_url:
            report["jaeger"] = verify_jaeger(args.jaeger_url, receipts[0]["traceId"])
        print(json.dumps(report, indent=2), flush=True)
    finally:
        try:
            if course:
                require(client, "PATCH", f"{course_base}/api/v1/courses/{course['id']}/status", 200, {"active": False})
        finally:
            client.close()
            report["completedAt"] = datetime.now(timezone.utc).isoformat()
            output = Path(args.output)
            output.parent.mkdir(parents=True, exist_ok=True)
            output.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
