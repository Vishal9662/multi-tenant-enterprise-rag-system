# VHG Intelligence — Agent Instructions

## Session memory protocol (read this first)

Chat sessions do not persist. Durable memory for this project lives in `docs/memory` and is committed to git.

### At the start of every session

1. Read `docs/memory` and `docs/memory`.
   (Both are also auto-loaded through `instructions` in `opencode.json`.)
2. If the request continues earlier work, read `docs/memory` (newest entry first)
   and `docs/memory`.
3. Skim the `plan` file at the repo root for the user's own roadmap notes.
4. Briefly restate the current state and the next step, then continue — unless it is ambiguous,
   in which case ask before coding.

### Before ending a work session

Trigger this when the user runs `/save-context`, says "save context" / "remember this",
or when you have just finished a meaningful chunk of work:

1. Append a dated entry to `docs/memory` using the template at the bottom of that file.
2. Rewrite `docs/memory` so it reflects what works, what is in progress, and what is next.
3. Add any new technical or architectural decision to `docs/memory`
   with rationale and rejected alternatives.
4. Update `docs/memory` only when *stable* facts change
   (modules, endpoints, ports, commands, conventions).

### Memory rules

- Never store secrets, API keys, tokens, passwords, or customer data in memory files.
- Keep entries short and factual; bullets over prose.
- `STATE.md` is rewritten (current truth). `SESSION_LOG.md` is append-only (history).
- Correct outdated memory instead of duplicating it.
- Never record work as done unless code, tests, or deployment evidence exists.
- Memory files are shared through git: keep them readable by teammates.

## Response style (user preference)

- **Work in small steps.** Do one step at a time and stop for confirmation before starting the next.
- **Keep replies short.** No long explanations, no dumping whole files, no full roadmaps in prose.
  Aim for a few lines plus the immediate next action.
- **Documentation over chat explanation:** Whenever gaps, suggestions, or architectural improvements are identified, create or update the corresponding markdown file under `docs/` (e.g. `docs/architecture-gaps-and-improvements.md`). In chat, keep the answer brief and point directly to the documentation file.
- Ask before expanding scope. Prefer showing a small diff over describing a big design.
- When a task has multiple phases, state only the current phase; list later phases in one line each.

## Project quick facts

- Maven multi-module Spring Boot project, Java 21, Spring Boot 4.1.1, Spring Cloud 2025.1.3.
- Modules: `rag-gateway` (port 8080, Spring Cloud Gateway WebFlux) and
  `rag-service` (port 8081, Spring MVC).
- Root package: `com.vhgintelligence`.
- Current code is scaffolding only — controllers return placeholder strings.

## Build and run

Maven is not on the PATH here — use the wrapper.

```powershell
.\mvnw.cmd clean verify                    # build all modules + tests
.\mvnw.cmd -pl rag-service spring-boot:run # dev profile provides the HS256 secret
.\mvnw.cmd -pl rag-gateway spring-boot:run
```

Gateway proxies `/api/v1/rag/**` to `rag-service` and strips the first two path segments
(`RAG_SERVICE_URL` overrides the target, default `http://localhost:8081`).

## Conventions

- Keep each service's packages under `com.vhgintelligence.<service>`; layers: `controller`, `service`,
  `repository`, `dto`, `config`.
- Tenant identity must be enforced server-side in every service — never trust a client-supplied tenant ID alone.
- Use constructor injection, records for DTOs, and `@ConfigurationProperties` for settings.
- Add tests with each behavior change; do not leave placeholder endpoints without a follow-up note in `STATE.md`.
- **Tests are paused (user request, 2026-11-14) — do not write or update test cases until the user
  lifts this.** Write and verify the code, record the gap in `STATE.md`, and batch the tests later.
  This overrides the line above while it stands.
- **Always add meaningful logs when writing or changing code.** Rules: log at boundaries
  (inbound request, config choice, outbound call, failure), include the tenant ID and the
  identifiers needed to trace the request, and choose the level by outcome
  (INFO success, WARN client error/fallback, ERROR server fault). Never log secrets, bearer
  tokens, or document/question content — log sizes, IDs, and counts instead.
