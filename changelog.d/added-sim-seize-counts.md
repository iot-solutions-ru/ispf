### Added

- ISPF Sim: a seize block can take a different number of units from each pool (`seizeUnitsByResource`, `seizeUnitsParam`). A count of 0 skips that pool. Seize poses record `unitIds` on the animation frame. Named-unit motor-hours advance only while a unit is busy, so a large idle catalog is not scanned on every event.
