# Deploying Sanka Backend on Your VPS with Docker

Sanka's Docker Compose stack runs **locally on your VPS without a bundled reverse proxy** (`sanka-api` + PostgreSQL/PostGIS + Redis) so you can put it behind **NetBird Reverse Proxy** (or any existing reverse proxy) on any free port.

## Prerequisites
- A Linux VPS (Ubuntu 22.04/24.04 or Debian 12+, 1 vCPU / 1 GB RAM minimum)
- Docker Engine + Docker Compose plugin (`docker compose version`)
- An external reverse proxy such as **NetBird Reverse Proxy** pointing your chosen domain to Sanka's local bind address & port

## Step 1 — Clone & Configure Environment

```bash
git clone https://github.com/Doomtrain14/sanka.git
cd sanka/deploy
mkdir -p secrets
cp .env.example .env
```

Generate strong random secrets:
```bash
echo "JWT_SECRET=$(openssl rand -hex 32)"
echo "POSTGRES_PASSWORD=$(openssl rand -hex 24)"
echo "REDIS_PASSWORD=$(openssl rand -hex 24)"
```

Edit `deploy/.env` (`nano .env`):
- `SANKA_BIND_HOST`: `127.0.0.1` (default — local to the VPS; set to your NetBird peer IP `100.x.x.x` or `0.0.0.0` if NetBird forwards to the NetBird interface)
- `SANKA_PORT`: any free host port (default `8090` — avoids `80`, `443`, and `8080`; Postgres `5432` and Redis `6379` stay private inside Docker and never bind to your host)
- `PUBLIC_BASE_URL`: your public NetBird reverse-proxied URL (e.g. `https://sanka.yourdomain.com`), used when generating Admin user-creation invite links
- `LOCATION_RETENTION_DAYS`: `30` (default 30 days; also how far back path history goes in the apps)

## Step 2 — Launch the Stack

```bash
cd sanka/deploy
docker compose up -d --build
```

Verify locally on the VPS:
```bash
docker compose ps
curl -s http://127.0.0.1:8090/api/v1/system/status
# Expected: {"initialized":false,"version":"0.1.x"}
```

## Step 3 — Point NetBird Reverse Proxy to Sanka

In your NetBird Reverse Proxy configuration, route your domain (e.g. `https://sanka.yourdomain.com`) to `http://<SANKA_BIND_HOST>:<SANKA_PORT>` (e.g. `http://127.0.0.1:8090` or `http://<netbird-peer-ip>:8090`). Ensure WebSockets are allowed so `/api/v1/ws` streams live friend updates.

Verify externally:
```bash
curl -s https://sanka.yourdomain.com/api/v1/system/status
```

## Step 4 — Create the First Admin Account

1. Open the Sanka iOS or Android app and enter your `PUBLIC_BASE_URL` (e.g. `https://sanka.yourdomain.com`).
2. Because `initialized` is `false`, Sanka opens **Create Admin Account**.
3. Once your Admin account is created, open registration closes automatically.
4. Open **Settings → Admin Console** to generate expiring **User Creation Links** to invite friends (and clear used or expired ones later).

## Optional — Enable APNs (iOS) & FCM (Android) Push Notifications

Sanka works immediately over WebSockets without push keys: chats, group invites and bubble alerts arrive live while the app is open (and on Android while location sharing keeps Sanka running), and anything missed is waiting in the in-app Inbox. To also deliver them while the mobile apps are fully closed:

### Android (FCM HTTP v1)
1. Create a free Firebase project and register Android package `com.sanka.app`.
2. Download a Firebase Service Account JSON to `deploy/secrets/fcm-service-account.json` (gitignored).
3. Set `FCM_PROJECT_ID` and `FCM_CREDENTIALS_FILE=/run/secrets/fcm-service-account.json` in `deploy/.env` and mount `./secrets:/run/secrets:ro` in `docker-compose.yml`.

### iOS (APNs `.p8`)
1. In Apple Developer Portal → Keys, create an APNs key (`.p8`) and save to `deploy/secrets/AuthKey.p8` (gitignored).
2. Set `APNS_TEAM_ID`, `APNS_KEY_ID`, `APNS_BUNDLE_ID=com.sanka.app`, `APNS_KEY_FILE=/run/secrets/AuthKey.p8`, and `APNS_PRODUCTION=true` in `deploy/.env`.
3. Restart the API container: `docker compose up -d sanka-api`.

## Updating & Backups

```bash
# Pull latest changes & rebuild
cd sanka
git pull
cd deploy && docker compose up -d --build

# Database backup
docker compose exec -T postgres pg_dump -U sanka sanka > "sanka-backup-$(date +%F).sql"
```
