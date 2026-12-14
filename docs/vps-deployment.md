# Deploying Sanka Backend on Your VPS with Docker

## Prerequisites
- A Linux VPS (Ubuntu 22.04/24.04 or Debian 12+, 1 vCPU / 1 GB RAM minimum)
- Docker Engine + Docker Compose plugin (`docker compose version`)
- A domain/subdomain pointing an `A` (and optional `AAAA`) DNS record to your VPS public IP (e.g. `sanka.yourdomain.com`)
- Open firewall ports `80/tcp` and `443/tcp` (for automatic Let's Encrypt HTTPS via Caddy)

## Step 1 — Clone & Configure Environment

```bash
git clone https://github.com/Doomtrain14/sanka.git
cd sanka/deploy
cp .env.example .env
```

Edit `deploy/.env` and set strong random values:
```bash
# Generate secrets cleanly:
openssl rand -hex 32   # use for JWT_SECRET
openssl rand -hex 24   # use for POSTGRES_PASSWORD and REDIS_PASSWORD
```

Set:
- `SANKA_DOMAIN=sanka.yourdomain.com`
- `PUBLIC_BASE_URL=https://sanka.yourdomain.com`
- `LOCATION_RETENTION_DAYS=30` (default 30 days)

## Step 2 — Launch the Stack

```bash
cd sanka/deploy
docker compose up -d --build
```

Verify health:
```bash
docker compose ps
curl -s https://sanka.yourdomain.com/api/v1/system/status
# Expected: {"initialized":false,"version":"0.1.x"}
```

## Step 3 — Create the First Admin Account

1. Open the Sanka iOS or Android app and enter `https://sanka.yourdomain.com`.
2. Because `initialized` is `false`, Sanka opens **Create Admin Account**.
3. Once your Admin account is created, open registration closes automatically.
4. Open the **Admin** tab to generate expiring **User Creation Links** to invite friends.

## Optional — Enable APNs (iOS) & FCM (Android) Push Notifications

Sanka works immediately over WebSockets without push keys. To deliver bubble arrival/departure alerts while mobile apps are closed:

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
