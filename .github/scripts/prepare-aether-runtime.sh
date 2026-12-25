#!/usr/bin/env bash
set -euo pipefail

# Aether GPL-3.0 runtime assets and Pi bridge pinned to an immutable upstream commit.
# Every downloaded file is checked against its Git blob SHA from that exact commit.
readonly AETHER_COMMIT="734b4e8b3ce5e8bd40cfa8e548046270ea5832d9"
readonly AETHER_BASE="https://raw.githubusercontent.com/Zhou-Shilin/Aether/${AETHER_COMMIT}"
readonly ALPINE_DEST="app/src/main/assets/runtimes/alpine/arm64-v8a"
readonly JNI_DEST="app/src/main/jniLibs/arm64-v8a"
readonly BRIDGE_DEST="app/src/main/assets/pi-bridge"
readonly BRIDGE_WORK=".aether-pi-bridge-source"

download_verified() {
  local source_path="$1"
  local expected_blob="$2"
  local output="$3"
  mkdir -p "$(dirname "${output}")"
  local temporary="${output}.download"
  local downloaded=false
  local base
  for base in "${AETHER_BASE}" "https://github.com/Zhou-Shilin/Aether/raw/${AETHER_COMMIT}"; do
    if curl --fail --location --silent --show-error \
      --retry 5 --retry-all-errors --retry-delay 2 --retry-max-time 90 \
      "${base}/${source_path}" --output "${temporary}"; then
      mv "${temporary}" "${output}"
      downloaded=true
      break
    fi
    rm -f "${temporary}"
  done
  if [[ "${downloaded}" != true ]]; then
    echo "Unable to download ${source_path} from either pinned GitHub endpoint." >&2
    exit 1
  fi
  local actual_blob
  actual_blob="$(git hash-object "${output}")"
  if [[ "${actual_blob}" != "${expected_blob}" ]]; then
    echo "Integrity check failed for ${source_path}: expected ${expected_blob}, got ${actual_blob}" >&2
    rm -f "${output}"
    exit 1
  fi
}

mkdir -p "${ALPINE_DEST}"
download_verified "app/src/main/assets/runtimes/alpine/arm64-v8a/libtalloc.so.2" "9e0ca31673d7fc565a178ee07dd58c3c23e6fed9" "${ALPINE_DEST}/libtalloc.so.2"
download_verified "app/src/main/assets/runtimes/alpine/arm64-v8a/loader.bin" "f123455e5037a5d49e0d64c9b330949ff64e4d25" "${ALPINE_DEST}/loader.bin"
download_verified "app/src/main/assets/runtimes/alpine/arm64-v8a/proot.bin" "b13604d30696418b56f75f7e1f85aa3a819e9a3f" "${ALPINE_DEST}/proot.bin"
download_verified "app/src/main/assets/runtimes/alpine/arm64-v8a/rootfs.tar.gz" "02b4d0a79c64dbc336e8bb2b4a0eb590f8457e2b" "${ALPINE_DEST}/rootfs.tar.gz"

# Android 10+ blocks executing files from writable app data for modern target SDKs.
# Package PRoot as an extracted native-library payload; launch it via linker64.
mkdir -p "${JNI_DEST}"
cp "${ALPINE_DEST}/proot.bin" "${JNI_DEST}/libproot.so"
readelf -h "${JNI_DEST}/libproot.so" | grep -Eq 'Machine:.*AArch64' || {
  echo "Pinned PRoot payload is not an AArch64 ELF binary." >&2
  exit 1
}
{
  printf 'proot.sha256=%s\n' "$(sha256sum "${JNI_DEST}/libproot.so" | awk '{print $1}')"
  printf 'loader.sha256=%s\n' "$(sha256sum "${ALPINE_DEST}/loader.bin" | awk '{print $1}')"
  printf 'libtalloc.sha256=%s\n' "$(sha256sum "${ALPINE_DEST}/libtalloc.so.2" | awk '{print $1}')"
  printf 'rootfs.sha256=%s\n' "$(sha256sum "${ALPINE_DEST}/rootfs.tar.gz" | awk '{print $1}')"
} > "${ALPINE_DEST}/runtime-manifest.properties"

