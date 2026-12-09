# Load and resilience testing

Use a disposable development stack and a fresh [administrator access token](../postman/README.md#get-access-tokens). In PowerShell, load the raw token without displaying it:

```powershell
$token = Read-Host 'Administrator access token' -AsSecureString
$env:UACCESS_ACCESS_TOKEN = [System.Net.NetworkCredential]::new('', $token).Password
```

Clear the variable after the tests with `Remove-Item Env:UACCESS_ACCESS_TOKEN`. Reports are saved under `tmp/` by default.

## Read load, discovery, and outage recovery

```powershell
docker compose up --wait --scale course-service=1
python scripts/stress.py --users 1,10,25,50 --seconds 10 --output tmp/stress-one.json
docker compose up --wait --scale course-service=2
1..8 | ForEach-Object {
    Invoke-RestMethod 'http://127.0.0.1:8081/actuator/health/readiness' -Headers @{'X-UAccess-Demo-Probe'='replica-check'} | Out-Null
}
docker compose logs --no-log-prefix --tail 12 gateway
python scripts/stress.py --users 1,10,25,50 --seconds 10 --outage --output tmp/stress-two.json
docker compose up --wait --scale course-service=1
```

Use the same Compose project for the script and containers. The test alternates secured Course and Enrollment reads and reports throughput, latency percentiles, and error rate. The gateway logs show which Course replicas handled the readiness probes. During the optional outage, Enrollment must keep serving reads and drops, reject new enrollments with `503 COURSE_UNAVAILABLE`, and recover when Course restarts. The script restores the starting replica count. Compare matching stages under the same conditions.

## Enrollment load, JMS, and traces

Start the [local stack with Artemis and Jaeger](../README.md#run-locally). Run:

```powershell
python scripts/phase3_stress.py --users 4 --iterations 5 --jaeger-url http://127.0.0.1:16686
```

Each worker creates and drops enrollments for a synthetic student. The test verifies a JMS receipt for each enrollment and correlates a representative trace with the Course lookup and JMS spans. Open the report's sample trace in Jaeger at `/trace/<traceId>`. For a hosted run, pass the public HTTPS origin to both `--course-url` and `--enrollment-url`.

Development seed courses load only when the `dev` profile and `DEMO_ENABLED=true` are active. Fixtures use unique identifiers and can leave synthetic students and receipts behind. The [seed SQL](../course-service/src/main/resources/demo/seed.sql) lists the development courses.
