### Изменено

- Живое состояние ISPF Sim только из дерева: `/twin/map` и `/twin/rolling-horizon` требуют `modelPath` и резолвят через bindings/`SimObjectAccess`; опциональный object-tree snapshot — тонкий импорт в переменные дерева (table snapshot отвергается). KPI/статус прогона всегда зеркалятся на переменные SIM_MODEL; sim-сервисы ходят через `SimObjectAccess`, не напрямую в `ObjectManager`.
