# Pi Bridge integration

## Current state

Tesltec contains a Tesltec-owned JSONL protocol implementation in core:
- request serialization with JSON escaping;
- response/error frame parsing;
- incremental JSONL parsing across partial stdout chunks;
- malformed-line reporting without stopping subsequent frame processing;
- final-buffer flushing.

CI downloads a pinned upstream Aether Pi Bridge source set and builds bridge bundle assets. This build step is provisioning only: it does not activate a process transport, connect the bridge to chat, or prove that Node runs on Android.

## Test-discovery defect

The pinned upstream package's `npm test` script invokes `node --test tests/*.test.mjs`. The Tesltec provisioning script previously downloaded package metadata and source files but omitted `pi-bridge/tests/bridge.test.mjs`. CI therefore reported TAP `1..0` and zero tests. This is not a successful test run.

Required correction:
1. Download the test file from the exact pinned Aether commit.
2. Verify it against the upstream Git blob SHA before use.
3. Assert that at least one test was discovered and executed; zero tests must fail CI.
4. Record the executed/passed/failed test counts.

## Runtime activation gate

Pi Bridge transport remains deliberately disabled until physical ARM64 Android 13+ acceptance proves:
- PRoot launches through the selected Android-compatible path.
- Alpine RootFS boots and executes expected commands.
- Node.js >=22.19.0 is installed and executes.
- Runtime reuse after app restart and interrupted-install recovery work.

Only after that gate:
1. Define a Tesltec-owned process transport with bounded input/output and explicit lifecycle.
2. Import the pinned bridge bundle and its complete dependency/license inventory.
3. Implement request correlation, cancellation, timeouts, process restart and bounded stderr/stdout handling.
4. Connect one harmless chat operation before exposing coding-agent tools.
5. Add project-scoped workspaces and permission-gated tools before file edits or shell execution.
6. Test ping/handshake, one harmless request/response and cancellation on a real Android ARM64 device.

## Licensing

The upstream Aether revision is pinned in the runtime preparation script. Preserve GPL-3.0 and upstream notices; update the extraction register whenever source or generated assets are adopted.
