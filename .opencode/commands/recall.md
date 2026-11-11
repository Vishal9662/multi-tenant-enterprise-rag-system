---
description: Rebuild context from .opencode/memory before working
---

Rebuild your understanding of this project from its durable memory, then report it back.

Read, in this order:
1. `.opencode/memory/STATE.md`
2. `.opencode/memory/PROJECT.md`
3. `.opencode/memory/DECISIONS.md`
4. `.opencode/memory/SESSION_LOG.md` (at least the three most recent entries)
5. The `plan` file at the repo root

Then verify the memory against reality — do not trust it blindly:
- `git log --oneline -10` and `git status --short`
- List source files (excluding `target/`) and check that anything `STATE.md` calls done exists.

Reply with:
- **Where we are:** one short paragraph on current state.
- **Recent history:** 3–5 bullets from the log.
- **Drift:** anything memory claims that the code contradicts, or vice versa.
- **Next step:** the single most useful next action, plus alternatives.

Do not start implementing until I confirm. Focus area: $ARGUMENTS
