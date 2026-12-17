### Fixed

- ISPF Sim: batch timeout applies to Batch, Combine, and Assembler; a rolling window keeps remaining service and move time and re-seizes held units; ending a move no longer frees an earlier seize of the same pool; a labeled unit stays idle on an unlabeled shift window; warmup is counted from the window origin.
