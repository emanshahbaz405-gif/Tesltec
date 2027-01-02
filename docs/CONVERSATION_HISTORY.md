# Conversation history and assistant profiles

`ConversationStore` stores conversations in the app-private SQLite database. Every message read and write requires the owning `projectId` and `assistantId`; both are checked against the conversation row before accessing history. Listing and deletion are also project-scoped.

Message bodies use AES-256-GCM with Android Keystore. Version-2 AAD binds each ciphertext to the format version, message ID, conversation ID, project ID, assistant ID, and role. Reassigning a conversation to another project or assistant therefore cannot make its old ciphertext decrypt under the new scope.

## Database migration

Database version 1 used AAD `messageId|conversationId|role`. The version-1-to-version-2 migration decrypts every existing message with that exact legacy AAD and re-encrypts it using the project/assistant-bound AAD. `SQLiteOpenHelper` executes `onUpgrade` transactionally; a missing key, invalid ciphertext, or failed row update aborts the entire migration rather than partially rewriting history.

The existing Keystore alias is retained for normal application upgrades. If that key is missing while encrypted history exists, reads and writes fail closed; a replacement key is never silently created. A new key is created only when the message store is empty.

Conversation titles and routing metadata remain plaintext in the private database. Conversation deletion is project-scoped.
