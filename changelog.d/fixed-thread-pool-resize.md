### Fixed

- **Driver ingress pool resize** — `ThreadPoolResize.apply` changes the core size and the maximum together. Two threads used to shrink and grow the same pool at once (`DriverIngressBuffer` from enqueue and from `afterExecute`); `setMaximumPoolSize` then threw `maximumPoolSize must be greater than or equal to corePoolSize` and the ingress task failed. The same exception stopped `ClusterConfigStructureReplicaSyncIntegrationTest` from starting its Spring context in pull-request CI.
