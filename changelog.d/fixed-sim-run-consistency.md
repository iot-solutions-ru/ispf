### Fixed

- Sim pins inputs at submission under the caller's MEMBER ACL, checks ownership and cancellation before publication, refreshes bindings per window and reports forecast validity. Hub mirrors always force a terminal status after `PUBLISHING` so a mid-write failure cannot stick. Result hashes use `Locale.ROOT` (hashes from older locale-dependent servers will not match new ones). The SD auxiliary class has a Windows-compatible name (`SdAux`).
