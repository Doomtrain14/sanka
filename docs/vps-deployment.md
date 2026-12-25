# Self-Hosting Sanka on Your Own VPS (Private Invite-Only)

Sanka's self-hosted Docker Compose stack runs **locally on your VPS without a bundled reverse proxy** (`sanka-api` + PostgreSQL/PostGIS + Redis) so you can put it behind **NetBird Reverse Proxy**, **Cloudflare Tunnel**, **Nginx**, or **Caddy** on any free port.

> Running a commercial public SaaS instance instead? See [`cloud-hosting-and-scaling.md`](./cloud-hosting-and-scaling.md).

---

## Prerequisites
- A Linux VPS (Ubuntu 22.04/24.04 or Debian 12+, **1 vCPU / 1 GB RAM** minimum; 2 vCPU / 2–4 GB RAM recommended for family/friends)
- Docker Engine + Docker Compose plugin (`docker compose version`)
- A domain routed through **NetBird Reverse Proxy** (or any HTTPS reverse proxy with WebSocket support)

---

## Step 1 — Install Docker & Clone Sanka

```bash
# 1. Install Docker Engine & Compose plugin
curl -fsSL https://get.docker.com | sh
sudo usermod -aG docker "$USER"
newgrp docker

# 2. Harden firewall (allow SSH & NetBird; never expose 8090, 5432, or 6379 publicly)
sudo ufw default deny incoming
sudo ufw default allow outgoing
sudo ufw allow OpenSSH
sudo ufw enable

# 3. Clone Sanka & give ownership to your user
sudo git clone https://github.com/Doomtrain14/sanka.git /opt/sanka
sudo chown -R "$USER:$USER" /opt/sanka
cd /opt/sanka/deploy
mkdir -p secrets
cp .env.example .env
```

---

## Step 2 — Generate Secrets & Configure `deploy/.env`

Generate strong random secrets:
```bash
echo "JWT_SECRET=$(openssl rand -hex 32)"
echo "POSTGRES_PASSWORD=$(openssl rand -hex 24)"
echo "REDIS_PASSWORD=$(openssl rand -hex 24)"
```

Edit `/opt/sanka/deploy/.env` (`nano .env`):
- `SANKA_BIND_HOST`: `127.0.0.1` (default when your reverse proxy runs on this VPS; set to your NetBird peer IP `100.x.x.x` if NetBird forwards from another peer)
- `SANKA_PORT`: any free host port (default `8090` — Postgres `5432` and Redis `6379` stay private inside Docker)
- `PUBLIC_BASE_URL`: your public HTTPS URL (e.g. `https://sanka.yourdomain.com`), used for invite links and deep links
- `JWT_SECRET`, `POSTGRES_PASSWORD`, `REDIS_PASSWORD`: paste the values generated above
- `LOCATION_RETENTION_DAYS`: `30` (how many days of path history are kept)

---

## Step 3 — Launch & Verify Locally

```bash
cd /opt/sanka/deploy
docker compose up -d --build
docker compose ps
curl -s http://127.0.0.1:8090/api/v1/system/status
# Expected: {"billing_enabled":false,"initialized":false,"registration_mode":"invite_only","version":"0.1.x",...}
```

---

## Step 4 — Connect Your Reverse Proxy (NetBird / Nginx / Cloudflare)

Route `https://sanka.yourdomain.com` → `http://<SANKA_BIND_HOST>:<SANKA_PORT>` (e.g. `http://127.0.0.1:8090`).
- Ensure **WebSockets** are enabled so `/api/v1/ws` delivers live map moves, chats, and Bubble alerts.
- Forward `X-Forwarded-For` / `X-Real-IP` headers so auth rate limiting tracks client IPs accurately.

Verify externally:
```bash
curl -s https://sanka.yourdomain.com/api/v1/system/status
```

---

## Step 5 — Create the First Admin Account & Open `/admin`

### Option A — In Your Browser (Recommended)
1. Open **`https://sanka.yourdomain.com/admin`** in any browser (or click the quiet **Admin** link in the footer of the landing page at **`https://sanka.yourdomain.com/`**).
2. Because the server is fresh (`initialized: false`), Sanka automatically shows **Set up Sanka**.
3. Submit your Admin username, display name, and password — you are **automatically signed in and redirected to `/admin`**.
4. From the **`/admin`** dashboard, you can:
   - Choose **Create user** to add an account directly, or **New invite** to generate an expiring link (`https://sanka.yourdomain.com/invite/...`) and a short code (`SNK-XXXX-XXXX`).
   - Open the account menu at the top right to sign out, enable automatic refresh or choose **System** (default), **Light** or **Dark**. Appearance is shared with the other web pages on this server.
   - View signup graphs, live WebSocket connections, and **Activity Logs** (with manual clear and auto-clear after N days).
   - Manage accounts (suspend/reactivate, reset passwords, assign roles) — while Sanka strictly enforces **Zero-Trust Admin Privacy** (admins have zero visibility into user locations, paths, or device telemetry).

### Option B — In the Mobile App
1. Open the Sanka iOS or Android app, tap **Self-hosting? Connect to a custom server**, and enter `https://sanka.yourdomain.com`.
2. Create the first Admin account, then manage invites under **Settings → Admin Console** (or in your browser at `/admin`).

---

## Step 6 — Invite Friends & Family
- Share an invite link (`https://sanka.yourdomain.com/invite/<token>`) or short code (`SNK-XXXX-XXXX`) from `/admin`.
- Friends can create their account in the browser or directly in the Sanka mobile app, then connect to `https://sanka.yourdomain.com` and create/join private groups.

---

## Optional — Enable APNs (iOS) & FCM (Android) Push Notifications

Sanka works immediately over WebSockets without push keys: chats, group invites, and Bubble alerts arrive live while the app is open (and on Android while location sharing keeps Sanka running). To also deliver alerts while mobile apps are completely closed:

### iOS (APNs `.p8`)
1. In **Apple Developer Portal → Keys**, create an APNs key (`.p8`) and copy it to `/opt/sanka/deploy/secrets/AuthKey.p8` (gitignored).
2. Make it readable by the container's `sanka` user (`UID 10001`):
   ```bash
   sudo chown 10001:10001 /opt/sanka/deploy/secrets/AuthKey.p8
   sudo chmod 600 /opt/sanka/deploy/secrets/AuthKey.p8
   ```
3. Set `APNS_TEAM_ID`, `APNS_KEY_ID`, `APNS_BUNDLE_ID=com.sanka.app`, `APNS_KEY_FILE=/run/secrets/AuthKey.p8`, and `APNS_PRODUCTION=true` in `deploy/.env`.
4. Restart the API container: `docker compose up -d sanka-api` and confirm **APNs iOS Push: Active** in `/admin`.

### Android (FCM HTTP v1)
1. Create a free Firebase project and register Android package `com.sanka.app`.
2. Copy the Firebase Service Account JSON to `/opt/sanka/deploy/secrets/fcm-service-account.json` (`sudo chown 10001:10001 ... && sudo chmod 600 ...`).
3. Set `FCM_PROJECT_ID` and `FCM_CREDENTIALS_FILE=/run/secrets/fcm-service-account.json` in `deploy/.env` and restart `sanka-api`.

---

## Updating & Backups

```bash
# Pull latest changes & rebuild
cd /opt/sanka
git pull
cd deploy && docker compose up -d --build

# Database backup
docker compose exec -T postgres pg_dump -U sanka sanka | gzip -9 > "sanka-backup-$(date +%F).sql.gz"
```
