# Triage Labels

The skills speak in terms of five canonical triage roles. This file maps those roles to the actual label strings used in this repo's issue tracker.

| Label in mattpocock/skills | Label in our tracker | Meaning                                  |
| -------------------------- | -------------------- | ---------------------------------------- |
| `needs-triage`             | `needs-triage`       | Maintainer needs to evaluate this issue  |
| `needs-info`               | `needs-info`         | Waiting on reporter for more information |
| `ready-for-agent`          | `ready-for-agent`    | Fully specified, ready for an AFK agent  |
| `ready-for-human`          | `ready-for-human`    | Requires human implementation            |
| `wontfix`                  | `wontfix`            | Will not be actioned                     |

When a skill mentions a role (e.g. "apply the AFK-ready triage label"), use the corresponding label string from this table.

Edit the "Label in our tracker" column to match whatever vocabulary you actually use.

## Wayfinder labels

`/wayfinder` uses its own label vocabulary, created alongside the triage labels:

| Label               | Meaning                                          |
| ------------------- | ------------------------------------------------ |
| `wayfinder:map`     | The map issue holding the effort's destination   |
| `wayfinder:research`| Ticket: fact-finding needed to unblock a decision|
| `wayfinder:prototype`| Ticket: raise fidelity with a rough artifact    |
| `wayfinder:grilling`| Ticket: conversation to settle the question      |
| `wayfinder:task`    | Ticket: manual work that unblocks a decision     |

A map and its tickets carry `wayfinder:*` labels only, never a triage label: they are decisions, not implementation work.