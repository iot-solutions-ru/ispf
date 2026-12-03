### Исправлено

- **Изменение размера пула приёма данных драйвера** — `ThreadPoolResize.apply` меняет размер ядра и максимум вместе. Два потока одновременно сужали и растили один пул (`DriverIngressBuffer` при постановке в очередь и из `afterExecute`); `setMaximumPoolSize` бросал `maximumPoolSize must be greater than or equal to corePoolSize`, и задача приёма данных падала. То же исключение не давало `ClusterConfigStructureReplicaSyncIntegrationTest` поднять Spring-контекст в CI pull request.
