# GitHub Actions APK & IPA Builds, Signing & Releases

Sanka automatically compiles installable **Android `.apk`** and **iOS `.ipa`** builds in GitHub Actions without storing any keys or certificates in git.

## Out-of-the-Box Builds (Zero Secrets Needed)
Every push and pull request (and manual `workflow_dispatch`) produces downloadable workflow artifacts:
- **Android (`android.yml`)**: `Sanka-<version>-debug.apk` — directly installable on Android phones and tablets.
- **iOS (`ios.yml` on `xcode-27`)**: `Sanka-<version>-unsigned.ipa` — ready for sideloading via AltStore, SideStore, Sideloadly, or TrollStore, or local re-signing.

## Optional Signed Release Builds via GitHub Secrets

Add any of these secrets in **GitHub Repository → Settings → Secrets and variables → Actions** to unlock signed release `.apk` and signed `.ipa` artifacts automatically:

### Android Signed Release APK
| Secret Name | Description |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | Base64-encoded `.jks` / `.keystore` file (`base64 -w 0 release.jks`) |
| `ANDROID_KEYSTORE_PASSWORD` | Keystore password |
| `ANDROID_KEY_ALIAS` | Key alias inside the keystore |
| `ANDROID_KEY_PASSWORD` | Key password |
| `ANDROID_GOOGLE_SERVICES_JSON_BASE64` | *(Optional)* Base64-encoded `google-services.json` for FCM push notifications |

### iOS Signed IPA (Ad-Hoc, Development, or App Store)
| Secret Name | Description |
|---|---|
| `APPLE_CERT_P12_BASE64` | Base64-encoded `.p12` Apple Distribution/Development certificate |
| `APPLE_CERT_PASSWORD` | Password used when exporting the `.p12` |
| `APPLE_PROVISIONING_PROFILE_BASE64` | Base64-encoded `.mobileprovision` matching `com.sanka.app` |
| `APPLE_LOCATION_PROFILE_BASE64` | Optional: separate matching profile for `<host bundle ID>.LocationPush` |
| `APPLE_TEAM_ID` | 10-character Apple Developer Team ID |
| `APPLE_EXPORT_METHOD` | `ad-hoc`, `development`, or `app-store-connect` (defaults to `ad-hoc`) |

### Optional iOS location pushes

Unsigned builds and signed builds without `APPLE_LOCATION_PROFILE_BASE64` use the base [XcodeGen project](../ios/project.yml). They can answer [one-time requests](./architecture.md#one-time-ios-member-refresh) only while connected. This does not change ordinary tracking or alert notifications.

To let iOS run a responder while the host app is not running:

1. Enable **Push Notifications** and [Location Push Service Extension](https://developer.apple.com/documentation/bundleresources/entitlements/com.apple.developer.location.push) on the host App ID. Register `<host bundle ID>.LocationPush` as a separate explicit App ID.
2. Assign App Group `group.<host bundle ID>.location-refresh` to **both** IDs. Generate separate provisioning profiles with the same team, signing certificate and distribution method. Replace the host profile secret and set `APPLE_LOCATION_PROFILE_BASE64` to the base64-encoded extension profile. Use the resolved `APPLE_BUNDLE_ID`, not the default if overridden.
3. Configure the server's token-based APNs credentials (`APNS_TEAM_ID`, `APNS_KEY_ID`, `APNS_KEY_FILE`), `APNS_PRODUCTION` for the signing environment and `APNS_BUNDLE_ID` for the **host**. The server appends `.location-query` and uses a separate location token. Deploy the server migration before enabling clients.

The [signing helper](../ios/configure-location-push.sh) applies the host entitlements and [extension overlay](../ios/project-location.yml) only during signed archiving. Inspect the archive for `Sanka.app/PlugIns/SankaLocationPush.appex`, matching versions and build numbers, distinct bundle IDs and profiles, and the shared App Group. Only the protected consent record and limited installation credential are shared with the extension.

Verify with two consenting iPhones: enable requests on the sharing device, lock it, then open the viewer's map with an old report. Compare the recorded times, not just the push acknowledgment. Repeat with the socket-only build, no connection, sharing paused, permission reduced and requests disabled. Confirm no extra journeys or place alerts. [Apple limits location pushes](https://developer.apple.com/documentation/corelocation/creating-a-location-push-service-extension); even correctly signed devices may not respond.

## Publishing a GitHub Release
Push a version tag (e.g. `git tag v0.1.1 && git push origin v0.1.1`) or run the **Release Mobile Builds** workflow manually from the Actions tab to attach compiled `.apk` and `.ipa` packages directly to a GitHub Release.
