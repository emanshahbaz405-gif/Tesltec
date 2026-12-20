# GitHub, documents and MCP connectors

## Implemented connector foundations

- GitHub read-only connector: authenticated user and repository metadata reads over HTTPS, using a token resolved from the API-key vault under provider ID `github`.
- MCP JSON-RPC HTTP client: initialize, list tools and call tools over HTTPS; each tool call requires an injected per-call approval gate; server session IDs are retained in memory only.
- Android document importer: Storage Access Framework URI input for plain text and Markdown, capped at 2 MiB. No broad storage permission is requested.

## Deliberate limitations

- GitHub write operations (commit, issue creation, PR changes) are not exposed yet.
- MCP server registration UI, SSE response support, persistent session lifecycle and visible approval dialog are pending. Until the approval gate is wired to UI, callers must fail closed.
- PDF, DOCX, XLSX and image OCR are not included in the text importer yet.
- These connectors are not yet surfaced in the main UI.
