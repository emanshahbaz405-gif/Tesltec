# Secure API-key vault

## Implementation

`AndroidApiKeyVault` stores provider keys using:
- a non-exportable AES-256 key generated in Android Keystore;
- AES/GCM/NoPadding authenticated encryption with a fresh 96-bit IV per write;
- ciphertext-only values in app-private SharedPreferences;
- provider-ID validation and bounded key length;
- synchronous commit for explicit save/delete operations;
- no key values in logs, source code, model configuration or process command-line arguments.

The app manifest disables Android backup. If the Keystore key is invalidated or encrypted data is corrupted, reads fail closed and return no credential; the user must enter the key again.

## Security boundary

This protects keys at rest against ordinary filesystem inspection and backup extraction. It does not protect a key from a compromised process while the app is actively using it, rooted-device instrumentation, or malicious code executing inside the app process. Provider-key entry UI, masking, confirmation and deletion controls are still required.
