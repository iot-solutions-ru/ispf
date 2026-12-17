### Исправлено

- Ужесточение twin ISPF Sim по ревью #1060: пустой population не обнуляет capacity (warning) и суммирует несколько specs; ACL в jobs через SYSTEM vs MEMBER (`VariableAclRequestContext`); `/twin/map` snapshot только с `import:true`, tenant/write на каждый путь, без DEVICE; зеркала хаба при cancel/fail; сбой post-run side effects не переводит COMPLETED→FAILED.
