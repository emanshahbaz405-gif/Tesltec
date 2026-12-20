# Conversation history and assistant profiles

`ConversationStore` persists conversations and messages in a separate app-private SQLite database. Every conversation is scoped to a project ID and carries an assistant profile ID. Queries require an exact project scope and use bound SQL arguments. Message size and result counts are bounded.

This initial store is not encrypted at rest yet; only the separate project-memory store and API-key vault use Keystore-backed encryption. Before broad release, conversation content should receive an at-rest encryption migration or an explicit retention/security decision. The UI must also provide conversation deletion and export controls.
