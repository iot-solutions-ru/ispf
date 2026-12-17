### Fixed

- Historian recovery preserves observation time and quality, retries only outstanding aged rows after a hot commit, and reconciles partial replay ranges. WAL compaction uses atomic replacement. History charts preserve BAD gaps, split buckets are combined by count, and embedded H2 sessions use UTC.
- Periodic rule status waits for rescheduling to finish before checking the next wake.
