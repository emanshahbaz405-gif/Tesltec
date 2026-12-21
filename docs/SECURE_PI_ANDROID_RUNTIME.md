# Secure Android Pi runtime boundary

## Implemented

`SecurePiRuntime` is an Android-only process boundary for the future Pi runtime:
- fixed executable location under app-private `filesDir/tesltec/runtime`;
- fixed bridge entrypoint; no user-controlled executable or shell command;
- project-specific working directory under app-private workspaces;
- project ID validation and canonical-path containment checks;
- rejects symbolic-link runtime executable/entrypoint;
- sanitized child environment; no API keys copied into process environment;
- bounded JSONL stdin/stdout/stderr lines;
- stderr redaction for common credential patterns;
- explicit lifecycle and stop/force-stop behavior.

## Not yet active

The Node executable, Pi bridge bundle, npm dependencies and native runtime have not been packaged or installed. Therefore this class fails closed until those files are supplied by a verified installer. It does not silently download or execute code.

## Required before enabling the runtime

1. Pin Node ARM64 artifact and SHA-256 from an authenticated release source.
2. Verify bridge bundle against a pinned commit and package-lock.
3. Produce an SBOM and license inventory for all runtime dependencies.
4. Extract to a staging directory, verify, then atomically activate.
5. Apply storage, network and tool permission boundaries.
6. Run Android ARM64 integration tests, process crash/restart tests and malformed-output tests.
7. Do not pass provider API keys to Node as command-line arguments or environment variables; use a scoped authenticated IPC credential channel after threat-model review.
