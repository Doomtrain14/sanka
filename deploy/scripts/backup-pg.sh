#!/usr/bin/env bash
# Daily automated PostgreSQL/PostGIS backup script for Sanka Cloud.
# Add to root crontab on your VPS:
#   15 3 * * * /opt/sanka/deploy/scripts/backup-pg.sh >> /var/log/sanka-backup.log 2>&1
set -euo pipefail

DEPLOY_DIR="${DEPLOY_DIR:-$(cd "$(dirname "$0")/.." && pwd)}"
COMPOSE_FILE="${COMPOSE_FILE:-docker-compose.cloud.yml}"
BACKUP_DIR="${BACKUP_DIR:-/var/backups/sanka}"
KEEP_DAYS="${KEEP_DAYS:-14}"
RCLONE_REMOTE="${RCLONE_REMOTE:-}" # e.g. "r2:sanka-backups/postgres"

mkdir -p "$BACKUP_DIR"
STAMP="$(date -u +%Y-%m-%d_%H%M%S)"
OUT_FILE="${BACKUP_DIR}/sanka-${STAMP}.sql.gz"

cd "$DEPLOY_DIR"
docker compose -f "$COMPOSE_FILE" --env-file .env.cloud exec -T postgres \
  sh -c 'pg_dump -U "$POSTGRES_USER" "$POSTGRES_DB"' | gzip -9 > "$OUT_FILE"

echo "[$(date -u +%FT%TZ)] Created backup: $OUT_FILE ($(du -h "$OUT_FILE" | cut -f1))"

if [ -n "$RCLONE_REMOTE" ]; then
  rclone copy "$OUT_FILE" "$RCLONE_REMOTE"
  rclone delete --min-age "${KEEP_DAYS}d" "$RCLONE_REMOTE"
  echo "[$(date -u +%FT%TZ)] Uploaded to $RCLONE_REMOTE"
fi

find "$BACKUP_DIR" -name "sanka-*.sql.gz" -mtime +"$KEEP_DAYS" -delete
