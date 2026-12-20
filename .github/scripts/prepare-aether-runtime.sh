#!/usr/bin/env bash
set -euo pipefail

# Aether GPL-3.0 runtime assets pinned to an immutable upstream commit.
# Each download is verified against the Git blob SHA recorded in that commit.
readonly AETHER_COMMIT="734b4e8b3ce5e8bd40cfa8e548046270ea5832d9"
readonly AETHER_BASE="https://raw.githubusercontent.com/Zhou-Shilin/Aether/${AETHER_COMMIT}"
readonly DEST="app/src/main/assets/runtimes/alpine/arm64-v8a"

mkdir -p "${DEST}"

download_verified() {
  local source_path="$1"
  local expected_blob="$2"
  local output="${DEST}/${source_path##*/}"

  curl --fail --location --silent --show-error --retry 3 \
    "${AETHER_BASE}/app/src/main/assets/runtimes/alpine/arm64-v8a/${source_path##*/}" \
    --output "${output}"

  local actual_blob
  actual_blob="$(git hash-object "${output}")"
  if [[ "${actual_blob}" != "${expected_blob}" ]]; then
    echo "Integrity check failed for ${output}: expected ${expected_blob}, got ${actual_blob}" >&2
    rm -f "${output}"
    exit 1
  fi
}

download_verified "libtalloc.so.2" "9e0ca31673d7fc565a178ee07dd58c3c23e6fed9"
download_verified "loader.bin" "f123455e5037a5d49e0d64c9b330949ff64e4d25"
download_verified "proot.bin" "b13604d30696418b56f75f7e1f85aa3a819e9a3f"
download_verified "rootfs.tar.gz" "02b4d0a79c64dbc336e8bb2b4a0eb590f8457e2b"

echo "Verified pinned Aether ARM64 Alpine runtime assets:"
ls -lh "${DEST}"
