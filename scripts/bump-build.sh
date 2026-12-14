#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
VERSION_FILE="${REPO_ROOT}/VERSION"

if [[ ! -f "${VERSION_FILE}" ]]; then
  echo "VERSION file not found at ${VERSION_FILE}" >&2
  exit 1
fi

RAW="$(tr -d '[:space:]' < "${VERSION_FILE}")"
if [[ ! "${RAW}" =~ ^([0-9]+)\.([0-9]+)\.([0-9]+)$ ]]; then
  echo "Invalid VERSION format '${RAW}'. Expected major.minor.build (e.g. 0.1.0)." >&2
  exit 1
fi

MAJOR="${BASH_REMATCH[1]}"
MINOR="${BASH_REMATCH[2]}"
BUILD="${BASH_REMATCH[3]}"

if [[ "${1:-}" == "--read-only" ]]; then
  echo "${MAJOR}.${MINOR}.${BUILD}"
  exit 0
fi

BUILD=$((BUILD + 1))
NEXT="${MAJOR}.${MINOR}.${BUILD}"
printf "%s\n" "${NEXT}" > "${VERSION_FILE}"
echo "${NEXT}"
