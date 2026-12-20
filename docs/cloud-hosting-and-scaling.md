# Hosting & Scaling Sanka Cloud (Commercial SaaS Guide)

This guide covers server specs, one-command production deployment, automated backups, and scaling triggers when running your own **Sanka Cloud** backend for App Store and Google Play users.

> Self-hosters running private invite-only instances should continue using [`vps-deployment.md`](./vps-deployment.md) and [`deploy/docker-compose.yml`](../deploy/docker-compose.yml).

---

## 1. Recommended Server Specs by User Tier

Sanka's backend (`sanka-api`) is a single Go binary with low CPU/RAM overhead. **PostgreSQL + PostGIS RAM and NVMe IOPS** are the primary scaling dimensions (~1,000–1,500 GPS/heartbeat points/user/day ≈ **10–15 MB/user** for 30 days of Pro history; **~1.5 MB/user** for 3 days of Free history).

| Stage | Active Users | Recommended Spec | Estimated Cost |
|---|---|---|---|
| **Stage 1: Launch / MVP** | 0 – 1,000 | **1 VPS**: 2 vCPU, **4 GB RAM**, 80 GB NVMe SSD (Hetzner Cloud CPX21, DigitalOcean, Vultr, or AWS Lightsail — pick the region closest to your users, e.g. Singapore for PH/SEA) + Cloudflare R2 daily backups | **$6 – $15 / mo** |
| **Stage 2: Growth** | 1,000 – 10,000 | **4 vCPU, 8–16 GB RAM, 160–320 GB NVMe** (or split App VPS + Managed PostGIS + Redis). Partition `location_points` by week/month and move user avatars to Cloudflare R2/S3. | **$25 – $90 / mo** |
| **Stage 3: Scale** | 10,000+ | 2+ stateless `sanka-api` nodes behind a Load Balancer (Redis Pub/Sub already fans out WebSockets across instances), Managed PostGIS primary + read replica, R2/S3 media, dedicated regional geocoder & map tiles. | **$150+ / mo** |

---

## 2. Launch Sanka Cloud on a Fresh Ubuntu/Debian VPS

```bash
# 1. Install Docker Engine & Compose plugin, then clone Sanka
git clone https://github.com/Doomtrain14/sanka.git /opt/sanka
cd /opt/sanka/deploy
mkdir -p secrets

# 2. Configure production cloud environment
cp .env.cloud.example .env.cloud
nano .env.cloud
# Set SANKA_DOMAIN, strong POSTGRES_PASSWORD / REDIS_PASSWORD / JWT_SECRET,
# APPLE_BUNDLE_ID, APNS_TEAM_ID, APNS_KEY_ID, and SUPPORT_EMAIL.

# 3. Place your Apple APNs key at deploy/secrets/AuthKey.p8
chmod 600 secrets/AuthKey.p8

# 4. Point DNS A/AAAA record for SANKA_DOMAIN to your VPS IP, then start the stack:
docker compose -f docker-compose.cloud.yml --env-file .env.cloud up -d --build
```

Verify TLS, cloud registration mode, and legal pages:
```bash
curl -s https://api.yourdomain.com/api/v1/system/status
# Expected: {"billing_enabled":true,"initialized":false,"privacy_url":"...","registration_mode":"open",...}
```

### Enable Daily Off-Server Backups (Cloudflare R2 / S3)
1. Install `rclone` and configure an `r2` remote pointing to a private Cloudflare R2 bucket (10 GB free tier).
2. Add a daily cron job:
   ```bash
   chmod +x /opt/sanka/deploy/scripts/backup-pg.sh
   (crontab -l 2>/dev/null; echo "15 3 * * * RCLONE_REMOTE=r2:sanka-backups/postgres /opt/sanka/deploy/scripts/backup-pg.sh >> /var/log/sanka-backup.log 2>&1") | crontab -
   ```

---

## 2B. Launch Sanka Cloud Locally Behind NetBird Reverse Proxy (6 vCPU / 12 GB RAM / 200 GB SSD)

