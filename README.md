<p align="center">
  <img src="assets/store/banners/sanka-github-banner.png" width="100%" alt="Sanka — Private friend location sharing" />
</p>

<h1 align="center">Sanka</h1>
<p align="center">
  <strong>"Saan ka?"</strong> — Privacy-first, self-hosted &amp; cloud friend location tracking for iOS, iPadOS, Android phones, and tablets.
</p>

<p align="center">
  <img src="assets/store/iphone-6.9/01-live-map.png" width="18%" alt="Live Group Map" />
  <img src="assets/store/iphone-6.9/02-journey-replay.png" width="18%" alt="Journey Replay" />
  <img src="assets/store/iphone-6.9/03-member-stats.png" width="18%" alt="Member Insights" />
  <img src="assets/store/iphone-6.9/04-smart-bubbles.png" width="18%" alt="Bubble Map Spaces" />
  <img src="assets/store/iphone-6.9/05-privacy-first.png" width="18%" alt="Zero-Trust Privacy" />
</p>

---

## Key Features

- **First-User Admin & Invite-Only Accounts**: The first registered account becomes the server Admin. Public registration closes automatically afterward, and the Admin generates single-use expiring **user creation links** redeemable via a clean web signup page or inside the mobile apps. Used or expired links can be cleared in bulk or deleted one by one from **Settings → Admin Console**.
- **Zero-Trust Admin Privacy**: Admin accounts manage users and invites only. Admins **cannot** view any user's location, travel paths, or device info unless explicitly shared inside a mutual private group.
- **Strictly Private Groups & Granular Sharing**: Create independent private groups with consent-based invitations (username invite or expiring join code). Toggle sharing independently **per group** or pause globally with **Ghost Mode**.
- **Activity Recognition & Intuitive Path History**: Automatically detects walking, running, driving (bikes and transit count as driving) and stops using native `CoreMotion` (iOS) and `ActivityRecognitionClient` (Android). View color-coded routes on the map with stop pins for the whole history the server keeps; pick a journey to highlight it, see its top speed, and replay it as a time-lapse that follows the moving dot and lights up each activity as it plays. Pins that overlap merge into one shared pin as you zoom out and split again as you zoom in, and anyone on the move shows their current speed. Activities are grouped into journeys ("Home → SM North EDSA") with their walks, drives and stops underneath, and every stop or walk is named after your bubbles first, then the nearest establishment and area (history goes back as far as the admin's retention setting, 30 days by default, and is user-clearable anytime).
- **Bubble Map Spaces (Geofences)**: Visually place and resize personal private bubbles or group-shared places directly on the map for arrival and departure notifications via APNs, FCM, and live WebSockets.
- **Inbox, Alerts & Chat**: Each private group has a shared conversation for its current members. Use the message button on a member's map page for a direct chat instead. Press and hold a message to react, reply, copy, or delete, and use the composer pin button to share your location inline in chat. Mute any conversation to silence alerts without losing messages or unread counts. The inbox also keeps group invites, new members and bubble alerts.
- **Member app versions**: A member's detailed map page shows the last Sanka app version they reported, while location and device telemetry stay hidden when sharing is paused.
- **Member Pages & Device Telemetry**: Tap anyone to open their page: what they're doing and where, battery level and charging state, low-power mode, network type (Wi-Fi/5G/LTE/Offline), device model/OS, speed or how long they've been somewhere, when they last updated, distance from you, how long it takes to get to them (tap for Google Maps or Waze directions), today's and the month's distances in one table, how many times you hung out together or nearly met, and their journeys with small map previews, plus a floating button to message them.
- **Modern Adaptive UI**: Unified light/dark design system, aligned buttons, fluid spring/map animations, and tablet-native layouts (`NavigationSplitView` on iPadOS, `NavigationRail` + dual-pane sidebar on Android tablets).

## Repository Structure

```text
sanka/
├── VERSION                 # Shared major.minor.build version
├── assets/icon/            # Master vector & raster app icon sources
├── scripts/                # Build versioning & icon generation scripts
├── backend/                # Go API, WebSocket hub, PostGIS geofence engine & embedded web signup
├── android/                # Native Kotlin + Jetpack Compose + MapLibre phone & tablet app
├── ios/                    # Native SwiftUI + XcodeGen + MapLibre iPhone & iPad app
├── deploy/                 # Production Docker Compose (API + PostGIS + Redis; no bundled proxy)
├── docs/                   # Architecture, OpenAPI spec, Design System, VPS & signing guides
└── .github/workflows/      # CI/CD compiling Go tests, Android .apk, and iOS .ipa
```

## Quick Links

- [System Architecture & Privacy Model](./docs/architecture.md)
- [Design System & Tablet UX](./docs/design-system.md)
- [OpenAPI & WebSocket Specification](./docs/api-spec.yaml)
- [VPS Docker Deployment Guide (Self-Hosted)](./docs/vps-deployment.md)
- [Cloud Hosting & Scaling Guide (SaaS)](./docs/cloud-hosting-and-scaling.md)
- [Apple App Store Publishing Guide (Windows + GitHub Actions)](./docs/appstore-publishing.md)
- [Android APK & iOS IPA Signing & Releases](./docs/signing-and-releases.md)
