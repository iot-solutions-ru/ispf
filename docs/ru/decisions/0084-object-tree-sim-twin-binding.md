# ADR-0084: Object-tree digital twins для sim live-state и bindings

## Статус

**Accepted** (2026-12-16)

## Решение

1. Серверный `ObjectTreeLiveStateAdapter` строит `LiveStateSnapshot` из живого object tree (явный path и/или селектор тип+parent) с ACL; без cross-tenant.
2. Секция `treeBindings` в sim-model-v1: ресурсы/агенты из twins; стабильный id = object path; capacity пула = число units.
3. `writeBack` **выкл. по умолчанию**; opt-in + проверка write ACL.
4. DES seize остаётся пуловым — twins задают capacity и metadata/write-back, не seize `crane-017` поштучно.

## Связанное

- EN: [0084-object-tree-sim-twin-binding](../../en/decisions/0084-object-tree-sim-twin-binding.md)
- [0083-sim-model-v1-format](0083-sim-model-v1-format.md)
- Фикстура: `examples/nmtp-sim/object-tree-fleet/`
