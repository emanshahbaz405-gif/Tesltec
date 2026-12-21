# Controlled Android automation

## Initial allowlisted actions

`PhoneAutomationBroker` exposes only three foreground, user-visible actions:
- open an HTTPS URL in an installed browser;
- share a bounded text payload through Android's chooser;
- copy bounded text to the clipboard.

Every action calls an injected approval gate immediately before execution. The caller must implement a visible confirmation UI. The broker has no general-purpose intent API and accepts no shell commands.

## Explicitly excluded

No Accessibility service, screen scraping, input injection, background tapping, SMS/call access, contacts, location, root, Shizuku, file-system-wide access or arbitrary app control is enabled. Any future capability requires a separate permission rationale, least-privilege implementation and per-action consent.
