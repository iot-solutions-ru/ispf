# Sim evidence (harnesses)

| Artifact | Purpose |
|----------|---------|
| `tools/sim/e3-scaling-harness.sh` | Opt-in E3 MC thread-count timing (prints speedup; **no SLA**) |
| `tools/sim/e1-two-host-golden-harness.sh` | Records hostname + golden hash for **one** host; peer placeholders |
| `tools/sim/e1-two-host-golden-harness.md` | How to fill Host A / Host B rows honestly |

`e1-golden-host-*.txt` files are produced by the E1 script when run; they are local evidence, not a two-host pass claim.
