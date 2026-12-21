#!/usr/bin/env bash
# Sourced by the signed archive steps only. The default project remains sideloadable.
set -euo pipefail
LOCATION_PROFILE_NAME=""

verify_location_push_archive() {
    [[ -n "$LOCATION_PROFILE_NAME" ]] || return 0
    python3 - "$RUNNER_TEMP/Sanka.xcarchive/Products/Applications/Sanka.app" "$EFFECTIVE_BUNDLE_ID" <<'PY'
from pathlib import Path
import plistlib, subprocess, sys

app, bundle = Path(sys.argv[1]), sys.argv[2]
group = f"group.{bundle}.location-refresh"
version = None
for target, expected in [(app, bundle), (app / "PlugIns/SankaLocationPush.appex", bundle + ".LocationPush")]:
    info = plistlib.loads((target / "Info.plist").read_bytes())
    if info["CFBundleIdentifier"] != expected or info["SankaRefreshGroup"] != group:
        sys.exit(f"Incorrect location push identifiers in {target.name}")
    current = (info["CFBundleShortVersionString"], info["CFBundleVersion"])
    if version is not None and version != current:
        sys.exit("Location extension and app versions differ")
    version = current
    entitlements = plistlib.loads(subprocess.check_output(["codesign", "-d", "--entitlements", "-", str(target)]))
    if group not in entitlements.get("com.apple.security.application-groups", []):
        sys.exit(f"Missing shared location App Group in {target.name}")
    if target == app and not (entitlements.get("com.apple.developer.location.push") and entitlements.get("aps-environment")):
        sys.exit("Signed app is missing location push or APNs entitlements")
PY
}

if [[ -z "${APPLE_LOCATION_PROFILE_BASE64:-}" ]]; then
    echo "No location extension profile; using connected-only location requests."
    return
fi

extension_id="${EFFECTIVE_BUNDLE_ID}.LocationPush"
group="group.${EFFECTIVE_BUNDLE_ID}.location-refresh"
profile="$RUNNER_TEMP/location.mobileprovision"
echo "$APPLE_LOCATION_PROFILE_BASE64" | base64 --decode > "$profile"
extension_xml="$(security cms -D -i "$profile")"
buddy=/usr/libexec/PlistBuddy
if ! grep -Fq "$group" <<< "$PROFILE_XML" || ! grep -Fq "$group" <<< "$extension_xml" ||
   ! grep -Fq ".$extension_id</string>" <<< "$extension_xml"; then
    echo "::error::Location push requires matching app and extension profiles with shared App Group '$group' and extension bundle ID '$extension_id'."
    exit 1
fi
if ! grep -Fq "com.apple.developer.location.push" <<< "$PROFILE_XML"; then
    echo "::warning::Host profile does not yet include com.apple.developer.location.push; skipping SankaLocationPush.appex (using silent APNs background push fallback) until Apple approves the entitlement and the host profile is regenerated."
    return
fi
uuid="$("$buddy" -c 'Print :UUID' /dev/stdin <<< "$extension_xml")"
LOCATION_PROFILE_NAME="$("$buddy" -c 'Print :Name' /dev/stdin <<< "$extension_xml")"
cp "$profile" "$HOME/Library/MobileDevice/Provisioning Profiles/${uuid}.mobileprovision"
"$buddy" -c "Add :provisioningProfiles:${extension_id} string ${LOCATION_PROFILE_NAME}" "$RUNNER_TEMP/ExportOptions.plist"
entitlements=ios/Sanka/Sanka.entitlements
"$buddy" -c "Add :com.apple.developer.location.push bool true" "$entitlements"
"$buddy" -c "Add :com.apple.security.application-groups array" "$entitlements"
"$buddy" -c "Add :com.apple.security.application-groups:0 string $group" "$entitlements"
(cd ios && xcodegen generate --spec project-location.yml)
