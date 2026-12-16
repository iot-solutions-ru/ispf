### Исправлено

- ISPF Sim: `POST /api/v1/sim/models/validate` и сохранение модели раскрывают макросы `SimBlockProvider` до структурной валидации, поэтому авторские документы с `Lib*` (например `nmtp-on-libraries`) больше не падают с `UNKNOWN_BLOCK`. В `modelJson` по-прежнему хранится нераскрытый исходный документ.
