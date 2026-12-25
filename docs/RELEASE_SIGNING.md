# Tesltec Android release signing

The release upload key is deliberately not stored in this repository.

## GitHub Actions repository secrets

Configure these five secrets in **Settings → Secrets and variables → Actions → New repository secret**:

- `TESLTEC_UPLOAD_KEYSTORE_BASE64`: Base64-encoded contents of the private `tesltec-release.jks` file.
- `TESLTEC_UPLOAD_STORE_PASSWORD`: keystore password.
- `TESLTEC_UPLOAD_KEY_ALIAS`: key alias.
- `TESLTEC_UPLOAD_KEY_PASSWORD`: private-key password.
- `TESLTEC_UPLOAD_CERT_SHA256`: SHA-256 certificate fingerprint, uppercase hexadecimal, colons optional.

Keep the JKS file and all passwords in a secure password manager and a separate encrypted backup. Never commit them, paste them into issues, or put them in workflow logs.

## Build and verification

The normal validation workflow does not need signing secrets and does not package a release APK. To request a signed release artifact, run **Actions → Android validation → Run workflow** and enable `package_release_apk`.

The workflow decodes the keystore only into the runner's temporary directory, builds `:app:assembleRelease`, verifies the APK with `apksigner`, and compares its certificate SHA-256 fingerprint with `TESLTEC_UPLOAD_CERT_SHA256`. A mismatch fails the workflow.

The upload key is now the stable signing identity for future Tesltec APK updates. Android will accept an in-place update only when the installed app was signed with this same certificate (or a supported signing lineage). The previously installed APK's certificate has not been proven to match this new key.