If you already run **NetBird Reverse Proxy** (or Cloudflare Tunnel / Nginx / Traefik) to terminate TLS, use [`deploy/docker-compose.cloud-local.yml`](../deploy/docker-compose.cloud-local.yml). It omits Caddy (avoiding port 80/443 conflicts), binds `sanka-api` locally on `${SANKA_BIND_HOST:-127.0.0.1}:${SANKA_PORT:-8090}`, keeps PostgreSQL and Redis private inside Docker, and defaults to **6 vCPU / 12 GB RAM / 200 GB SSD** tuning (`shared_buffers=3GB`, `effective_cache_size=8GB`, `work_mem=16MB`, `maintenance_work_mem=512MB`, `max_connections=200`, `DB_MAX_CONNS=50`, Redis `1gb`).

```bash
# 1. On a fresh Ubuntu 24.04 / Debian 12 VPS, install Docker Engine & Compose plugin
curl -fsSL https://get.docker.com | sh
sudo usermod -aG docker "$USER"

# 2. Harden host firewall (allow SSH + NetBird only; never expose 8090/5432/6379 publicly)
sudo ufw default deny incoming
sudo ufw default allow outgoing
sudo ufw allow OpenSSH
sudo ufw enable

# 3. Clone Sanka & create .env.cloud
sudo git clone https://github.com/Doomtrain14/sanka.git /opt/sanka
cd /opt/sanka/deploy
mkdir -p secrets
cp .env.cloud.example .env.cloud

# Generate strong secrets:
echo "JWT_SECRET=$(openssl rand -hex 32)"
echo "POSTGRES_PASSWORD=$(openssl rand -hex 24)"
echo "REDIS_PASSWORD=$(openssl rand -hex 24)"

# 4. Edit .env.cloud:
#    - SANKA_DOMAIN=api.yourdomain.com
#    - SANKA_BIND_HOST=127.0.0.1 (or your NetBird peer IP 100.x.x.x if forwarding over NetBird)
#    - SANKA_PORT=8090
#    - REGISTRATION_MODE=open, BILLING_ENABLED=true
#    - Paste generated JWT_SECRET / POSTGRES_PASSWORD / REDIS_PASSWORD
#    - Set APPLE_BUNDLE_ID, SUPPORT_EMAIL, APNs/FCM keys, and OAuth client IDs (below)
nano .env.cloud

# 5. Place push keys (optional but recommended for cloud users)
chmod 600 secrets/AuthKey.p8                 # Apple APNs .p8
# chmod 600 secrets/fcm-service-account.json # Optional Android FCM HTTP v1

# 6. Build and launch the tuned cloud stack
docker compose -f docker-compose.cloud-local.yml --env-file .env.cloud up -d --build
```

Verify locally on the VPS:
```bash
docker compose -f docker-compose.cloud-local.yml --env-file .env.cloud ps
curl -s http://127.0.0.1:8090/api/v1/system/status
# Expected: {"billing_enabled":true,"initialized":false,"oauth_providers":[...],"registration_mode":"open",...}
```

### Point NetBird Reverse Proxy to Sanka Cloud
1. Route `https://api.yourdomain.com` → `http://<SANKA_BIND_HOST>:8090` (e.g. `http://127.0.0.1:8090` or `http://<netbird-peer-ip>:8090`).
2. Ensure **WebSockets** are enabled so `/api/v1/ws` streams live friend locations & chat updates.
3. Ensure `X-Forwarded-For` / `X-Real-IP` headers are forwarded so per-IP auth rate limiting sees real user IPs rather than your proxy IP.
4. Verify externally:
   ```bash
   curl -s https://api.yourdomain.com/api/v1/system/status
   curl -sI https://api.yourdomain.com/privacy
   ```

### Enable Daily Off-Server Backups (Cloudflare R2 / S3)
```bash
chmod +x /opt/sanka/deploy/scripts/backup-pg.sh
(crontab -l 2>/dev/null; echo "15 3 * * * COMPOSE_FILE=docker-compose.cloud-local.yml RCLONE_REMOTE=r2:sanka-backups/postgres /opt/sanka/deploy/scripts/backup-pg.sh >> /var/log/sanka-backup.log 2>&1") | crontab -
```

