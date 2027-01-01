# AGENTS.md

Guidance for coding agents working in this repository.

## Project overview

Ruoyi-MediTrust is a RuoYi-based medical trust platform:

- `HRIP_Backend_match/` — Spring Boot backend (Maven multi-module: `ruoyi-admin`, `ruoyi-common`, `ruoyi-framework`, `ruoyi-generator`, `ruoyi-quartz`, `ruoyi-system`)
- `ruoyi-web-vue3-ts/` — Vue 3 + TypeScript frontend
- FISCO-BCOS blockchain components; see `FISCO-BCOS 文档导航.md`

## Agent skills

### Issue tracker

Issues live in GitHub Issues on `zhengcookie/Ruoyi-MediTrust`; use the `gh` CLI. See `docs/agents/issue-tracker.md`.

### Triage labels

Five canonical triage roles map to the same label strings in GitHub; wayfinder tickets use `wayfinder:*`. See `docs/agents/triage-labels.md`.

### Domain docs

single-context — one root `GLOSSARY.md` plus `docs/adr/`. See `docs/agents/domain.md`.

## Enforced rules

| Rule | Enforcement |
| --- | --- |
| Frontend test doubles must not use empty function bodies. | `npm run lint:check` in `ruoyi-web-vue3-ts/` and the frontend CI gate. |
