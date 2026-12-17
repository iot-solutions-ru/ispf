### Fixed

- ISPF Sim: a MoveTo or Transporter uses the same per-pool seize counts as Seize, and releases only those counts.
- Web Console: a ui-pack return path cannot climb out of `/apps/` with `..` or with a tab, newline, or carriage return, a literal `%` in the query is kept, and an OIDC round-trip still comes back to the pack.
