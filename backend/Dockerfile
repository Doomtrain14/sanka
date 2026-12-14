# syntax=docker/dockerfile:1

FROM golang:1.23-alpine AS builder

RUN apk add --no-cache ca-certificates tzdata

WORKDIR /src

COPY backend/ ./
# The version reported by /api/v1/system/status always comes from the repo's VERSION file,
# so a stale APP_VERSION in deploy/.env can no longer mislabel a fresh build.
COPY VERSION ./VERSION

RUN APP_VERSION="$(tr -d '[:space:]' < VERSION)" && go mod tidy && CGO_ENABLED=0 GOOS=linux go build \
    -trimpath \
    -ldflags="-s -w -X github.com/Doomtrain14/sanka/backend/internal/version.Version=${APP_VERSION}" \
    -o /out/sanka-server ./cmd/server

FROM alpine:3.21

RUN apk add --no-cache ca-certificates tzdata wget \
    && adduser -D -u 10001 sanka

WORKDIR /app
COPY --from=builder /out/sanka-server /app/sanka-server

USER sanka
EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=10s --retries=3 \
    CMD wget -qO- http://127.0.0.1:8080/healthz || exit 1

ENTRYPOINT ["/app/sanka-server"]
