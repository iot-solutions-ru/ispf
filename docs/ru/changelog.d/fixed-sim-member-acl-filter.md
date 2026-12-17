### Исправлено

- Интерактивный HTTP Sim входит в MEMBER ACL через `SimMemberAclFilter`; задания — явный `callAsSystem`; единицы population остаются per-spec (без двойного счёта / потери относительных pattern); импорт снимка строго приводит boolean и отклоняет чужой tenant.
