### Fixed

- A late outbox delivery can no longer finish or release a newer attempt on another node. Upgrade all workers before relying on the new ownership check.
