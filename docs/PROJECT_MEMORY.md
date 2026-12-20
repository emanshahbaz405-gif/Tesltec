# Persistent project-scoped memory

## Implementation

`EncryptedProjectMemoryStore` uses Android SQLite for durable records and Android Keystore AES-256-GCM for each memory payload.

- Project memories are queried with an exact `project_id = ?` scope.
- Global memories are stored separately as SQL NULL and read only through `listGlobal`.
- Project IDs, record IDs, categories, sensitivity and content sizes are validated.
- SQL parameters are bound; content is not interpolated into SQL.
- Associated authenticated data binds ciphertext to record ID, project, category and sensitivity to detect record swapping.
- The database stores metadata plus ciphertext, not plaintext memory content.
- Reads are bounded and ordered newest-first.

## Not yet connected

Memory is not yet automatically extracted from conversations, summarized, or injected into model prompts. Consent, retention, edit/forget controls and conversation-history persistence are separate UI/integration work.

## Key-loss behavior

If Android Keystore key material is removed or invalidated, encrypted records cannot be decrypted. This implementation fails closed and does not silently delete or reset the database.