---

## 2C. Configure Sign in with Apple & Sign in with Google

Sanka Cloud verifies Apple and Google OIDC ID tokens directly against Apple's and Google's public JWKS keys (no third-party auth SaaS required) and advertises enabled providers in `/api/v1/system/status`.

### Apple ID (iOS — required by App Store Guideline 4.8 whenever Google Sign-In is offered)
1. In **Apple Developer Portal → Identifiers → your App ID (`com.sanka.app`)**, enable **Sign in with Apple**.
2. Regenerate your App Store Provisioning Profile and update the `APPLE_PROVISIONING_PROFILE_BASE64` GitHub secret.
3. In `deploy/.env.cloud`, set:
   ```env
   APPLE_OAUTH_ENABLED=true
   APPLE_OAUTH_CLIENT_IDS=com.sanka.app
   ```

### Google Sign-In (Android & iOS)
1. In **Google Cloud Console → APIs & Services → Credentials**, create OAuth 2.0 Client IDs:
   - **Web application** client ID → copy as `GOOGLE_WEB_CLIENT_ID` (used by Android Jetpack Credential Manager and server audience validation).
   - **Android** client ID → package name `com.sanka.app` + your release/Play App Signing SHA-1 fingerprint.
   - **iOS** client ID → Bundle ID `com.sanka.app` (pass as `GOOGLE_IOS_CLIENT_ID` in GitHub Actions secrets when building iOS).
2. In `deploy/.env.cloud`, set:
   ```env
   GOOGLE_WEB_CLIENT_ID=<web-client-id>.apps.googleusercontent.com
   GOOGLE_OAUTH_CLIENT_IDS=<web-client-id>.apps.googleusercontent.com,<ios-client-id>.apps.googleusercontent.com
   ```
3. Restart `sanka-api` and confirm `"oauth_providers":["apple","google"]` appears in `GET /api/v1/system/status`.

---

## 3. Commercial Third-Party Service Migration Triggers

Out of the box, Sanka caches geocoding results (`place_cache`) and drive ETAs (10-minute cell cache), which keeps upstream requests very low at launch. As your user base grows past ~500–1,000 active users, replace the public community endpoints so you never hit rate limits or violate fair-use policies:

1. **Geocoding (`GEOCODER_PHOTON_URL` / `GEOCODER_NOMINATIM_URL`)**:
   - Public Nominatim strictly caps traffic at 1 req/sec and disallows heavy commercial apps.
   - **Recommended upgrade**: Self-host **Photon** for your target region (e.g., Philippines / Southeast Asia extract runs comfortably on a 4–8 GB RAM box) or swap to a paid API (Geoapify / LocationIQ / Stadia Maps).
2. **Routing (`ROUTER_OSRM_URL`)**:
   - iOS uses Apple Maps (`MKDirections`) for live-traffic ETAs; `ROUTER_OSRM_URL` is primarily used by Android.
   - **Recommended upgrade**: Run a regional **OSRM** or **Valhalla** Docker container alongside your stack.
3. **Map Tiles (`tiles.openfreemap.org`)**:
   - OpenFreeMap is generous for early growth. Once paid users ramp up, host **Protomaps PMTiles** on **Cloudflare R2** (near-zero egress cost) or move to Stadia Maps / MapTiler.

---

## 4. Database Scaling Playbook (1,000+ Active Users)

When `location_points` exceeds ~20–30 million rows:
- Convert `location_points` into a **monthly or weekly range-partitioned table** on `recorded_at` so retention purges run `DROP TABLE location_points_YYYY_MM` instantaneously instead of vacuum-heavy `DELETE` sweeps.
- Move `user_avatars` blobs out of PostgreSQL into Cloudflare R2 / S3 with CDN caching.
- Tune PostgreSQL `shared_buffers` (~25% of RAM) and `effective_cache_size` (~50–65% of RAM) when upgrading VPS tiers.