# Rebuild the exact Pi bridge used by Aether instead of trusting a prebuilt binary.
rm -rf "${BRIDGE_WORK}" "${BRIDGE_DEST}"
mkdir -p "${BRIDGE_WORK}"
download_verified "pi-bridge/package.json" "8b2ed58b2d2272343afec4f447df26f6040e416f" "${BRIDGE_WORK}/package.json"
download_verified "pi-bridge/package-lock.json" "3bfafae346c5fabe289c137d80c22e7046c4a7c9" "${BRIDGE_WORK}/package-lock.json"
download_verified "pi-bridge/tsconfig.json" "d1a6035eda6e02334899eb70156ad444f12769d3" "${BRIDGE_WORK}/tsconfig.json"
download_verified "pi-bridge/scripts/build.mjs" "06ce47b931f3e2154c134f38fe81ed8d60f933e9" "${BRIDGE_WORK}/scripts/build.mjs"
download_verified "pi-bridge/src/aether-extensions.ts" "38605dfd27e688893b1e2f8fa74540f207f5f7f1" "${BRIDGE_WORK}/src/aether-extensions.ts"
download_verified "pi-bridge/src/bridge.ts" "a992aaf414757b17a6a9e31eafead5ce7880a94b" "${BRIDGE_WORK}/src/bridge.ts"
download_verified "pi-bridge/src/credentials.ts" "441bbc95d45e106af83ba81e709621cc3f547c7b" "${BRIDGE_WORK}/src/credentials.ts"
download_verified "pi-bridge/src/debug.ts" "b748f520600e4a37d84284a221e4a182a1d361d2" "${BRIDGE_WORK}/src/debug.ts"
download_verified "pi-bridge/src/extension-bridge.ts" "9b7bbd9d2c9ea120065472c0769c53401d943ea6" "${BRIDGE_WORK}/src/extension-bridge.ts"
download_verified "pi-bridge/src/extension-dependencies.ts" "8abbc7be29ca68351ece8332c9fc46d6ecb3b3bc" "${BRIDGE_WORK}/src/extension-dependencies.ts"
download_verified "pi-bridge/src/extension-packages.ts" "19f3a850a5c4fe93d62bb0256588e26db332b053" "${BRIDGE_WORK}/src/extension-packages.ts"
download_verified "pi-bridge/src/extensions.ts" "7ddf839e1eb70d29f7975813f4058bef449e0efd" "${BRIDGE_WORK}/src/extensions.ts"
download_verified "pi-bridge/src/model-config.ts" "f7658b7623a65f927d07b423b6b785bd05567645" "${BRIDGE_WORK}/src/model-config.ts"
download_verified "pi-bridge/src/network.ts" "4c7be857f94e4981146888c47207b282b7dd7277" "${BRIDGE_WORK}/src/network.ts"
download_verified "pi-bridge/src/protocol-output.ts" "2132a0d7cf819827a8bb55ede483e8bc58fbeaa5" "${BRIDGE_WORK}/src/protocol-output.ts"
download_verified "pi-bridge/tests/bridge.test.mjs" "609fa005abc698c46c3b3ab5c50dbd7548b98f0a" "${BRIDGE_WORK}/tests/bridge.test.mjs"

(
  cd "${BRIDGE_WORK}"
  npm ci --legacy-peer-deps --no-audit --no-fund
  npm run build
  test -s tests/bridge.test.mjs || { echo "Pinned Pi Bridge test suite is missing or empty." >&2; exit 1; }
  node --test --test-reporter=tap tests/*.test.mjs | tee test-results.tap
  grep -Eq "^# tests [1-9][0-9]*$" test-results.tap || { echo "Pi Bridge test runner discovered zero tests." >&2; exit 1; }
  grep -Eq "^# fail 0$" test-results.tap || { echo "Pi Bridge tests reported failures." >&2; exit 1; }
)

mkdir -p "${BRIDGE_DEST}"
cp "${BRIDGE_WORK}/dist/bridge.mjs" "${BRIDGE_DEST}/bridge.mjs"
cp "${BRIDGE_WORK}/dist/extension-bridge.mjs" "${BRIDGE_DEST}/extension-bridge.mjs"
cp "${BRIDGE_WORK}/dist/image-resize-worker.js" "${BRIDGE_DEST}/image-resize-worker.js"
cp "${BRIDGE_WORK}/dist/photon_rs_bg.wasm" "${BRIDGE_DEST}/photon_rs_bg.wasm"
rm -rf "${BRIDGE_WORK}"

echo "Verified Aether ARM64 runtime payload:"
ls -lh "${ALPINE_DEST}"
echo "Built Aether Pi bridge assets:"
ls -lh "${BRIDGE_DEST}"
