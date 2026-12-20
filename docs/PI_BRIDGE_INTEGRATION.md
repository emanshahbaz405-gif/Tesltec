# Pi bridge integration

## Current state

Tesltec now contains the isolated Aether JSONL protocol implementation in core:
- request serialization with JSON escaping;
- response/error frame parsing;
- incremental JSONL parsing across partial stdout chunks;
- malformed-line reporting without stopping subsequent frame processing;
- final-buffer flushing.

The protocol code is adapted from Aether and is covered by the root GPL-3.0 license and third-party notice.

## Dependency review snapshot

The upstream Pi bridge manifest requires Node.js >=22.19.0 and pins Pi packages at 1.8.0. Its lockfile snapshot contains 225 package entries with declared license metadata (157 MIT, 38 Apache-2.0, 15 BSD-3-Clause, 10 ISC, 3 BlueOak-1.0.0, 1 Unlicense and 1 0BSD). No Node package has been added to Tesltec yet; the lockfile is reviewed only as upstream evidence.

## Deliberately not implemented yet

The protocol parser is not an executable agent. There is no Node process, Pi runtime, Alpine root filesystem, tool execution, streaming UI, or provider authentication wired to it yet.

## Integration sequence

1. Keep the protocol independent of Android UI and runtime details.
2. Define a Tesltec-owned process transport with bounded input/output and explicit lifecycle.
3. Import the Pi bridge package only after pinning its full dependency tree and license inventory.
4. Implement request correlation, cancellation, timeouts, process restart and bounded stderr/stdout handling.
5. Connect a minimal chat operation before exposing coding-agent tools.
6. Add project-scoped workspaces and permission-gated tools before file edits or shell execution.
7. Test on a real Android ARM64 device before producing a distributable APK.
