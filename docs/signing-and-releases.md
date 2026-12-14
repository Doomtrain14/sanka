# GitHub Actions APK & IPA Builds, Signing & Releases

Sanka automatically compiles installable **Android `.apk`** and **iOS `.ipa`** builds in GitHub Actions without storing any keys or certificates in git.

## Out-of-the-Box Builds (Zero Secrets Needed)
Every push and pull request (and manual `workflow_dispatch`) produces downloadable workflow artifacts:
- **Android (`android.yml`)**: `Sanka-<version>-debug.apk` — directly installable on Android phones and tablets.
- **iOS (`ios.yml` on `macos-15`)**: `Sanka-<version>-unsigned.ipa` — ready for sideloading via AltStore, SideStore, Sideloadly, or TrollStore, or local re-signing.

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
| `APPLE_TEAM_ID` | 10-character Apple Developer Team ID |
| `APPLE_EXPORT_METHOD` | `ad-hoc`, `development`, or `app-store-connect` (defaults to `ad-hoc`) |

## Publishing a GitHub Release
Push a version tag (e.g. `git tag v0.1.1 && git push origin v0.1.1`) or run the **Release Mobile Builds** workflow manually from the Actions tab to attach compiled `.apk` and `.ipa` packages directly to a GitHub Release.
