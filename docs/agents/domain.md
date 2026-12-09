# Domain Docs

How the engineering skills should consume this repo's domain documentation when exploring the codebase.

## Layout: single-context

This repository is **single-context**: one `GLOSSARY.md` at the repo root serves the whole repo, and architecture decisions live in `docs/adr/` at the root. There is no per-context `GLOSSARY.md`, and no `GLOSSARY-MAP.md`.

The repo holds a Spring Boot backend (`HRIP_Backend_match/`) and a Vue 3 frontend (`ruoyi-web-vue3-ts/`), but they are one product domain (a RuoYi-based medical-trust system) rather than separately-named contexts, so the vocabulary is shared rather than split.

`GLOSSARY.md`, `GLOSSARY-MAP.md`, and `docs/adr/` do not exist yet. They are created lazily, on the first term or decision that actually gets resolved — not scaffolded upfront.

## Before exploring, read these

- **`GLOSSARY.md`** at the repo root.
- **`docs/adr/`**: read ADRs that touch the area you're about to work in.

If any of these files don't exist, **proceed silently**. Don't flag their absence; don't suggest creating them upfront. The `/domain-modeling` skill (reached via `/grill-with-docs` and `/improve-codebase-architecture`) creates them lazily when terms or decisions actually get resolved.

## File structure

Single-context repo (this repo):

```
/
├── GLOSSARY.md                        ← created lazily, first glossary term
├── docs/
│   ├── agents/                        ← these setup files
│   └── adr/                           ← created lazily, first ADR
├── HRIP_Backend_match/                ← Spring Boot backend
└── ruoyi-web-vue3-ts/                 ← Vue 3 frontend
```

If a `GLOSSARY-MAP.md` ever appears at the root, the repo has moved to multi-context: read it, then read each `GLOSSARY.md` it points at that's relevant to the topic, and also check `src/<context>/docs/adr/` for context-scoped decisions.

## Use the glossary's vocabulary

When your output names a domain concept (in an issue title, a refactor proposal, a hypothesis, a test name), use the term as defined in `GLOSSARY.md`. Don't drift to synonyms the glossary explicitly avoids.

If the concept you need isn't in the glossary yet, that's a signal: either you're inventing language the project doesn't use (reconsider) or there's a real gap (note it for `/domain-modeling`).

## Flag ADR conflicts

If your output contradicts an existing ADR, surface it explicitly rather than silently overriding:

> _Contradicts ADR-0007 (event-sourced orders), but worth reopening because…_