# Pi Bridge integration

## Current state

Tesltec contains a Tesltec-owned Kotlin JSONL protocol implementation in core:
- request serialization with JSON escaping;
- response/error frame parsing;
- incremental JSONL parsing across partial stdout chunks;
- malformed-line reporting without stopping subsequent frame processing;
- final-buffer flushing.

CI fetches pinned upstream Pi Bridge sources from Aether commit `734b4e8b3ce5e8bd40cfa8e548046270ea5832d9`, builds the standalone bridge bundle and runs the pinned upstream test suite. CI run 75 reported **57 tests, 57 passed, 0 failed**. The test file is fetched and verified against its upstream Git blob hash, and zero discovered tests are rejected.

This is build/test provisioning only. It does not activate a process transport in the Android app and does not prove Node works on the device.

## Runtime activation gate — NOT PASSED

Do not implement or enable Pi Bridge transport until physical ARM64 Android 13+ validation proves:
- PRoot launches through the selected Android-compatible path.
- Alpine RootFS boots and executes expected commands.
- Node.js >=22.19.0 is installed and executes.
- Runtime reuse after app restart and interrupted-install recovery work.

The app having been installed and opened is not sufficient Runtime acceptance.

## Integration sequence after Runtime acceptance

1. Define a Tesltec-owned process transport with bounded input/output and explicit lifecycle.
2. Import the pinned bridge bundle and complete dependency/license inventory.
3. Implement request correlation, cancellation, timeouts, process restart and bounded stderr/stdout handling.
4. Connect one harmless chat operation before exposing coding-agent tools.
5. Add project-scoped workspaces and permission-gated tools before file edits or shell execution.
6. Test ping/handshake, one harmless request/response and cancellation on a real Android ARM64 device.

## Licensing

The upstream Aether revision is pinned in the runtime preparation script. Preserve GPL-3.0 and upstream notices; update the extraction register whenever source or generated assets are adopted.
