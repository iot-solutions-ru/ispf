# ISPF Sim validation plan (Э0/Э1)

## Scope

Verify the custom DES kernel (`ispf-plugin-sim`) before trusting NMTP results.

## Levels

| Level | Method | Criterion |
|-------|--------|-----------|
| RNG / distributions | Sample moments / smoke | No NaN; means within loose tolerance |
| Analytical queues | M/M/1, M/M/c, Little's law | Relative error on mean sojourn / Lq within ~15% over many seeds **or** Little's law \|L − λW\| / L < 1% |
| Cross-check | Optional Python SimPy/Salabim scripts (test-side only) | Overlapping CI / Welch p>0.05 when scripts present |
| Reproducibility | Golden passport | Same seed + model → identical `resultsHash` |
| Performance | Events/s on host | Report honestly with CPU model; aspirational ≥ 1e6 events/s |

## Non-goals

External engines are **not** runtime dependencies. CI may skip Python cross-checks if interpreters/packages are absent.
