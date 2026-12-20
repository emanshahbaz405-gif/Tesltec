# Conversation history and assistant profiles

`ConversationStore` persists conversations and messages in a separate app-private SQLite database. Every conversation is scoped to a project ID and carries an assistant profile ID. Queries require an exact project scope and use bound SQL arguments. Message size and result counts are bounded.

Message bodies are encrypted at rest with a separate Android Keystore AES-256-GCM key. Conversation titles and routing metadata remain plaintext in the private database. The database disables Android backup at the app manifest level. The UI must also provide conversation deletion and export controls.
