#!/usr/bin/env python3
"""Sanitize embedded iOS frameworks inside a built .app bundle before IPA packaging.

Fixes upstream MapLibre XCFramework Info.plist metadata where the arm64 device slice
declares CFBundleSupportedPlatforms=['iPhoneSimulator'] / DTPlatformName='iphonesimulator',
normalizes file permissions, and prunes unused .lproj bundles for faster sideloading.
"""

from __future__ import annotations

import os
import pathlib
import plistlib
import shutil
import sys


def sanitize_app(app_dir: pathlib.Path) -> None:
    app_plist_path = app_dir / "Info.plist"
    if not app_plist_path.exists():
        raise FileNotFoundError(f"App Info.plist not found: {app_plist_path}")
    app_plist = plistlib.loads(app_plist_path.read_bytes())

    # Remove any stale app-level _CodeSignature for clean re-signing
    app_sig = app_dir / "_CodeSignature"
    if app_sig.exists():
        shutil.rmtree(app_sig, ignore_errors=True)

    fw_dir = app_dir / "Frameworks"
    if fw_dir.exists():
        for fw in sorted(fw_dir.glob("*.framework")):
            # Prune unused non-English localizations so sideloaders hash & upload far fewer files
            for lproj in fw.glob("*.lproj"):
                if lproj.name not in ("en.lproj", "Base.lproj"):
                    shutil.rmtree(lproj, ignore_errors=True)

            sig = fw / "_CodeSignature"
            if sig.exists():
                shutil.rmtree(sig, ignore_errors=True)

            plist_path = fw / "Info.plist"
            exec_name = fw.stem
            if plist_path.exists():
                pl = plistlib.loads(plist_path.read_bytes())
                exec_name = pl.get("CFBundleExecutable", fw.stem)
                pl["CFBundleSupportedPlatforms"] = ["iPhoneOS"]
                pl["DTPlatformName"] = "iphoneos"
                for key in (
                    "DTPlatformVersion",
                    "DTPlatformBuild",
                    "DTSDKName",
                    "DTSDKBuild",
                    "DTXcode",
                    "DTXcodeBuild",
                    "BuildMachineOSBuild",
                ):
                    if key in app_plist:
                        pl[key] = app_plist[key]
                if pl.get("NSPrincipalClass") == "":
                    del pl["NSPrincipalClass"]
                plist_path.write_bytes(plistlib.dumps(pl, fmt=plistlib.FMT_BINARY))

            for f in fw.rglob("*"):
                if f.is_file():
                    os.chmod(f, 0o755 if f.name == exec_name else 0o644)

    ml_plist = fw_dir / "MapLibre.framework" / "Info.plist"
    if ml_plist.exists():
        verified = plistlib.loads(ml_plist.read_bytes())
        assert verified.get("CFBundleSupportedPlatforms") == ["iPhoneOS"], f"Unexpected platforms: {verified}"
        assert verified.get("DTPlatformName") == "iphoneos", f"Unexpected DTPlatformName: {verified}"
        print("Verified MapLibre.framework/Info.plist targets iPhoneOS cleanly.")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        print("Usage: sanitize-ipa.py <path/to/Sanka.app>", file=sys.stderr)
        sys.exit(2)
    sanitize_app(pathlib.Path(sys.argv[1]))
