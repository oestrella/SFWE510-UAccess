# Deploy UAccess to AWS EC2

One Ubuntu instance runs the production Compose profile with all three PostgreSQL databases, Keycloak, Artemis, Jaeger and Mailpit. Caddy terminates HTTPS and serves the app and Keycloak from one public address. Mailpit captures verification and password-reset messages for the demo. Jaeger and Mailpit are reachable through an SSH tunnel. The databases, broker, trace collector, and service listeners stay on the Compose network.

## 1. Launch the instance

1. In [AWS Billing](https://console.aws.amazon.com/billing/), check your plan and available credits. Use eligible resources if you are on the Free Plan. The demo uses one VM, one EBS root volume, and one public IPv4 address. [EC2 Free Tier usage](https://docs.aws.amazon.com/AWSEC2/latest/UserGuide/ec2-free-tier-usage.html)
2. In **EC2 → Instances → Launch instances**, choose **US East (N. Virginia)**, **Ubuntu Server 24.04 LTS (64-bit x86)** and `m7i-flex.large` (8 GiB RAM). Select a key pair or create one and download its `.pem` file. Set the encrypted root volume to **30 GiB gp3** and keep **Delete on termination** enabled.
3. Use a public subnet and enable **Auto-assign public IP**. Allow inbound **SSH (22)** from **My IP**, and **HTTP (80)** and **HTTPS (443)** from the internet. Port 80 lets Let's Encrypt validate the address and redirects browsers to HTTPS. Keep the instance running during the review window so its automatically assigned public IP stays the same. [EC2 launch wizard](https://docs.aws.amazon.com/AWSEC2/latest/UserGuide/ec2-launch-instance-wizard.html) · [Public IP behavior](https://docs.aws.amazon.com/AWSEC2/latest/UserGuide/using-instance-addressing.html)

## 2. Send the source and install Docker

In Git Bash on your workstation, use the instance's **Public IPv4 address** and your downloaded key. The archive uses your current working tree, including the AWS files, and omits ignored files such as `.env` and `.env.aws`.

```bash
cd /c/Repos/SFWE510/UAccess
EC2_IP='YOUR_EC2_PUBLIC_IPV4'
EC2_KEY='/c/Users/osval/Downloads/YOUR_KEY.pem'
mkdir -p tmp
git ls-files --cached --others --exclude-standard -z |
    tar --null -T - -czf tmp/uaccess-aws.tgz
scp -i "$EC2_KEY" tmp/uaccess-aws.tgz "ubuntu@$EC2_IP:~/uaccess-aws.tgz"
ssh -i "$EC2_KEY" "ubuntu@$EC2_IP"
```

On the EC2 host, install Docker Engine and Compose using Docker's Ubuntu repository. [Docker installation instructions](https://docs.docker.com/engine/install/ubuntu/#install-using-the-apt-repository)

```bash
sudo apt-get update
sudo apt-get install -y ca-certificates curl openssl
sudo install -m 0755 -d /etc/apt/keyrings
sudo curl -fsSL https://download.docker.com/linux/ubuntu/gpg -o /etc/apt/keyrings/docker.asc
sudo chmod a+r /etc/apt/keyrings/docker.asc
printf '%s\n' \
  'Types: deb' \
  'URIs: https://download.docker.com/linux/ubuntu' \
  'Suites: noble' \
  'Components: stable' \
  'Architectures: amd64' \
  'Signed-By: /etc/apt/keyrings/docker.asc' |
  sudo tee /etc/apt/sources.list.d/docker.sources >/dev/null
sudo apt-get update
sudo apt-get install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
sudo systemctl enable --now docker
```

## 3. Start and verify UAccess

Run these commands on the EC2 host with the same public IPv4 address. Setup creates `.env.aws` with fresh private credentials. Rerunning setup for the same address preserves them. The first build downloads dependencies and can take several minutes.

```bash
mkdir -p ~/uaccess
tar -xzf ~/uaccess-aws.tgz -C ~/uaccess
cd ~/uaccess
bash scripts/setup-aws.sh YOUR_EC2_PUBLIC_IPV4
sudo bash scripts/aws-compose.sh --parallel 1 build
sudo bash scripts/aws-compose.sh up -d --wait --wait-timeout 240
sudo bash scripts/aws-compose.sh ps
```

From your workstation, open `https://YOUR_EC2_PUBLIC_IPV4/`, check that `/gateway-health` returns `UP`, and check that `/auth/realms/uaccess/.well-known/openid-configuration` reports `https://YOUR_EC2_PUBLIC_IPV4/auth/realms/uaccess` as the issuer. Caddy requests and renews a short-lived Let's Encrypt certificate for the public address. If HTTPS is still starting, check the gateway logs on EC2 with `sudo bash scripts/aws-compose.sh logs --tail=60 gateway` and verify that ports 80 and 443 are reachable. [Let's Encrypt IP certificates](https://letsencrypt.org/2026/01/15/6day-and-ip-general-availability/)

Sign in with `PORTAL_ADMIN_EMAIL` and `PORTAL_ADMIN_PASSWORD` from `~/uaccess/.env.aws` on EC2. Read those values outside the recorded portion of the demo.

## 4. Demonstrate messaging and tracing

Keep this tunnel running in a separate Git Bash window on your workstation. It forwards local ports to the private Jaeger and Mailpit listeners on EC2.

```bash
EC2_IP='YOUR_EC2_PUBLIC_IPV4'
EC2_KEY='/c/Users/osval/Downloads/YOUR_KEY.pem'
ssh -i "$EC2_KEY" -N -o ExitOnForwardFailure=yes \
  -L 16686:127.0.0.1:16686 -L 8025:127.0.0.1:8025 "ubuntu@$EC2_IP"
```

1. Open Jaeger at `http://127.0.0.1:16686` and Mailpit at `http://127.0.0.1:8025`. Use the captured mail for registration or password recovery. Jaeger stores demo traces in memory.
2. Import the [Phase 3 collection](../postman/UAccess.phase3.postman_collection.json) and [AWS environment](../postman/UAccess.phase3.aws.postman_environment.json). Use `https://YOUR_EC2_PUBLIC_IPV4` for the three app base URLs and `https://YOUR_EC2_PUBLIC_IPV4/auth` for `identityBase`. Get a fresh administrator token with [Postman's PKCE flow](../postman/README.md#get-access-tokens).
3. In another Git Bash window on your workstation, run the existing stress test against the public gateway and the tunneled Jaeger endpoint. Paste the raw Postman access token at the hidden prompt.

```bash
cd /c/Repos/SFWE510/UAccess
EC2_IP='YOUR_EC2_PUBLIC_IPV4'
origin="https://$EC2_IP"
read -rsp 'Administrator access token: ' UACCESS_ACCESS_TOKEN
printf '\n'
export UACCESS_ACCESS_TOKEN
python scripts/phase3_stress.py --course-url "$origin" --enrollment-url "$origin" \
  --jaeger-url http://127.0.0.1:16686 --users 4 --iterations 5 --output tmp/phase3-aws.json
unset UACCESS_ACCESS_TOKEN
```

Open the report's `sampleReceipt.traceId` in Jaeger. Show the Enrollment POST, the Course GET, and the Artemis send and process spans. Use the measured AWS results in the recording.

## Update or retire the deployment

Upload a new source archive, extract it in `~/uaccess`, and rerun the Compose build and `up` commands. Keycloak imports the realm on the first start. If the public IP changes, update `AWS_PUBLIC_HOST` and the existing Keycloak portal client's callback, web origin, and logout URL before using the new address. A fresh demo installation can use a new instance and fresh volumes.

Save the load report and any required evidence before teardown. EC2 **Stop** pauses instance compute charges while retaining the root disk. After grading, **Terminate** the instance when its data can be discarded and check that the root volume is deleted. [EC2 stop and start](https://docs.aws.amazon.com/AWSEC2/latest/UserGuide/Stop_Start.html) · [EC2 termination](https://docs.aws.amazon.com/AWSEC2/latest/UserGuide/terminating-instances.html)

## Troubleshoot database authentication

Keep `.env.aws` with its matching volumes. PostgreSQL sets the login credentials when it initializes an empty volume. If an existing volume reports `password authentication failed` after the configuration changes, restore the corresponding credentials in `.env.aws` or synchronize the existing database roles. [PostgreSQL image configuration](https://hub.docker.com/_/postgres)

To synchronize the roles, run the commands below on the host where the Compose stack runs. They use the passwords already configured in `.env.aws` and preserve the database data. In Git Bash with Docker Desktop, omit `sudo`.

```bash
(
    set -e
    sudo bash scripts/aws-compose.sh up -d course-db enrollment-db identity-db
    for database in course-db enrollment-db identity-db; do
        sudo bash scripts/aws-compose.sh exec -T "$database" sh -ec '
            for attempt in $(seq 1 30); do
                if pg_isready -q -U "$POSTGRES_USER" -d "$POSTGRES_DB"; then break; fi
                sleep 1
            done
            pg_isready -q -U "$POSTGRES_USER" -d "$POSTGRES_DB"
            printf "%s\n%s\n" "$POSTGRES_PASSWORD" "$POSTGRES_PASSWORD" |
                psql -X -w -q -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "\password"
        '
    done
    sudo bash scripts/aws-compose.sh up -d --wait --wait-timeout 240
)
```

If sign-in fails at the portal callback, check that `PORTAL_CLIENT_SECRET` still matches the existing `uaccess-portal` client in Keycloak. The realm import also initializes the admin accounts only when the identity database is new.

The AWS Caddy configuration requests a certificate for the public address in `.env.aws`. Run the hosted setup on the EC2 instance that owns that address. If the AWS stack is running on your workstation, stop it with `bash scripts/aws-compose.sh stop` before starting the [local rehearsal stack](../README.md#run-locally) so it can use the Jaeger and Mailpit ports.
