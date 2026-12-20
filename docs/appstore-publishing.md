# Publishing Sanka to the Apple App Store (From Windows + GitHub Actions)

You do **not** need to own a Mac to publish Sanka to the Apple App Store. Every certificate conversion can be done with OpenSSL on Windows, and [`.github/workflows/appstore.yml`](../.github/workflows/appstore.yml) compiles, signs, tests, and uploads directly to **TestFlight / App Store Connect** on GitHub's `macos-latest` runners.

---

## 1. Enroll in the Apple Developer Program

1. Sign in at [developer.apple.com/programs](https://developer.apple.com/programs/) with an Apple Account that has Two-Factor Authentication enabled.
2. Enroll ($99/year):
   - **Individual**: Fastest approval; lists your personal legal name as the seller.
   - **Organization**: Requires a registered business entity and a free D-U-N-S number; lists your company/brand name.
3. Once approved, enroll immediately in the **App Store Small Business Program** so Apple's commission on subscriptions is **15%** instead of 30% (up to $1M/year in proceeds).
4. In **App Store Connect → Business**, sign the **Paid Applications Agreement**, add your bank account, and submit tax forms.

---

## 2. Create Your Apple Distribution Certificate `.p12` on Windows (No Mac Needed)

Run these commands in PowerShell (with `openssl` installed — e.g. from Git for Windows or Strawberry Perl):

```powershell
mkdir C:\sanka-apple-certs
cd C:\sanka-apple-certs

# 1. Generate a 2048-bit private key and Certificate Signing Request (CSR)
openssl genrsa -out ios_distribution.key 2048
openssl req -new -key ios_distribution.key -out CertificateSigningRequest.certSigningRequest `
  -subj "/emailAddress=you@yourdomain.com/CN=Sanka Distribution/C=US"
```

1. Open **Apple Developer Portal → Certificates, Identifiers & Profiles → Certificates → +**.
2. Choose **Apple Distribution**, upload `CertificateSigningRequest.certSigningRequest`, and download `distribution.cer` into `C:\sanka-apple-certs`.
3. Convert `.cer` + `.key` into a password-protected `.p12` file:

```powershell
openssl x509 -in distribution.cer -inform DER -out distribution.pem -outform PEM
openssl pkcs12 -export -inkey ios_distribution.key -in distribution.pem -out sanka-dist.p12
# Choose a strong password and save it for APPLE_CERT_PASSWORD
```

> Never commit `ios_distribution.key`, `sanka-dist.p12`, or `.p8` keys to Git. Store backups in a password manager.

---

## 3. Register App ID, Provisioning Profile & Keys

### A. App ID (Identifier)
1. **Developer Portal → Identifiers → + → App IDs → App**.
2. Register your Bundle ID (try `com.sanka.app`; if already taken globally, pick a domain you own such as `com.<yourdomain>.sanka`).
3. Enable capabilities:
   - **Push Notifications**
   - **In-App Purchase**
   - *(Optional)* **Associated Domains** (for Universal Links)

### B. App Store Provisioning Profile
1. **Developer Portal → Profiles → + → Distribution → App Store Connect**.
2. Select your App ID and your **Apple Distribution** certificate.
3. Name it `Sanka App Store` and download `Sanka_App_Store.mobileprovision`.

For one-time location requests while the app is not running, follow the [location push signing steps](./signing-and-releases.md#optional-ios-location-pushes) **before** creating profiles. Enable the host capability, share the App Group with the `.LocationPush` extension and generate a separate App Store profile for each. Without the extension, requests require a connected app.

### C. APNs Push Notification Key (`.p8`) — for Sanka Cloud Server
1. **Developer Portal → Keys → +**.
2. Enable **Apple Push Notifications service (APNs)** (Production).
3. Download `AuthKey_<KEY_ID>.p8` (one-time download!) and note your **Key ID** and **Team ID**.
4. Copy `AuthKey_<KEY_ID>.p8` to `deploy/secrets/AuthKey.p8` on your Cloud VPS.

### D. App Store Connect API Key (`.p8`) — for Automated TestFlight Upload
1. **App Store Connect → Users and Access → Integrations → App Store Connect API → +**.
2. Role: **App Manager**.
3. Download `AuthKey_<ASC_KEY_ID>.p8` and note both the **Key ID** and **Issuer ID**.

---

## 4. Configure GitHub Actions Secrets

Encode the three binary files to single-line base64 in PowerShell:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("C:\sanka-apple-certs\sanka-dist.p12")) | Set-Clipboard
# Paste into APPLE_CERT_P12_BASE64

[Convert]::ToBase64String([IO.File]::ReadAllBytes("C:\sanka-apple-certs\Sanka_App_Store.mobileprovision")) | Set-Clipboard
# Paste into APPLE_PROVISIONING_PROFILE_BASE64

[Convert]::ToBase64String([IO.File]::ReadAllBytes("C:\sanka-apple-certs\AuthKey_<ASC_KEY_ID>.p8")) | Set-Clipboard
# Paste into ASC_PRIVATE_KEY_P8_BASE64
```

Add these secrets under **GitHub Repo → Settings → Secrets and variables → Actions**:

| Secret Name | Value |
|---|---|
| `APPLE_CERT_P12_BASE64` | Base64 of `sanka-dist.p12` |
| `APPLE_CERT_PASSWORD` | Password chosen when exporting `.p12` |
| `APPLE_PROVISIONING_PROFILE_BASE64` | Base64 of `Sanka_App_Store.mobileprovision` |
| `APPLE_LOCATION_PROFILE_BASE64` | Optional: base64 of the separate `.LocationPush` App Store provisioning profile |
| `APPLE_TEAM_ID` | 10-character Apple Developer Team ID |
| `APPLE_BUNDLE_ID` | Registered Bundle ID (e.g. `com.sanka.app` or `com.yourdomain.sanka`) |
| `SANKA_CLOUD_URL` | Your production Cloud API URL (e.g. `https://api.sanka.app`) |
| `ASC_KEY_ID` | App Store Connect API Key ID |
| `ASC_ISSUER_ID` | App Store Connect API Issuer ID |
| `ASC_PRIVATE_KEY_P8_BASE64` | Base64 of App Store Connect `.p8` key |

---

## 5. Create the App & Subscriptions in App Store Connect

1. **App Store Connect → Apps → + → New App**:
   - Platform: **iOS**
   - Bundle ID: your registered Bundle ID
   - Primary Language, App Name (`Sanka`), SKU (`sanka-ios`)
2. **Subscriptions → Create Subscription Group (`Sanka Pro`)** and add 4 auto-renewable subscriptions matching [`StoreKitManager.swift`](../ios/Sanka/Core/Billing/StoreKitManager.swift):
   - `sanka.pro.monthly` — Sanka Pro Individual (1 Month, suggested $2.99)
   - `sanka.pro.yearly` — Sanka Pro Individual (1 Year, suggested $24.99)
   - `sanka.circle.monthly` — Sanka Circle Pass (1 Month, suggested $4.99 — unlocks Pro for 1 group up to 6 members)
   - `sanka.circle.yearly` — Sanka Circle Pass (1 Year, suggested $39.99)
3. **App Information → App Store Server Notifications**:
   - Production Server URL: `https://api.<yourdomain>/api/v1/billing/apple/webhook` (Version 2)
   - Sandbox Server URL: `https://api.<yourdomain>/api/v1/billing/apple/webhook` (Version 2)
4. **App Privacy (Nutrition Labels)**:
   - Linked to User, Not Used for Tracking: **Precise Location**, **User ID**, **Fitness (Motion Activity)**, **Other User Content (Chat/Photos)**, **Device ID**.
5. **URLs**:
   - Privacy Policy URL: `https://api.<yourdomain>/privacy`
   - Support URL: `https://api.<yourdomain>/support`
   - Terms of Use (in App Description): `https://api.<yourdomain>/terms`

---

## 6. Build, TestFlight & Submit

1. In GitHub → **Actions → App Store Connect & TestFlight Release → Run workflow**.
2. Wait ~10–15 minutes for Apple to process the uploaded build in **App Store Connect → TestFlight**.
3. Install the build on your iPhone/iPad via the **TestFlight** app and verify:
   - Default onboarding connects to Sanka Cloud & open sign-up works
   - Background location tracking & APNs push notifications arrive while the app is closed
   - StoreKit Sandbox purchase & Restore Purchases unlock Sanka Pro / Circle Pass
   - **Settings → Delete Account** permanently deletes a test account
4. In **App Store Connect → Distribution → iOS App**, attach the TestFlight build, upload the ready-to-use opaque RGB screenshots from `assets/store/iphone-6.9/` (`1320×2868`) and `assets/store/ipad-13/` (`2752×2064`) — plus release banners in `assets/store/banners/` (regenerate anytime with `python scripts/generate-store-assets.py`), add a demo account + background location explanation in **App Review Information**, and click **Add for Review**.
