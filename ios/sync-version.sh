#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
VERSION_FILE="${SCRIPT_DIR}/../VERSION"
PROJECT_YML="${SCRIPT_DIR}/project.yml"

VER="$(tr -d '[:space:]' < "${VERSION_FILE}")"
BUILD_NUM="${VER##*.}"
if [[ -n "${IOS_BUILD_NUMBER_SUFFIX:-}" ]]; then
    BUILD_NUM="${BUILD_NUM}.${IOS_BUILD_NUMBER_SUFFIX}"
fi

# Update MARKETING_VERSION and CURRENT_PROJECT_VERSION cleanly across macOS and Linux
python3 - <<PY
from pathlib import Path
import re

p = Path("${PROJECT_YML}")
text = p.read_text(encoding="utf-8")
text = re.sub(r'MARKETING_VERSION:\s*"?[0-9.]+"?', f'MARKETING_VERSION: "${VER}"', text)
text = re.sub(r'CURRENT_PROJECT_VERSION:\s*"?[0-9.]+"?', f'CURRENT_PROJECT_VERSION: "${BUILD_NUM}"', text)
p.write_text(text, encoding="utf-8")
print(f"Synced iOS project.yml to version ${VER} (build ${BUILD_NUM})")
PY
