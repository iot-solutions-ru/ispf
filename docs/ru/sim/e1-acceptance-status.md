# Статус приёмки ISPF Sim Э1 (честно)

Измерения на хосте **A** (один Ubuntu x86_64) на коммите `05b55bcaf` (и последующих на этой ветке). JaamSim не ядро платформы (ADR-0082).

Подробные числа Welch/CI/KS: [en/sim/e1-acceptance-status.md](../en/sim/e1-acceptance-status.md) (или `docs/en/sim/e1-acceptance-status.md`).

| Пункт | Статус |
|-------|--------|
| Golden ×3 + pinned hash | Выполнено на одном хосте |
| Два хоста | **Не выполнено** (нет второго ОС/runner здесь) |
| §5 SimPy/Salabim ×5 | Выполнено локально; в pr-fast ставится и требуется |
| JaamSim ×5 | Opt-in, не в поставке |
| НМТП SYNTHETIC ≤10% | load 0.16%, dwell 1.37% |
| ≥1e6 соб./с | Цель не ослаблена; lab владельца; не блокер Э1 |
| SPA nmtp-sim | Исходников нет в репо — паритет **не заявлен** |
