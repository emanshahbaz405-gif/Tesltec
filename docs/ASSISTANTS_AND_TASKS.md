# Specialist assistants and task management

- Built-in profiles: general, IlianaLift business, software development and elevator engineering.
- Custom profiles can be stored with a constrained ID, title and system prompt; built-ins cannot be deleted through the custom-delete API.
- Tasks are stored per project, with TODO / IN_PROGRESS / DONE / CANCELLED states, priorities and validated transitions.
- Every task query and mutation requires an exact project ID.
- No task is automatically executed by this store. Linking task execution to tools requires the approval policy and explicit user consent.
