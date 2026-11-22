---
description: Save this session's context into .opencode/memory
---

Before doing anything else, read `../../docs/memory`, `../../docs/memory`,
and the top entry of `../../docs/memory`.

Then persist this session's context, following the memory protocol in `AGENTS.md`:

1. Append a new dated entry at the **top** of `../../docs/memory`, using the
   template at the bottom of that file. Summarize what we set out to do, what changed (with file
   paths), which decisions were made, what was verified, and what is next.
2. Rewrite `../../docs/memory` so it reflects the true current state: what works,
   what is in progress, the next steps in order, open questions, and known issues.
   Update the "Last updated" date.
3. Append any new technical or architectural decision to `../../docs/memory`
   with context, decision, rationale, and rejected alternatives. Number it sequentially.
4. Update `../../docs/memory` only if stable facts changed (modules, ports,
   endpoints, commands, conventions).

Rules: no secrets or credentials; bullets over prose; never claim work is done without evidence.
When finished, reply with a short bullet summary of what you wrote, plus the next suggested action.

Extra context to include: $ARGUMENTS
