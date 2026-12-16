> **Язык:** каноническая редакция на английском — [en/adding-catalog-object-type.md](../en/adding-catalog-object-type.md).

# Добавление каталожного ObjectType (паттерн MIMIC / WORKFLOW → SIM_MODEL)

Полный чеклист с путями к файлам, именами классов и фрагментами кода — в английской версии. Кратко:

| Роль | MIMIC | WORKFLOW |
|------|-------|----------|
| Папка / лист | `MIMICS` / `MIMIC` | `WORKFLOWS` / `WORKFLOW` |
| Путь | `root.platform.mimics` | `root.platform.workflows` |
| Модель | `mimic-v1` | `workflow-v1` |
| Документ | переменная `diagram` (JSON) | `bpmnXml` |
| Сервис | `MimicService` в `ispf-server` | `WorkflowService` в `ispf-server-workflow` |
| REST | `/api/v1/mimics` | `/api/v1/workflows` |
| Bundle | через `objects[]` | секция `workflows[]` |

См. также: [object-model.md](object-model.md), [scada.md](../en/scada.md), [workflows.md](../en/workflows.md).
