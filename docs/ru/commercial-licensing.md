> **Язык:** русская версия. Английский оригинал: [en/commercial-licensing.md](../en/commercial-licensing.md).

# Лицензирование коммерческих пакетов и ротация ключей подписи

> **Статус:** Stable — проверка цифровой подписи RSA у коммерческих пакетов `bundle.json`, файл лицензии предприятия и порядок плановой смены ключей. Метки зрелости: [doc-status.md](doc-status.md).

В ISPF предусмотрена криптографическая проверка подлинности коммерческих пакетов решений (`bundle.json`) и пакетов драйверов (`driver-pack.json`) по алгоритму **RSA-SHA256** ([ADR-0003](decisions/0003-commercial-bundle-licensing.md)).

---

## 1. Модели лицензирования по слоям

| Слой системы | Лицензия |
|--------------|----------|
| **Ядро платформы** (`ispf-server`, `apps/web-console`) | Открытая лицензия **GNU AGPL v3** или коммерческая лицензия предприятия ([LICENSE-COMMERCIAL](../../LICENSE-COMMERCIAL.md)) |
| **Пакеты драйверов устройств** (`build/driver-packs/*`) | Собственная лицензия каждого пакета в поле `licenseType` ([Лицензируемые пакеты драйверов](licensed-driver-packs.md)) |
| **Прикладные пакеты решений** (`bundle.json`) | Свободные или коммерческие пакеты с подписанным блоком `license` |

---

## 2. Настройка проверки лицензий на сервере (`application.yml`)

```yaml
ispf:
  license:
    data-dir: ${ISPF_DATA_DIR:./data}
    public-key-pem: ${ISPF_LICENSE_PUBLIC_KEY_PEM:}
    enforce: ${ISPF_LICENSE_ENFORCE:false}
    require-signed-bundles: ${ISPF_LICENSE_REQUIRE_SIGNED_BUNDLES:false}
```

| Переменная окружения | Назначение |
|----------------------|------------|
| `ISPF_DATA_DIR` | Каталог хранения идентификатора установки (`.ispf-installation-id`) и файла лицензии сервера (`platform-license.json`) |
| `ISPF_LICENSE_PUBLIC_KEY_PEM` | Открытый ключ (или несколько ключей подряд в формате PEM) для проверки RSA-подписи пакетов |
| `ISPF_LICENSE_ENFORCE` | При `true` недействительная подпись блокирует установку пакета, загрузку драйвера или запуск сервера |
| `ISPF_LICENSE_REQUIRE_SIGNED_BUNDLES` | При `true` запрещает прямую установку манифестов `bundle.json`, не содержащих подписанного блока `license` |

Если `require-signed-bundles` равен `true`, обязательно задайте `public-key-pem`. Иначе ни один пакет нельзя проверить. В Docker Compose пишите PEM одной строкой в env-файле (пробелы вместо переводов строк). Многострочный PEM в `env_file` часто не доходит до процесса. На профилях `local` и `test` старт пишет предупреждение и всё равно продолжается. Вне этих профилей `ispf.security.strict-startup=true` отказывает в запуске. `GET /api/v1/platform/license` возвращает `requireSignedBundles` и `publicKeyConfigured` и не отдаёт сам ключ.

### Уникальный идентификатор установки (`installationId`)

При первом запуске сервер создаёт файл `{data-dir}/.ispf-installation-id`. Узнать его можно запросом:

```http
GET /api/v1/platform/installation-id
```

Этот идентификатор передаётся поставщику решения для выпуска привязанной лицензии. Текущий статус лицензии сервера отображается в разделе **Система → Метрики** и возвращается методом `GET /api/v1/platform/license` (в том числе `requireSignedBundles` и `publicKeyConfigured`; сам ключ не отдаётся).

---

## 3. Формат блока `license` внутри `bundle.json`

Утилита подписи для поставщиков находится в каталоге [`tools/license-builder/`](../../tools/license-builder/README.md).

```json
"license": {
  "bundleId": "mes-reference",
  "minPlatformVersion": "0.7.0",
  "installationId": "<идентификатор-установки>",
  "contentSha256": "<sha256-канонического-манифеста-без-поля-license>",
  "expiresAt": "2027-12-31T23:59:59Z",
  "signature": "<подпись-RSA-SHA256-в-base64>"
}
```

Поле `contentSha256` защищает содержимое манифеста от несанкционированного изменения до установки на целевой сервер (`installationId`). После установки администратор площадки сохраняет полный доступ к просмотру и сопровождению своего дерева объектов в соответствии с политикой [ADR-0036](decisions/0036-bundle-ip-balanced-protection.md).

---

## 4. Плавная ротация ключей подписи без простоя

Если поставщику необходимо планово сменить пару RSA-ключей:
1. Сгенерируйте новую ключевую пару с помощью `tools/license-builder/`, сохранив прежний закрытый ключ на переходный период.
2. Поместите в переменную `ISPF_LICENSE_PUBLIC_KEY_PEM` на серверах **оба открытых ключа** (несколько блоков `-----BEGIN PUBLIC KEY-----` подряд) — сервер принимает подпись, если она подходит хотя бы к одному из доверенных ключей.
3. Перевыпустите подписи коммерческих пакетов на новом ключе.
4. После обновления пакетов на всех площадках удалите старый открытый ключ из `ISPF_LICENSE_PUBLIC_KEY_PEM`. Идентификатор установки `installationId` при этом не меняется.

**Связанные разделы:** [Плагины и прикладные решения](plugins.md) · [Лицензируемые пакеты драйверов](licensed-driver-packs.md) · [Установка без интернета (air-gap)](air-gap-deployment.md).
