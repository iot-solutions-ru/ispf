> **Язык:** русская версия. Английский оригинал: [en/drivers.md](../en/drivers.md).

# Драйверы устройств

> **Статус:** Beta — модульные пакеты протоколов; уровень зрелости зависит от протокола (см. таблицу ниже и [допуск к объекту](driver-promotion.md)). Метки зрелости: [doc-status.md](doc-status.md).

Драйверы связывают реальные контроллеры, счётчики, брокеры сообщений и внешние БД с переменными узлов `DEVICE` в дереве объектов.

**Пример:** встроенный `demo-sensor-01` (`virtual`); температуры по MQTT — [`examples/lab-mqtt-temperature`](../../examples/lab-mqtt-temperature/) (нужен брокер).

## Уровни зрелости драйверов

![Инспектор устройства — переменные расходомера](../assets/ispf-device-inspector.png)

| Уровень в реестре | Что реально проверено |
|-------------------|-----------------------|
| **`PRODUCTION`** | Реализован кодек протокола (чтение и, где применимо, запись), есть автоматический тест обмена на локальном стенде/эмуляторе и описание настроек |
| **`BETA`** | Базовое подключение или подмножество команд протокола (либо TCP-шлюз поверх полевой шины) |
| **`SIMULATOR`** | Виртуальный генератор сигналов (`virtual`) для отладки и обучения |

> **Важно понимать перед выездом на площадку:** отметка **`PRODUCTION`** в реестре кода означает успешное прохождение лабораторных и эмуляционных тестов (`DriverProductionMatrixTest` + [лаборатория совместимости](driver-interop-lab.md)), но **не заменяет полевых испытаний на конкретной модели ПЛК заказчика**. Перед промышленным пуском используйте чеклист [полевых испытаний](field-pilot-playbook.md) и сверяйтесь со сводной таблицей аудита [driver-readiness](../evidence/ot-trust/driver-readiness.md).

### Сводка по каталогу и основным промышленным протоколам

В реестре `DriverProductionMatrix` зарегистрировано **113** драйверов уровня **`PRODUCTION`** и **50** драйверов уровня **`BETA`** (пустых заглушек `STUB` в каталоге не осталось; `ispf-driver-stub-kit` используется только как заготовка при разработке нового драйвера). Из 20 основных промышленных протоколов **18** имеют уровень **`PRODUCTION`**, а **2** (`opc-da`, `opc-bridge`) остаются в статусе **`BETA`**.

<!-- assurance-counts: production=22 lab-tested=91 beta=50 stub=0 -->
<!-- Проверяется ContextPackContractParityTest по сгенерированному паку; перегенерация: tools/driver-stubs/generate-driver-catalog-docs.py. -->

> **Тендеры и приёмка:** метка `PRODUCTION` в реестре кода — внутренний уровень. Для внешних документов используйте **уровень доказанности** (раздел «Уровни доказанности» ниже): `22` драйвера `PRODUCTION` (есть реальный сторонний партнёр в interop-лаборатории либо внешнего партнёра по построению нет), `91` драйвер `LAB-TESTED` (только лабораторный кодек и loopback-тест — не выдавать за проверенные в эксплуатации), `50` `BETA`, `0` `STUB`.

| `driverId` | Зрелость (реестр) | Примечания / interop |
| ---------- | ------------------- | --------------- |
| `virtual`, `mqtt`, `modbus-tcp`, `modbus-rtu`, `modbus-udp` | PRODUCTION | см. interop lab |
| `opcua`, `opcua-server`, `snmp`, `bacnet`, `s7`, `http`, `flexible` | PRODUCTION | см. interop lab; OPC UA в lab по умолчанию SecurityPolicy None |
| `iec104`, `dlms`, `gps-tracker` | PRODUCTION | см. interop lab |
| `cwmp` | PRODUCTION | вне top-20; Inform + Get/SetParameterValues |
| `dnp3` | PRODUCTION | Class poll и direct operate (CROB latch, аналоговый float). Входы и счётчики только на чтение |
| `haystack`, `kafka`, `coap` | PRODUCTION | poll-only клиенты; loopback-тесты |
| `ip-host`, `telnet`, `ssh`, `modem-at` | PRODUCTION | ИТ и удалённые проверки; только чтение |
| `icmp` | BETA | проба `InetAddress.isReachable`, < 100 строк — ниже порога критерия; только чтение |
| `file`, `folder`, `application` | PRODUCTION | мониторинг локального хоста; только чтение |
| `imap`, `pop3`, `jms` | PRODUCTION | клиенты почты и очередей сообщений; только чтение |
| `soap`, `web-transaction`, `http-server` | PRODUCTION | на базе HTTP; только чтение |
| `jdbc`, `graph-db` | PRODUCTION | только запросы чтения (`SELECT`); только чтение |
| `sip`, `asterisk`, `radius` | PRODUCTION | телеком-пробы; только чтение |
| `ldap`, `jmx`, `nmea`, `message-stream`, `dhcp` | PRODUCTION | сетевые и ИТ-проверки; только чтение |
| `ingress-syslog`, `ingress-snmp-trap`, `ingress-sflow` | PRODUCTION | UDP-слушатели, приём пакетов; `observed_at` |
| `iec104-server` | PRODUCTION | ведомая станция (сервер); запись + качество; пара для проверки `iec104` |
| `omron-fins`, `mbus` | PRODUCTION | чтение промышленных приборов; кольцевые тесты |
| `smpp`, `xmpp` | PRODUCTION | обмен сообщениями; `smpp` отправка через привязку; кольцевые тесты |
| `ipmi` | PRODUCTION | опрос датчиков серверного шасси; кольцевой тест RMCP/IPMI |
| `wmi` | BETA | только Windows (PowerShell/CIM); на Linux-раннерах CI не запускается |
| `odbc` | PRODUCTION | чтение SQL; нужен внешний JAR моста ODBC-JDBC |
| `ethernet-ip` | PRODUCTION | чтение и запись тегов UCMM CIP (базовые типы); кольцевой CIP-эмулятор |
| `smi-s`, `vmware` | PRODUCTION | разбор CIM-XML и vSphere SOAP (`Login` + `RetrieveProperties`); кольцевые тесты |
| `opc-da`, `opc-bridge` | BETA | **Оболочка и разбор адресов** — для работы с DCOM нужен внешний мост |

### observedAt (source timestamps, BL-79)

Poll-драйверы передают `updateVariable(name, value, observedAt)` в historian ([0020-time-and-timezones](decisions/0020-time-and-timezones.md)):

| ID драйвера | observedAt | Источник |
| --------- | ---------- | -------- |
| virtual | yes | единый poll tick |
| mqtt | yes | JSON `observedAt` / `timestamp` / epoch |
| modbus-tcp/rtu/udp | yes | общий instant на poll tick |
| opcua | yes | OPC UA SourceTime / ServerTime |
| s7 | yes | poll tick |
| snmp | yes | poll tick |
| bacnet | yes | poll tick |

## Архитектура

Драйверы реализуют SPI `DeviceDriver` (`packages/ispf-driver-api`):

```java
public interface DeviceDriver {
    DriverMetadata metadata();
    void initialize(DriverObject driverObject);
    void connect() throws DriverException;
    void disconnect();
    boolean isConnected();
    void readPoints(Map<String, String> pointMappings) throws DriverException;
    void writePoint(String pointId, DataRecord value) throws DriverException;

    interface DriverObject {
        PlatformObject deviceObject();
        void updateVariable(String name, DataRecord value);
        default void updateVariable(String name, DataRecord value, Instant observedAt) { … }
        Optional<DataRecord> getVariable(String name);
        void log(DriverLogLevel level, String message);
        default Map<String, String> configuration() { return Map.of(); }
    }
}
```

**Ingress contract:** hot path `updateVariable` не должен писать в DB/historian/disk — долговременное хранение асинхронно на стороне сервера. Полный исходник: [`DeviceDriver.java`](../../packages/ispf-driver-api/src/main/java/com/ispf/driver/DeviceDriver.java). SDK, пошаговое руководство: [driver-ddk](driver-ddk.md).

**Контракт ошибок:** бросайте типизированный `DriverException`, чтобы runtime отличал моргающую сеть от ошибки конфигурации и бага:

| Исключение | `DriverErrorKind` | Смысл / реакция runtime |
|-----------|-------------------|--------------------------|
| `DriverTransientException` | `transient` | таймаут, обрыв соединения, устройство занято — продолжаем опрос |
| `DriverPermanentException` | `permanent` | нарушение протокола, устройство отказало — повтор не поможет |
| `DriverConfigurationException` | `configuration` | неверный host / регистр / unit id — оператор должен исправить конфиг |
| `DriverUnsupportedOperationException` | `unsupported` | запись или browse не реализованы для драйвера / модели |
| обычный `DriverException` | `unclassified` (эвристика по cause: `SocketTimeoutException` → transient, `UnknownHostException` / `IllegalArgumentException` → configuration, …) | legacy; предпочитайте типизированный подкласс |

Runtime считает отказы как `ispf.driver.errors.total{driver,op,kind}` (Micrometer) и помечает `[kind]` в статусе драйвера и логах.

Все **top-20 industrial** драйверы (`DriverProductionMatrix.TOP_20_INDUSTRIAL`) бросают только типизированные подклассы; `DriverTypedExceptionsTest` валит сборку на любом `throw new DriverException(...)` в их main-исходниках. Принятая там конвенция: `Not connected` / connect / read / write / таймаут → transient; неверный mapping, неизвестная точка, отсутствующая обязательная опция → configuration; отказ устройства, ошибки checksum / CRC / диапазона / формы значения → permanent; read-only драйвер или неподдерживаемый тип данных → unsupported.

Регистрация через **driver packs** в `${ISPF_DRIVER_PACKS_DIR}` (`LicensedDriverPackLoader` → `LicensedDriverRegistry` → `DriverCatalog`). Runtime — `DriverRuntimeService`: poll loop по `pollIntervalMs`.

Сборка packs: `./gradlew syncAllDriverPacks` → `build/driver-packs/<packId>/`. См. [licensed-driver-packs](licensed-driver-packs.md).

## Переменные устройства (driver group)

На объекте `DEVICE` переменные группы `driver` появляются при **провизионировании драйвера** (`POST /objects` с `driverId` или `PUT .../drivers/runtime/configure`), а не через автоприменение MIXIN-моделей.

### Автозапуск при старте сервера

По умолчанию сконфигурированные драйверы **стартуют автоматически** после `ApplicationReady`:

| Уровень | Настройка | По умолчанию |
|---------|-----------|---------|
| Глобально | `ispf.driver.auto-start-on-boot` / `ISPF_DRIVER_AUTO_START_ON_BOOT` (Platform Settings → Drivers) | `true` |
| На DEVICE | переменная `driverAutoStart` (чекбокс в инспекторе драйвера) | `true` |

Выключить автозапуск одного устройства: `driverAutoStart=false`. Выключить для всех: глобально `false` (нужен рестарт сервера). Остановка драйвера в runtime **не** сбрасывает `driverAutoStart` — после перезагрузки драйвер снова стартует, если настройка включена.

При создании устройства: `autoStartDriver` по умолчанию `true` (старт сразу + сохранение настройки).

`DeviceProvisioningService` → `SystemObjectStructureService.ensureDeviceDriverStructure()` встраивает схему (`driverId`, `driverStatus`, `driverPollIntervalMs`, `driverConfigJson`, `driverPointMappingsJson`, `status`) из blueprint без записи в каталог моделей и без `appliedBlueprintIds`.

Вспомогательная примесь `device-driver-v1` (при включённом `fixtures-enabled`) используется для демонстрационных стендов; см. [ADR-0018](decisions/0018-fixture-models-and-cel-applicability.md).

| Переменная | Описание |
|------------|----------|
| `driverId` | ID драйвера — полный список см. таблицу ниже |
| `driverStatus` | `STOPPED` / `RUNNING` / `ERROR` |
| `driverPollIntervalMs` | Интервал опроса |
| `driverConfigJson` | JSON конфигурации |
| `driverPointMappingsJson` | JSON: `variableName → pointId` (legacy string) или extended object с Haystack metadata (BL-59) |

### Extended point mappings (BL-59)

Legacy-формат — строка с адресом протокола на переменную:

```json
{
  "temperature": "HOLDING:1:40001",
  "status": "COIL:1:0"
}
```

Extended object добавляет Haystack-теги для экспорта (`GET /api/v1/platform/haystack/export`) без отдельных переменных на каждую точку:

```json
{
  "sineWave": {
    "point": "sim",
    "haystackTags": ["point", "sensor", "temp"],
    "unit": "°C",
    "dis": "Sine wave"
  },
  "status": "sim"
}
```

| Поле | Алиасы | Назначение |
|------|--------|------------|
| `point` | `address`, `pointId` | Адрес протокола (как в legacy-строке) |
| `haystackTags` | `tags` | Маркерные теги для Haystack export |
| `unit` | — | Единица измерения (`°C`, `kW`, …) |
| `dis` | — | Отображаемое имя точки в export |

Runtime poll/write использует только адрес протокола; поля Haystack игнорируются драйвером, но попадают в semantic export. Переменные с `historyEnabled` экспортируются всегда; без history — только если в маппинге есть метаданные Haystack.

**Пример BACnet** (`analog-value:1:present-value`):

```json
{
  "supplyTemp": {
    "address": "analog-value:1:present-value",
    "haystackTags": ["point", "sensor", "temp", "supply"],
    "unit": "°C",
    "dis": "Supply air temperature"
  }
}
```

**Пример OPC UA** (`ns=2;s=TagName`):

```json
{
  "chillerKw": {
    "point": "ns=2;s=Chiller/ElectricPower",
    "tags": ["point", "sensor", "power"],
    "unit": "kW",
    "dis": "Chiller electric power"
  }
}
```

Demo: `root.platform.devices.lab-userA-01` (`HaystackBlueprintBootstrap.DEMO_POINT_MAPPINGS`).

Brick export (BL-60): примените mixin `brick-metadata-v1`, задайте URI `brickClass` на устройстве → `GET /api/v1/platform/brick/export?format=jsonld|turtle`. `brick:hasPoint` формируется из тех же маппингов точек.

## REST Runtime API

```http
POST /api/v1/drivers/runtime/start?devicePath=root.platform.devices.demo-sensor-01
POST /api/v1/drivers/runtime/stop?devicePath=...
POST /api/v1/drivers/runtime/poll?devicePath=...&pointId=<optional>
POST /api/v1/drivers/runtime/write?devicePath=...&pointId=<variableName>
PUT  /api/v1/drivers/runtime/configure?devicePath=...
GET  /api/v1/drivers/runtime/status?devicePath=...
GET  /api/v1/drivers/runtime/browse?devicePath=...&nodeId=<optional>
```

`poll` без `pointId` обновляет все привязанные точки; с `pointId` — только один ключ маппинга (BL-84).

`write` body — `DataRecord` с полем `value` (число, boolean или string). `pointId` — ключ из `driverPointMappingsJson` (имя переменной).

**AuthZ:** для device-scoped вызовов нужна object ACL — `READ` для `status` / `browse` / `poll`; `WRITE` для `configure` / `start` / `stop` / `write` / `catalog/import-points` (поверх HTTP CONFIG и tenant scope). Загрузка/удаление shared SNMP catalog — роль configurator.

## Driver packs (не встроены в server JAR)

Каждый протокол — отдельный pack (`ispf-driver-*`). Без установленных packs `GET /api/v1/drivers` пуст.

### virtual (`ispf-driver-virtual`)

Симулятор «из коробки» для стендов без железа. **Без профилей** — один poll записывает многотипную телеметрию
(`temperature`+quality, волны, meter/flow, geo, таблицы, binary, boolean, `status`). Амплитуды и период задаются в
`driverConfigJson`. Доменные стенды (Mini-TEC, tank-farm, OGP) обогащают объект через
**mixin blueprints** (переменные + binding rules / functions), а не через `driverConfigJson.profile`.

Пример конфига:

```json
{
  "baseTemperature": "22.0",
  "amplitude": "15.0",
  "periodSec": "60",
  "sineAmplitude": "10.0",
  "sawtoothAmplitude": "5.0",
  "litersPerSecond": "120",
  "filling": "true"
}
```

Рекомендуемая модель: `virtual-unified-v1` (или более узкая `virtual-lab-v1` для волн). Агент: `create_virtual_device`.

### mqtt (`ispf-driver-mqtt`)

Eclipse Paho `org.eclipse.paho.client.mqttv3` — только MQTT **3.1.1**.

Специфичные возможности протокола MQTT 5 (пользовательские свойства, истечение сессии, коды причин, псевдонимы тем и разделяемые подписки) **не входят в задачи** этого драйвера 3.1.1. Брокеры, требующие исключительно MQTT 5, этим пакетом не обслуживаются.

Конфиг: `brokerUrl`, `topicPrefix`, `clientId`, credentials.

Маппинг точек: `variableName → mqttTopicSuffix`.

Loopback-тест: `MqttDeviceDriverTest` (встроенный moquette broker, subscribe + publish write).

`sparkplug-b` использует ту же сессию Paho mqttv3 (MQTT 3.1.1) плюс кодек Sparkplug B protobuf.

### modbus-tcp (`ispf-driver-modbus`)

j2mod, Modbus TCP. Poll/read/write через `readPoints` / `writePoint`.

Формат точки: `slaveId:registerType:address[:count]`

Типы регистров: `HOLDING`, `INPUT`, `COIL`, `DISCRETE`.

Write (`writePoint`):

| Тип | Modbus function | Поле в `DataRecord` |
|-----|-----------------|---------------------|
| `HOLDING` | по умолчанию FC16; `holdingWriteFc=6` — FC06 на слово | Сначала `value`, затем `raw` (число или числовая строка). Типизированные mapping кодируются с byte order. `INT16`/`UINT16` — `Math.rint` (`250.7` → `251`). `RAW` — ровно один регистр |
| `COIL` | FC5; при отрицательном `coilFrameOffset` — FC15 read-modify-write lead-in | `value` (boolean / 0/1) |
| `INPUT`, `DISCRETE` | — | только чтение, ошибка |

Конфиг: `host`, `port`, `timeoutMs`, `pollIntervalMs`, плюс:

| Ключ | По умолчанию | Смысл |
|------|--------------|--------|
| `holdingWriteFc` | `16` | `6` = FC06 на слово; `16` = FC16 (обычно для FLOAT32) |
| `pollMaxGap` | `0` | Макс. дыра между тегами в одном FC-кадре. `0` — только стык встык (безопасно для ПЛК с exception 02 на дырах). Для плотных карт можно поднять (например `16`) |
| `holdingFrameOffset` / `inputFrameOffset` / `coilFrameOffset` / `discreteFrameOffset` | `0` | Неположительный сдвиг старта PDU (`-N..0`). Отрицательный offset на записи делает read-modify-write lead-in — параллельные правки ПЛК в эти адреса могут быть перезаписаны |

### modbus-rtu (`ispf-driver-modbus-rtu`)

j2mod, Modbus RTU serial. Тот же формат точек и матрица записи, что у `modbus-tcp`.

Write: `HOLDING` (FC6), `COIL` (FC5); `INPUT`/`DISCRETE` — только чтение.

Конфиг: `serialPort`, `baudRate`, `dataBits`, `stopBits`, `parity`, `timeoutMs`, `pollIntervalMs`.

### snmp (`ispf-driver-snmp`)

SNMP4J, v1/v2c/v3 GET/SET (v3: USM MD5/SHA + DES/AES128).

**Библиотека MIB (capability драйвера):** загрузка `.mib` в **общую** библиотеку драйвера `snmp`
(`${ISPF_DRIVER_PACKS_DIR}/snmp/mibs` или `ISPF_SNMP_MIBS_DIR`). Все SNMP-устройства видят одну
библиотеку; выбор OBJECT-TYPE создаёт переменные и `driverPointMappingsJson` **только на текущем
устройстве**. У скаляров добавляется `.0`; для колонок таблиц нужен явный индекс (live WALK в v1 нет).
Лёгкий SMIv2-парсер OBJECT-TYPE — в driver pack, не сервис платформы.
API: `/api/v1/drivers/runtime/catalog/*`.

Формат точки: `oid`, `oid:VALUE_KIND` (`STRING`, `INTEGER`, …), или `oid:VALUE_KIND:optional` — последний вариант не прерывает poll при отсутствии OID (например `hrProcessorLoad` на Windows SNMP agent).

Loopback-тест: `SnmpDeviceDriverTest` + in-process `SnmpLoopbackAgent` (GET/SET v2c).

Демо `snmp-localhost`: MIB-II + HOST-RESOURCES-MIB + IF-MIB (см. модель `snmp-agent-v1` и дашборд `snmp-host-monitoring`):

| Переменная | OID |
|------------|-----|
| `sysName` | 1.3.6.1.2.1.1.5.0 |
| `sysDescr` | 1.3.6.1.2.1.1.1.0 |
| `sysUpTime` | 1.3.6.1.2.1.1.3.0 |
| `sysLocation` | 1.3.6.1.2.1.1.6.0 |
| `sysContact` | 1.3.6.1.2.1.1.4.0 |
| `hrMemorySize` | 1.3.6.1.2.1.25.2.2.0 |
| `hrSystemProcesses` | 1.3.6.1.2.1.25.1.6.0 |
| `hrSystemNumUsers` | 1.3.6.1.2.1.25.1.5.0 |
| `ifNumber` | 1.3.6.1.2.1.2.1.0 |
| `ifInOctets` | 1.3.6.1.2.1.2.2.1.10.2 (типичный индекс Linux NIC — 2) |
| `ifOutOctets` | 1.3.6.1.2.1.2.2.1.16.2 |
| `hrProcessorLoad` | 1.3.6.1.2.1.25.3.3.1.2.196608 (опционально — индекс hrDevice в Linux) |

Конфиг v2c:

```json
{
  "host": "127.0.0.1",
  "port": "161",
  "community": "public",
  "version": "2c",
  "timeoutMs": "3000",
  "retries": "1"
}
```

Конфиг v3 (дополнительно; по умолчанию `authProtocol: SHA`, `privProtocol: AES` — устаревшие `MD5`/`DES` доступны явной настройкой):

```json
{
  "version": "3",
  "securityName": "snmpuser",
  "authProtocol": "SHA",
  "authPassphrase": "authpass",
  "privProtocol": "AES",
  "privPassphrase": "privpass"
}
```

### http (`ispf-driver-http`)

HTTP/HTTPS client (Java HttpClient). Опрос REST и опциональная запись POST/PUT/PATCH.

Для **email / SMS / webhook** используйте отдельные драйверы `email`, `sms`, `webhook` (см. ниже).

Маппинг точек: `path`, `GET:path`, `HEAD:path`, `POST:path`, полный URL, суффикс `:json`.

```json
{
  "baseUrl": "http://127.0.0.1:8080",
  "timeoutMs": "5000"
}
```

Возможности: **read**, **write**. Зрелость: **production**.

### email (`ispf-driver-email`)

Шлюз email: POST JSON `{to,subject,body}` на **свой** `relayUrl` устройства.

Конфиг: `relayUrl` (обязателен), `timeoutMs`, опц. `defaultTo` / `defaultSubject`. Маппинг: `outbound`/`send`/`email`. Write: `to`, `subject`, `body`.

Отдельно от `imap`/`pop3` и от глобального `email-relay-url` коррелятора.

### sms (`ispf-driver-sms`)

Шлюз SMS через **HTTP SMS-relay** (`{to,body}`). Не SMPP — для SMSC используйте `smpp`.

Конфиг: `relayUrl`, `timeoutMs`, опц. `defaultTo`. Маппинг: `outbound`/`send`/`sms`.

### webhook (`ispf-driver-webhook`)

Шлюз webhook: POST JSON на `targetUrl` (алиасы `relayUrl`/`url`). Маппинг: `outbound`/`send`/`webhook`.

### haystack (`ispf-driver-haystack`)

Project Haystack HTTP JSON client (SkySpark, FIN, Haxall). Только poll v0.1: batch `read` по ref, проверка подключения через `about`.

Маппинг точек: Haystack ref id (`site.equip.supplyTemp` или `@site.equip.supplyTemp`).

```json
{
  "baseUrl": "https://skyspark.example.com",
  "project": "demo",
  "username": "su",
  "password": "secret",
  "timeoutMs": "5000"
}
```

Альтернатива: `authToken` (Bearer) вместо username/password.

Пример маппингов:

```json
{
  "supplyTemp": "site.mainAhu.supplyTemp",
  "runStatus": "@site.mainAhu.run"
}
```

Переменная: `value` (число), `valueText` (bool/string), `ref`, `unit`, `dis`. Только чтение (v0.1).

Loopback-тест: `HaystackDeviceDriverTest` (встроенный `HttpServer` + JSON grid).

Зрелость: **production** (poll/read). Вне scope v0.1: `watch`/subscribe, `pointWrite`, `hisRead`, Zinc codec.

### icmp (`ispf-driver-icmp`)

Доступность хоста (ICMP / `InetAddress.isReachable`).

Маппинг точек: hostname или IP на переменную; пустое значение — `host` из конфига.

```json
{
  "host": "127.0.0.1",
  "timeoutMs": "3000"
}
```

Переменная получает: `reachable`, `latencyMs`, `host`.

Зрелость: **BETA** (компактная проба `InetAddress.isReachable`, меньше 100 строк кода). Loopback-тест: `IcmpDeviceDriverTest` (localhost-доступность).

### ssh (`ispf-driver-ssh`)

Удалённое выполнение shell-команды (JSch).

Маппинг точек: команда на переменную, например `uptime`.

```json
{
  "host": "10.0.0.10",
  "port": "22",
  "username": "admin",
  "password": "secret",
  "timeoutMs": "10000"
}
```

Переменная: `value` (stdout), `exitCode`, `stderr`.

Зрелость: **production**. Loopback-тест: `SshDeviceDriverTest` (встроенный Apache MINA SSHD server). Ограничение: `StrictHostKeyChecking=no` — для production-хостов ключи проверяйте вне драйвера (host keys не верифицируются).

### coap (`ispf-driver-coap`)

CoAP client (Eclipse Californium), GET ресурсов IoT-устройств.

Маппинг точек: путь `/sensor/temp` или полный `coap://host:5683/...`

```json
{
  "host": "127.0.0.1",
  "port": "5683",
  "timeoutMs": "5000"
}
```

Loopback-тест: `CoapDeviceDriverTest` (in-process Californium CoAP server).

Зрелость: **production** (poll/read; Observe не поддерживается).

## Зарегистрированный каталог драйверов (163)

Поле `maturity` в `GET /api/v1/drivers`: `PRODUCTION`, `BETA`, `STUB`. Метки задаются в `DriverProductionMatrix` / `DriverMaturityRegistry` на сервере и отображаются в Web Console при выборе драйвера.

Поле `capabilities` — строковый набор из `DriverCapabilityRegistry` / `DriverProductionMatrix` (ADR-0022): `read`, `write`, `subscribe`, `discovery`, `observed_at`, `quality`. Пример: `opcua` → `read`, `write`, `subscribe`, `discovery`, `observed_at`.

`evidence` — `LOOPBACK_VERIFIED` или `FIELD`. `FIELD` — именной заводской допуск (`DriverEvidenceRegistry`); этот набор пуст, поэтому каждый драйвер каталога — `LOOPBACK_VERIFIED`. `readOnly` истинен, когда нет `write`. Веб-консоль показывает оба признака рядом с бейджем зрелости. `list_drivers` возвращает те же поля.

### Уровни доказанности (что подтверждено фактически)

Зрелость в реестре (`maturity`) — метка уровня кода. Ниже в каталоге указан также **уровень доказанности**, выводимый из свидетельств (`tools/driver-readiness-audit.py`, проверяется `ContextPackContractParityTest`). В тендерах и приёмочных документах используйте уровень доказанности, а не метку реестра:

| Уровень | Правило |
|---------|---------|
| `PRODUCTION` | В реестре `PRODUCTION` **и** выполнено хотя бы одно: именная проверка на площадке в `DriverEvidenceRegistry` (`FIELD`); реальный сторонний партнёр в матрице CI `driver-interop.yml` (Mosquitto, стенды Modbus/OPC UA/SNMP/BACnet/IEC 104/DNP3/DLMS/EtherNet-IP/S7); у драйвера по построению нет внешнего партнёра (`virtual`, `file`, `folder`, `application`, `flexible`, `jdbc`) |
| `LAB-TESTED` | В реестре `PRODUCTION`, но подтверждением служит только лабораторный кодек в одном процессе и loopback-тест: нет стороннего партнёра, реального устройства и полевой проверки. **Нельзя** выдавать за проверенный в промышленной эксплуатации |
| `BETA` / `STUB` | Совпадает с меткой реестра |

Итого: **22** `PRODUCTION`, **91** `LAB-TESTED`, **50** `BETA`, **0** `STUB` (в реестре `PRODUCTION` — 113). Драйвер получает уровень `PRODUCTION` только после добавления стенда в interop-лабораторию или именной проверки `FIELD`, а не правкой документации.

Расшифровка кодов готовности (`readiness`): `READY_LAB` — в реестре `PRODUCTION`, есть исходники и loopback-тест (лабораторный уровень, не полевой); `PARTIAL` — `BETA` или неполная реализация; `SHELL_BETA` — оболочка из top-20 в статусе `BETA`; `STUB_LAB` — заглушка протокола с тестом контракта пакета.

### Порядок перевода драйверов из `BETA` в `PRODUCTION` и допуск к площадке

В текущем каталоге (`DriverProductionMatrix`) **113** драйверов уровня **`PRODUCTION`**, **50** — **`BETA`**, пустых заглушек **`STUB`** — **0** (`READY_LAB=113`, `PARTIAL=48`, `SHELL_BETA=2`, `STUB_LAB=0`; `ispf-driver-stub-kit` используется как заготовка при добавлении новых протоколов). Перевод драйвера из `BETA` в `PRODUCTION` выполняется по запросу проектной команды ([ADR-0002](decisions/0002-dogfooding-gate.md) и [допуск драйверов](driver-promotion.md)):

1. Проектная команда фиксирует целевое устройство, маппинг точек и приёмочный сценарий.
2. В модуле `ispf-driver-<id>` дорабатывается полный кодек и добавляется тест обмена с эмулятором/стендом (`DriverMaturityEvidence`).
3. Обновляется запись в `DriverProductionMatrix` и перегенерируется каталог (`python tools/driver-stubs/generate-driver-catalog-docs.py`).

Основные драйверы, остающиеся в статусе `BETA`:

| `driverId` | Зрелость | Готовность | Причина |
|------------|----------|------------|---------|
| `corba` | BETA | `PARTIAL` | Оболочка подключения CORBA IIOP — требует внешней ORB |
| `opc-da`, `opc-bridge` | BETA | `SHELL_BETA` | Оболочки Classic OPC — рекомендуется использовать `opcua` или внешний шлюз DA→UA |
| `icmp`, `smb`, `wmi` | BETA | `PARTIAL` | Компактные пробы либо зависимость от Windows-окружения без Linux-стенда в CI |
| TCP-шлюзы полевых шин и лабораторные подмножества (`profinet`, `ethercat`, `iec61850`, `profibus`, `canopen`, `zigbee`, `bluetooth-le`, `grpc`, `pulsar` и др.) | BETA | `PARTIAL` | Передача кадра поверх TCP без аппаратного уровня шины или подмножество протокола |

### Полный каталог `driverId`

Что делает каждый драйвер (все packs из `gradle/driver-packs.json`, зрелость из `DriverProductionMatrix`):

| `driverId` | Модуль | Уровень доказанности | Зрелость в реестре | Лицензия | Назначение |
|------------|--------|----------------------|--------------------|----------|------------|
| `amqp` | `ispf-driver-amqp` | LAB-TESTED | PRODUCTION | Apache-2.0 | AMQP 0-9-1 Driver: AMQP 0-9-1 subset (header/start/tune/open/channel/basic.publish+get) — NOT AMQP 1.0, NOT full RabbitMQ feature set (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `ansi-c12` | `ispf-driver-ansi-c12` | BETA | BETA | Apache-2.0 | ANSI C12 Lab Driver: ANSI C12 meter lab over TCP (logon + standard tables); not ANSI C12.18/C12.22 certified probe or relay (бета: подмножество протокола или оболочка) |
| `application` | `ispf-driver-application` | PRODUCTION | PRODUCTION | Apache-2.0 | Локальные shell/скрипты → переменные ISPF |
| `as-interface` | `ispf-driver-as-interface` | BETA | BETA | Apache-2.0 | AS-Interface Driver: AS-Interface master call over TCP gateway; not AS-i PHY (бета: подмножество протокола или оболочка) |
| `asterisk` | `ispf-driver-asterisk` | LAB-TESTED | PRODUCTION | Apache-2.0 | Asterisk Manager Interface (AMI) |
| `aws-iot-core` | `ispf-driver-aws-iot-core` | BETA | BETA | Apache-2.0 | AWS IoT Core Driver: MQTT 3.1.1 client with AWS IoT–shaped topic mappings (not full IoT Core SDK / SigV4) (бета: подмножество протокола или оболочка) |
| `azure-iot-hub` | `ispf-driver-azure-iot-hub` | BETA | BETA | Apache-2.0 | Azure IoT Hub Driver: MQTT 3.1.1 client with Azure IoT Hub topic conventions (not full IoT Hub SDK) (бета: подмножество протокола или оболочка) |
| `bacnet` | `ispf-driver-bacnet` | PRODUCTION | PRODUCTION | Apache-2.0 | BACnet/IP клиент (clean-room codec) |
| `bacnet-mstp` | `ispf-driver-bacnet-mstp` | BETA | BETA | Apache-2.0 | BACnet MS/TP TCP Driver: BACnet MS/TP clause-9 over TCP serial-server: frame type 5 Read/WriteProperty; not native RS-485 MS/TP master (бета: подмножество протокола или оболочка) |
| `barcode-scanner` | `ispf-driver-barcode-scanner` | LAB-TESTED | PRODUCTION | Apache-2.0 | Barcode scanner Driver: TCP newline-terminated scan stream: last-scan reads, value+CRLF writes (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `beckhoff-ads` | `ispf-driver-beckhoff-ads` | LAB-TESTED | PRODUCTION | Apache-2.0 | Beckhoff ADS Driver: Reads/writes ADS variables by indexGroup/indexOffset over AMS/TCP (INT/DINT/REAL/STRING) (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `bluetooth-le` | `ispf-driver-bluetooth-le` | BETA | BETA | Apache-2.0 | Bluetooth H4 HCI Driver: H4 HCI commands over TCP; not a BLE radio and not a full GATT client; HCI_Reset and HCI_Read_BD_ADDR (бета: подмножество протокола или оболочка) |
| `camera-ai` | `ispf-driver-camera-ai` | LAB-TESTED | PRODUCTION | Apache-2.0 | Camera AI edge Driver: HTTP/1.1 client for edge vision/AI inference endpoints (GET read / POST write; no TLS) (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `canbus-gateway` | `ispf-driver-canbus-gateway` | BETA | BETA | Apache-2.0 | CAN bus gateway Driver: CAN via LAWICEL SLCAN over TCP (standard t frames); not SocketCAN / Peak-Vector SDK (бета: подмножество протокола или оболочка) |
| `canopen` | `ispf-driver-canopen` | BETA | BETA | Apache-2.0 | CANopen Driver: CANopen SDO via LAWICEL SLCAN over TCP (standard t frames); not SocketCAN / CiA stack / Vector-Peak SDK (бета: подмножество протокола или оболочка) |
| `cc-link` | `ispf-driver-cc-link` | BETA | BETA | Apache-2.0 | CC-Link SLMP 3E Driver: MELSEC SLMP 3E binary (MC protocol) over TCP for D/R/W devices; CC-Link IE gateway path, not CC-Link RS-485 ASIC / CLPA stack (бета: подмножество протокола или оболочка) |
| `cc-link-ie` | `ispf-driver-cc-link-ie` | BETA | BETA | Apache-2.0 | CC-Link IE SLMP 3E Driver: MELSEC SLMP 3E binary (MC protocol) over TCP for D/R/W via CC-Link IE gateway; not CC-Link RS-485 ASIC / IE Field ASIC / CLPA stack (бета: подмножество протокола или оболочка) |
| `coap` | `ispf-driver-coap` | LAB-TESTED | PRODUCTION | Apache-2.0 | CoAP GET клиент (только чтение) |
| `codesys` | `ispf-driver-codesys` | BETA | BETA | Apache-2.0 | CODESYS Gateway Driver: CODESYS-lab text GET/SET gateway on TCP 1217 — not CODESYS network protocol / PLCHandler (бета: подмножество протокола или оболочка) |
| `controlnet` | `ispf-driver-controlnet` | BETA | BETA | Apache-2.0 | ControlNet CIP Driver: ControlNet CIP Get_Attribute_Single over TCP gateway; not native ControlNet coax (бета: подмножество протокола или оболочка) |
| `corba` | `ispf-driver-corba` | BETA | BETA | Apache-2.0 | CORBA IIOP TCP shell (без ORB в современном JDK) |
| `cwmp` | `ispf-driver-cwmp` | LAB-TESTED | PRODUCTION | Apache-2.0 | TR-069/CWMP Inform + Get/SetParameterValues |
| `dali` | `ispf-driver-dali` | BETA | BETA | Apache-2.0 | DALI Driver: IEC 62386 DALI forward frames (two bytes) over TCP; not native Manchester PHY / vendor USB dongle SDK (бета: подмножество протокола или оболочка) |
| `delta-dvp` | `ispf-driver-delta-dvp` | LAB-TESTED | PRODUCTION | Apache-2.0 | Delta DVP Driver: Modbus TCP FC3/FC6 for Delta DVP/AS holding registers (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `device-net` | `ispf-driver-device-net` | BETA | BETA | Apache-2.0 | DeviceNet CIP Driver: DeviceNet CIP Get_Attribute_Single over TCP gateway; not DeviceNet CAN PHY (бета: подмножество протокола или оболочка) |
| `dhcp` | `ispf-driver-dhcp` | LAB-TESTED | PRODUCTION | Apache-2.0 | DHCP discover probe |
| `dlms` | `ispf-driver-dlms` | PRODUCTION | PRODUCTION | Apache-2.0 | DLMS/COSEM master счётчиков (TCP WRAPPER) |
| `dnp3` | `ispf-driver-dnp3` | PRODUCTION | PRODUCTION | Apache-2.0 | DNP3 TCP master — class poll, CROB latch и g41v3 analog direct operate |
| `eebus` | `ispf-driver-eebus` | BETA | BETA | Apache-2.0 | EEBus SPINE-lite TCP Lab Driver: EEBus SPINE-lite TCP lab (ASCII GET/SET); not SHIP TLS/SPINE stack, not official EEBus SDK (бета: подмножество протокола или оболочка) |
| `email` | `ispf-driver-email` | LAB-TESTED | PRODUCTION | Apache-2.0 | Исходящая почта через HTTP relay |
| `enocean` | `ispf-driver-enocean` | LAB-TESTED | PRODUCTION | Apache-2.0 | EnOcean Driver: EnOcean ESP3 serial-over-TCP (sync 0x55, CRC8 poly 0x07); not Alliance SDK / TCM radio PHY (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `ethercat` | `ispf-driver-ethercat` | BETA | BETA | Apache-2.0 | EtherCAT Datagram Driver: EtherCAT datagram over TCP (LRD/LWR logical access); not IgH / SOEM / hard RT master (бета: подмножество протокола или оболочка) |
| `ethernet-ip` | `ispf-driver-ethernet-ip` | PRODUCTION | PRODUCTION | Apache-2.0 | EtherNet/IP CIP UCMM Read/Write Tag (класс Allen-Bradley) |
| `ethernet-powerlink` | `ispf-driver-ethernet-powerlink` | BETA | BETA | Apache-2.0 | Ethernet POWERLINK Driver: POWERLINK frame over TCP gateway; not a hard MN (бета: подмножество протокола или оболочка) |
| `fanuc-focas` | `ispf-driver-fanuc-focas` | BETA | BETA | Apache-2.0 | Fanuc FOCAS Gateway Lab Driver: FOCAS-shaped TCP gateway lab — length-prefixed ASCII pmc/cnc/stat on 8193; not FOCAS library / proprietary SDK / real CNC (бета: подмножество протокола или оболочка) |
| `fatek` | `ispf-driver-fatek` | LAB-TESTED | PRODUCTION | Apache-2.0 | Fatek FACON Driver: Fatek FACON ASCII command 46/47 register read-write over TCP (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `file` | `ispf-driver-file` | PRODUCTION | PRODUCTION | Apache-2.0 | Опрос локального файла (метаданные/содержимое) |
| `flexible` | `ispf-driver-flexible` | PRODUCTION | PRODUCTION | Apache-2.0 | Гибкий TCP/UDP poller с настраиваемым framing |
| `folder` | `ispf-driver-folder` | PRODUCTION | PRODUCTION | Apache-2.0 | Опрос содержимого локальной директории |
| `foundation-fieldbus` | `ispf-driver-foundation-fieldbus` | BETA | BETA | Apache-2.0 | Foundation Fieldbus HSE Driver: Foundation Fieldbus length-prefixed HSE-style probe over TCP; not an FDA session and not native H1 (бета: подмножество протокола или оболочка) |
| `fuji-sph` | `ispf-driver-fuji-sph` | BETA | BETA | Apache-2.0 | Fuji SPH Driver: Fuji SPH/MICREX computer-link ASCII lab (D/M/R) over TCP — not MICREX-SX (бета: подмножество протокола или оболочка) |
| `ge-srtp` | `ispf-driver-ge-srtp` | BETA | BETA | Apache-2.0 | GE SRTP Driver: SRTP-lab MAILBOX read/write for %R/%AI/%AQ/%I/%Q over TCP — not full SRTP (бета: подмножество протокола или оболочка) |
| `genicam` | `ispf-driver-genicam` | LAB-TESTED | PRODUCTION | Apache-2.0 | GenICam Driver: GigE Vision GVCP discovery over UDP (control-protocol header starting 42 01 00 02); not GVSP stream / GenTL / camera SDK (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `gps-tracker` | `ispf-driver-gps-tracker` | PRODUCTION | PRODUCTION | Apache-2.0 | TCP listener GPS/M2M трекеров |
| `graph-db` | `ispf-driver-graph-db` | LAB-TESTED | PRODUCTION | Apache-2.0 | Запросы к графовой БД (Neo4j / Gremlin) |
| `graphql` | `ispf-driver-graphql` | LAB-TESTED | PRODUCTION | Apache-2.0 | GraphQL Driver: POSTs GraphQL queries (and optional mutations) over HTTP and maps data fields to points (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `grpc` | `ispf-driver-grpc` | BETA | BETA | Apache-2.0 | gRPC HTTP/2 Lab Driver: lab HTTP/2 preface and empty SETTINGS; not HPACK and not a protobuf RPC (бета: подмножество протокола или оболочка) |
| `hart-ip` | `ispf-driver-hart-ip` | LAB-TESTED | PRODUCTION | Apache-2.0 | HART-IP Driver: HART-IP over TCP: session initiate and pass-through short-frame PV read (commands 1 and 3); not a full HCF stack, not an FSK modem (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `hart-serial` | `ispf-driver-hart-serial` | LAB-TESTED | PRODUCTION | Apache-2.0 | HART Serial Gateway Driver: HART short-frame over TCP serial gateway: preamble plus command 1/3 PV read; not an FSK modem, not a full HCF stack (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `haystack` | `ispf-driver-haystack` | LAB-TESTED | PRODUCTION | Apache-2.0 | Клиент Project Haystack HTTP JSON |
| `hitachi-hidic` | `ispf-driver-hitachi-hidic` | BETA | BETA | Apache-2.0 | Hitachi HIDIC Driver: Hitachi HIDIC/EH host-link ASCII lab (WR/R/M) over TCP — not verified HIDIC (бета: подмножество протокола или оболочка) |
| `http` | `ispf-driver-http` | PRODUCTION | PRODUCTION | Apache-2.0 | HTTP/HTTPS клиент (GET/POST JSON/text) |
| `http-server` | `ispf-driver-http-server` | LAB-TESTED | PRODUCTION | Apache-2.0 | Встроенный HTTP-сервер для входящих запросов |
| `icmp` | `ispf-driver-icmp` | BETA | BETA | Apache-2.0 | ICMP ping / проверка доступности и RTT |
| `idec-microsmart` | `ispf-driver-idec-microsmart` | LAB-TESTED | PRODUCTION | Apache-2.0 | IDEC MicroSmart Driver: IDEC MicroSmart Host Link ASCII (D/M/R read-write) over TCP (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `iec101` | `ispf-driver-iec101` | LAB-TESTED | PRODUCTION | Apache-2.0 | IEC 60870-5-101 Driver: IEC 60870-5-101 unbalanced FT1.2 over TCP: C_IC_NA_1, M_ME_NC_1, M_SP_NA_1, C_SC_NA_1, C_SE_NC_1. COT 1, common address 2, IOA 2, link address 1. (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `iec103` | `ispf-driver-iec103` | LAB-TESTED | PRODUCTION | Apache-2.0 | IEC 60870-5-103 Driver: IEC 60870-5-103 FT1.2 over TCP: ASDU 1/2/7/8/9/10/20/40; FUN/INF addressing; COT 1, ASDU address 1, link address 1. (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `iec104` | `ispf-driver-iec104` | PRODUCTION | PRODUCTION | Apache-2.0 | IEC 60870-5-104 клиент (телемеханика) |
| `iec104-server` | `ispf-driver-iec104-server` | PRODUCTION | PRODUCTION | Apache-2.0 | IEC 60870-5-104 сервер/slave |
| `iec61850` | `ispf-driver-iec61850` | BETA | BETA | Apache-2.0 | IEC 61850 MMS Driver: IEC 61850 MMS client over TPKT/COTP (RFC 1006) on TCP 102; not a full SCL / 61850-8-1 stack (бета: подмножество протокола или оболочка) |
| `iec61850-goose` | `ispf-driver-iec61850-goose` | BETA | BETA | Apache-2.0 | IEC 61850 GOOSE Driver: IEC 61850-8-1 GOOSE header (APPID/Length/Reserved) over UDP; not VLAN tagging / full ASN.1 GOOSE stack (бета: подмножество протокола или оболочка) |
| `iec61850-sv` | `ispf-driver-iec61850-sv` | BETA | BETA | Apache-2.0 | IEC 61850 Sampled Values Driver: IEC 61850-9-2 SAV header (APPID/Length/Reserved) over UDP; not IEC 61869 / 9-2LE full stack (бета: подмножество протокола или оболочка) |
| `iec62056` | `ispf-driver-iec62056` | LAB-TESTED | PRODUCTION | Apache-2.0 | IEC 62056-21 Mode C Driver: IEC 62056-21 Mode C ASCII readout over TCP (sign-on /?! , identification, OBIS data lines); companion to the separate DLMS/COSEM pack — not a full APDU stack (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `ieee2030-5` | `ispf-driver-ieee2030-5` | LAB-TESTED | PRODUCTION | Apache-2.0 | IEEE 2030.5 SEP2 Driver: IEEE 2030.5 (SEP2) HTTP/XML GET subset for EndDeviceList and MeterReading-style resources (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `imap` | `ispf-driver-imap` | LAB-TESTED | PRODUCTION | Apache-2.0 | Опрос IMAP почтового ящика |
| `ingress-sflow` | `ispf-driver-ingress-sflow` | LAB-TESTED | PRODUCTION | Apache-2.0 | sFlow v5 UDP listener (сырой ingress) |
| `ingress-snmp-trap` | `ispf-driver-ingress-snmp-trap` | LAB-TESTED | PRODUCTION | Apache-2.0 | SNMP trap UDP listener (сырой ingress) |
| `ingress-syslog` | `ispf-driver-ingress-syslog` | LAB-TESTED | PRODUCTION | Apache-2.0 | Syslog UDP listener (сырой ingress) |
| `interbus` | `ispf-driver-interbus` | BETA | BETA | Apache-2.0 | INTERBUS Driver: INTERBUS process image over TCP; not the Phoenix ASIC (бета: подмножество протокола или оболочка) |
| `io-link` | `ispf-driver-io-link` | BETA | BETA | Apache-2.0 | IO-Link ISDU Driver: IO-Link ISDU over TCP master gateway; not the PHY (бета: подмножество протокола или оболочка) |
| `ip-host` | `ispf-driver-ip-host` | LAB-TESTED | PRODUCTION | Apache-2.0 | Мультипроверка хоста (PING/HTTP/TCP/DNS/SMTP/FTP) |
| `ipmi` | `ispf-driver-ipmi` | LAB-TESTED | PRODUCTION | Apache-2.0 | IPMI LAN BMC probe |
| `isa100` | `ispf-driver-isa100` | BETA | BETA | Apache-2.0 | ISA100 Gateway Lab Driver: ISA100 gateway ASCII/JSON lab over TCP 4840; not ISA100.11a RF / Wireless Compliance Institute stack (бета: подмножество протокола или оболочка) |
| `j1939` | `ispf-driver-j1939` | BETA | BETA | Apache-2.0 | SAE J1939 Driver: SAE J1939 via LAWICEL SLCAN over TCP (extended T frames); not SocketCAN / ISO-TP / Vector-Peak SDK (бета: подмножество протокола или оболочка) |
| `jdbc` | `ispf-driver-jdbc` | PRODUCTION | PRODUCTION | Apache-2.0 | SQL JDBC SELECT poll |
| `jms` | `ispf-driver-jms` | LAB-TESTED | PRODUCTION | Apache-2.0 | JMS клиент (класс ActiveMQ) |
| `jmx` | `ispf-driver-jmx` | LAB-TESTED | PRODUCTION | Apache-2.0 | JMX poll атрибутов MBean (local/remote) |
| `kafka` | `ispf-driver-kafka` | LAB-TESTED | PRODUCTION | Apache-2.0 | Apache Kafka consumer/poll |
| `keyence-hostlink` | `ispf-driver-keyence-hostlink` | LAB-TESTED | PRODUCTION | Apache-2.0 | Keyence Host Link Driver: Reads/writes Keyence Host Link ASCII registers (RDS/WR) over TCP (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `knx` | `ispf-driver-knx` | LAB-TESTED | PRODUCTION | Apache-2.0 | KNX/IP Driver: KNXnet/IP Tunneling subset: search/connect + GroupValue Read/Write (cEMI) over UDP (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `knx-tp` | `ispf-driver-knx-tp` | LAB-TESTED | PRODUCTION | Apache-2.0 | KNXnet/IP Driver: KNXnet/IP SEARCH + Tunneling GroupValue Read/Write over UDP (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `ldap` | `ispf-driver-ldap` | LAB-TESTED | PRODUCTION | Apache-2.0 | LDAP search probe |
| `lonworks` | `ispf-driver-lonworks` | BETA | BETA | Apache-2.0 | LonWorks LonTalk-IP Gateway Lab Driver: LonWorks LonTalk-IP gateway lab (ASCII GET/SET); not native LonTalk twisted-pair master, not Echelon/Adesto stack (бета: подмножество протокола или оболочка) |
| `lorawan` | `ispf-driver-lorawan` | LAB-TESTED | PRODUCTION | Apache-2.0 | LoRaWAN Semtech UDP Driver: Semtech UDP packet-forwarder network server: PUSH_DATA/PUSH_ACK and PULL_DATA/PULL_ACK / PULL_RESP on UDP 1700; DevEUI point mapping. (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `ls-xgt` | `ispf-driver-ls-xgt` | LAB-TESTED | PRODUCTION | Apache-2.0 | LS XGT Driver: XGT dedicated read over TCP (not a certified FEnet stack) (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `lwm2m` | `ispf-driver-lwm2m` | LAB-TESTED | PRODUCTION | Apache-2.0 | LwM2M Driver: OMA LwM2M resource read via CoAP GET (RFC 7252); not a full bootstrap/observe stack (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `matter` | `ispf-driver-matter` | BETA | BETA | Apache-2.0 | Matter Controller Gateway Lab Driver: Matter TCP gateway lab (newline JSON attr/cmd on 5540); not CSA Matter operational messages / CHIP SDK / Thread-BLE commissioning (бета: подмножество протокола или оболочка) |
| `mbus` | `ispf-driver-mbus` | LAB-TESTED | PRODUCTION | Apache-2.0 | M-Bus протокол счётчиков (read-only v0.1) |
| `message-stream` | `ispf-driver-message-stream` | LAB-TESTED | PRODUCTION | Apache-2.0 | Универсальный TCP/UDP поток сообщений |
| `mitsubishi-melsec` | `ispf-driver-mitsubishi-melsec` | LAB-TESTED | PRODUCTION | Apache-2.0 | Mitsubishi MELSEC Driver: Reads/writes MELSEC D registers via MC Protocol 3E binary (SLMP-compatible) over TCP (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `mitsubishi-slmp` | `ispf-driver-mitsubishi-slmp` | LAB-TESTED | PRODUCTION | Apache-2.0 | Mitsubishi SLMP Driver: Reads/writes Mitsubishi PLC D registers via SLMP 3E binary over TCP (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `modbus-rtu` | `ispf-driver-modbus-rtu` | PRODUCTION | PRODUCTION | Apache-2.0 | Modbus RTU master по последовательному порту |
| `modbus-tcp` | `ispf-driver-modbus` | PRODUCTION | PRODUCTION | Apache-2.0 | Modbus TCP master (чтение/запись holding/input/coils) |
| `modbus-udp` | `ispf-driver-modbus-udp` | PRODUCTION | PRODUCTION | Apache-2.0 | Modbus UDP master |
| `modem-at` | `ispf-driver-modem-at` | LAB-TESTED | PRODUCTION | Apache-2.0 | GSM/cellular AT-команды (TCP/serial) |
| `mqtt` | `ispf-driver-mqtt` | PRODUCTION | PRODUCTION | Apache-2.0 | MQTT 3.1.1 клиент (Paho mqttv3): подписка на топики и опциональная запись/publish |
| `mqtt-sn` | `ispf-driver-mqtt-sn` | LAB-TESTED | PRODUCTION | Apache-2.0 | MQTT-SN Driver: MQTT-SN 1.2 UDP client: CONNECT, REGISTER/SUBSCRIBE, PUBLISH QoS1 (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `mtconnect` | `ispf-driver-mtconnect` | LAB-TESTED | PRODUCTION | Apache-2.0 | MTConnect Driver: HTTP/1.1 GET of MTConnect Agent /current or /sample XML; extracts data-item values (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `nats` | `ispf-driver-nats` | LAB-TESTED | PRODUCTION | Apache-2.0 | NATS Driver: NATS text protocol client: INFO/CONNECT, SUB for reads, PUB for writes (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `nmea` | `ispf-driver-nmea` | LAB-TESTED | PRODUCTION | Apache-2.0 | Разбор NMEA 0183 (GNSS/датчики) |
| `ocpp` | `ispf-driver-ocpp` | LAB-TESTED | PRODUCTION | Apache-2.0 | OCPP Driver: OCPP 1.6 JSON Charge Point subset (BootNotification/Heartbeat/StatusNotification) over WebSocket (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `odata` | `ispf-driver-odata` | LAB-TESTED | PRODUCTION | Apache-2.0 | OData Driver: Polls OData JSON v4 subset endpoints (value array / property) over HTTP GET (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `odbc` | `ispf-driver-odbc` | LAB-TESTED | PRODUCTION | Apache-2.0 | ODBC через внешний JDBC bridge JAR (SQL read) |
| `omron-fins` | `ispf-driver-omron-fins` | LAB-TESTED | PRODUCTION | Apache-2.0 | Omron FINS ПЛК (read-only v0.1) |
| `onvif` | `ispf-driver-onvif` | LAB-TESTED | PRODUCTION | Apache-2.0 | ONVIF Device Driver: ONVIF Device SOAP subset: GetDeviceInformation, GetCapabilities, Get/SetHostname (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `opc-ae` | `ispf-driver-opc-ae` | BETA | BETA | Apache-2.0 | OPC A&E HTTP/JSON Gateway Lab Driver: HTTP/JSON A&E gateway lab — not OPC Classic DCOM A&E; newline JSON alarm poll / ack / enable over TCP (бета: подмножество протокола или оболочка) |
| `opc-bridge` | `ispf-driver-opc-bridge` | BETA | BETA | Apache-2.0 | Оболочка OPC/LON TCP bridge |
| `opc-da` | `ispf-driver-opc-da` | BETA | BETA | Apache-2.0 | Оболочка OPC Classic DA (нужен Windows DCOM/bridge) |
| `opc-hda` | `ispf-driver-opc-hda` | BETA | BETA | Apache-2.0 | OPC HDA HTTP/JSON Gateway Lab Driver: HDA gateway lab — not OPC Classic DCOM HDA; HTTP/JSON last-value / raw sample poll and lab insert over TCP (бета: подмножество протокола или оболочка) |
| `opcua` | `ispf-driver-opcua` | PRODUCTION | PRODUCTION | Apache-2.0 | OPC UA клиент (Eclipse Milo): poll/subscribe/write/browse |
| `opcua-pubsub` | `ispf-driver-opcua-pubsub` | BETA | BETA | Apache-2.0 | OPC UA PubSub UADP/UDP Lab Driver: lab UADP version/publisher header; not a full OPC UA PubSub DataSetMessage or security stack (бета: подмножество протокола или оболочка) |
| `opcua-server` | `ispf-driver-opcua-server` | PRODUCTION | PRODUCTION | Apache-2.0 | OPC UA сервер (Eclipse Milo), публикация переменных ISPF |
| `openadr` | `ispf-driver-openadr` | LAB-TESTED | PRODUCTION | Apache-2.0 | OpenADR Driver: OpenADR 2.0b oadrPoll VEN over HTTP/1.1 POST (not a full VTN or XML signature stack) (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `panasonic-mewto` | `ispf-driver-panasonic-mewto` | LAB-TESTED | PRODUCTION | Apache-2.0 | Panasonic MEWTOCOL Driver: Reads/writes Panasonic MEWTOCOL-COM ASCII D/R registers over TCP (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `plcnext` | `ispf-driver-plcnext` | BETA | BETA | Apache-2.0 | PLCnext Driver: PLCnext RSC-lab HTTP/JSON symbol read/write on port 41100 — not PLCnext RSC binary/gRPC (бета: подмножество протокола или оболочка) |
| `pop3` | `ispf-driver-pop3` | LAB-TESTED | PRODUCTION | Apache-2.0 | Опрос POP3 почтового ящика |
| `profibus` | `ispf-driver-profibus` | BETA | BETA | Apache-2.0 | PROFIBUS DP FDL-over-TCP Driver: PROFIBUS DP FDL over TCP (serial-server): SD1 station probe, SD2 slave/byte R/W; not RS-485 DP PHY / FDL ASIC (бета: подмножество протокола или оболочка) |
| `profibus-pa` | `ispf-driver-profibus-pa` | BETA | BETA | Apache-2.0 | PROFIBUS PA FDL-over-TCP Driver: PROFIBUS PA FDL over TCP (serial-server): SD1/SD2 for slot/addr/pa points; not native PA PHY / DP-PA coupler (бета: подмножество протокола или оболочка) |
| `profinet` | `ispf-driver-profinet` | BETA | BETA | Apache-2.0 | PROFINET DCP Driver: PROFINET DCP Identify over TCP gateway; not PROFINET RT/IRT (бета: подмножество протокола или оболочка) |
| `pulsar` | `ispf-driver-pulsar` | BETA | BETA | Apache-2.0 | Apache Pulsar Lab Driver: lab binary header plus BaseCommand CONNECT; not a protobuf broker (бета: подмножество протокола или оболочка) |
| `radius` | `ispf-driver-radius` | LAB-TESTED | PRODUCTION | Apache-2.0 | Проверка RADIUS authentication |
| `redis` | `ispf-driver-redis` | LAB-TESTED | PRODUCTION | Apache-2.0 | Redis Driver: Polls Redis keys via RESP GET and writes via SET (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `rockwell-csp` | `ispf-driver-rockwell-csp` | BETA | BETA | Apache-2.0 | Rockwell CSP Driver: CSP (PCCC-over-Ethernet) lab typed read/write (N/F/B) on TCP 2222 — not EtherNet/IP (бета: подмножество протокола или оболочка) |
| `rockwell-df1` | `ispf-driver-rockwell-df1` | LAB-TESTED | PRODUCTION | Apache-2.0 | Rockwell DF1 Driver: DF1 full-duplex protected-mode typed read/write (N/F/B) over TCP serial bridge (not native serial exclusive-owner; not EtherNet/IP CIP) (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `rtsp` | `ispf-driver-rtsp` | LAB-TESTED | PRODUCTION | Apache-2.0 | RTSP Driver: RTSP/1.0 TCP DESCRIBE client with Session/Content-Base parsing (not RTP media, not full session stack) (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `s7` | `ispf-driver-s7` | PRODUCTION | PRODUCTION | Apache-2.0 | Siemens S7 ISO-on-TCP чтение/запись ПЛК |
| `schneider-umac` | `ispf-driver-schneider-umac` | LAB-TESTED | PRODUCTION | Apache-2.0 | Schneider Unity/Modicon Driver: Modbus TCP FC3/FC6 for Modicon/Unity holding registers (not UMAS/Unity Pro proprietary) (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `scpi` | `ispf-driver-scpi` | LAB-TESTED | PRODUCTION | Apache-2.0 | SCPI Driver: Polls IEEE 488.2-style SCPI queries over TCP and writes ASCII set commands (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `secs-gem` | `ispf-driver-secs-gem` | LAB-TESTED | PRODUCTION | Apache-2.0 | SECS/GEM HSMS Driver: SEMI E37 HSMS over TCP: Select.req/rsp, S1F1/S1F2, S1F13/S1F14, S2F13/S2F14 VID, S6F1 status, S2F41 RCMD; not SECS-I serial (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `sigfox` | `ispf-driver-sigfox` | LAB-TESTED | PRODUCTION | Apache-2.0 | Sigfox Driver: Sigfox backend callback over plain HTTP/1.1 GET /uplink (no TLS; not Backend SDK) (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `sip` | `ispf-driver-sip` | LAB-TESTED | PRODUCTION | LicenseRef-NIST-PublicDomain | SIP OPTIONS/REGISTER probe доступности |
| `smb` | `ispf-driver-smb` | BETA | BETA | Apache-2.0 | Доступ к SMB/CIFS шарам |
| `smi-s` | `ispf-driver-smis` | LAB-TESTED | PRODUCTION | Apache-2.0 | SMI-S storage CIM-XML poll |
| `smpp` | `ispf-driver-smpp` | LAB-TESTED | PRODUCTION | Apache-2.0 | SMPP SMSC клиент |
| `sms` | `ispf-driver-sms` | LAB-TESTED | PRODUCTION | Apache-2.0 | Исходящие SMS через HTTP relay |
| `snmp` | `ispf-driver-snmp` | PRODUCTION | PRODUCTION | Apache-2.0 | SNMP v1/v2c/v3 клиент GET/SET |
| `soap` | `ispf-driver-soap` | LAB-TESTED | PRODUCTION | Apache-2.0 | SOAP HTTP клиент |
| `someip` | `ispf-driver-someip` | LAB-TESTED | PRODUCTION | Apache-2.0 | SOME/IP Driver: AUTOSAR SOME/IP over TCP: 16-byte big-endian header, REQUEST/RESPONSE (messageType 0x00/0x80); service:method point mapping on port 30490. (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `sparkplug-b` | `ispf-driver-sparkplug-b` | LAB-TESTED | PRODUCTION | Apache-2.0 | MQTT Sparkplug B Driver: Sparkplug B host: MQTT 3.1.1 subscribe NBIRTH/DBIRTH/DDATA, DCMD write, metric name mapping (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `ssh` | `ispf-driver-ssh` | LAB-TESTED | PRODUCTION | Apache-2.0 | Удалённое выполнение SSH (JSch) |
| `stomp` | `ispf-driver-stomp` | LAB-TESTED | PRODUCTION | Apache-2.0 | STOMP Driver: STOMP 1.2 over TCP or WebSocket. A point is destination or destination\|JSON path (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `telnet` | `ispf-driver-telnet` | LAB-TESTED | PRODUCTION | Apache-2.0 | Telnet-сессия удалённых команд |
| `thread` | `ispf-driver-thread` | LAB-TESTED | PRODUCTION | Apache-2.0 | Thread Spinel HDLC Driver: OpenThread Spinel HDLC over TCP (CMD_RESET 7E 80 01 02 92 7E); not 802.15.4 Thread radio / RCP silicon (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `toshiba-t-series` | `ispf-driver-toshiba-t-series` | BETA | BETA | Apache-2.0 | Toshiba T-series Driver: Toshiba T-series computer-link ASCII lab (D/X/Y) over TCP — not verified Toshiba computer-link (бета: подмножество протокола или оболочка) |
| `uds` | `ispf-driver-uds` | LAB-TESTED | PRODUCTION | Apache-2.0 | UDS (ISO 14229) Driver: DoIP/UDS subset over TCP (0x10/0x22/0x2E) — not full ISO-TP / ISO 13400 stack (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `unitronics` | `ispf-driver-unitronics` | LAB-TESTED | PRODUCTION | Apache-2.0 | Unitronics Driver: Unitronics PCOM ASCII (MI/MB read-write) over TCP (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `virtual` | `ispf-driver-virtual` | PRODUCTION | PRODUCTION | Apache-2.0 | Симулятор / виртуальные профили устройств для демо и тестов |
| `visa` | `ispf-driver-visa` | LAB-TESTED | PRODUCTION | Apache-2.0 | VISA-style TCP SOCKET Driver: SOCKET-only VISA-style resource strings (TCPIP::host::port::SOCKET) for SCPI-over-TCP — not NI-VISA (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `vmware` | `ispf-driver-vmware` | LAB-TESTED | PRODUCTION | Apache-2.0 | VMware vSphere SOAP (Login + RetrieveProperties) |
| `wago` | `ispf-driver-wago` | LAB-TESTED | PRODUCTION | Apache-2.0 | WAGO Driver: Modbus TCP FC3/FC6 for WAGO PFC holding registers (not CODESYS proprietary) (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `weather-station` | `ispf-driver-weather-station` | LAB-TESTED | PRODUCTION | Apache-2.0 | Weather station Driver: Davis Vantage LOOP command over TCP (LOOP\\n + ACK); not the full 99-byte Vantage packet; not a Vaisala sensor (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `web-transaction` | `ispf-driver-web-transaction` | LAB-TESTED | PRODUCTION | Apache-2.0 | Многошаговый HTTP transaction script |
| `webhook` | `ispf-driver-webhook` | LAB-TESTED | PRODUCTION | Apache-2.0 | Исходящие webhook POST JSON уведомления |
| `websocket` | `ispf-driver-websocket` | LAB-TESTED | PRODUCTION | Apache-2.0 | WebSocket Driver: RFC6455 client. useTls encrypts the socket. Retries connect unless configuration is wrong (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `weighbridge` | `ispf-driver-weighbridge` | LAB-TESTED | PRODUCTION | Apache-2.0 | Weighbridge Driver: TCP MT-SICS level 0 (S/Z/T); not every truck-scale dialect (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `wirelesshart` | `ispf-driver-wirelesshart` | BETA | BETA | Apache-2.0 | WirelessHART Gateway Driver: WirelessHART gateway via HART-IP TCP (8-byte header, pass-through); not 802.15.4 WirelessHART radio / HCF stack (бета: подмножество протокола или оболочка) |
| `wisun` | `ispf-driver-wisun` | LAB-TESTED | PRODUCTION | Apache-2.0 | Wi-SUN Border-Router CoAP Driver: CoAP RFC 7252 CON GET over UDP (port 5683); not Wi-SUN FAN PHY / FAN stack (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `wmbus` | `ispf-driver-wmbus` | LAB-TESTED | PRODUCTION | Apache-2.0 | Wireless M-Bus TCP Driver: Wireless M-Bus EN 13757-4 Format-A over TCP serial-server: CRC-16/EN-13757, CI 0x7A; not RF PHY (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `wmi` | `ispf-driver-wmi` | BETA | BETA | Apache-2.0 | Windows WMI через PowerShell (только Windows) |
| `xmpp` | `ispf-driver-xmpp` | LAB-TESTED | PRODUCTION | Apache-2.0 | XMPP клиент (Smack) |
| `yaskawa-memobus` | `ispf-driver-yaskawa-memobus` | LAB-TESTED | PRODUCTION | Apache-2.0 | Yaskawa Memobus Driver: Reads/writes Yaskawa Memobus holding registers via Modbus TCP FC3/FC6 (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |
| `zigbee` | `ispf-driver-zigbee` | BETA | BETA | Apache-2.0 | Zigbee ASH EZSP UART Driver: ASH (EZSP UART) over TCP; not 802.15.4 and not a ZCL stack (бета: подмножество протокола или оболочка) |
| `zwave` | `ispf-driver-zwave` | LAB-TESTED | PRODUCTION | Apache-2.0 | Z-Wave Serial API Driver: Z-Wave Serial API over TCP (SOF 0x01, ACK 0x06, XOR checksum); not Z-Wave RF / chipmaker SDK (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки) |

Подробные конфиги базовых драйверов — в разделах ниже. Остальные следуют тому же шаблону: `driverConfigJson` + `driverPointMappingsJson`, см. `DriverMetadata` в модуле.

### Ограничения v0.1 (нужен native / полный стек)

| `driverId` | Что есть сейчас | Для production |
|------------|-----------------|----------------|
| `dlms` | TCP WRAPPER + read/write | Gurux association (auth NONE v0.2) |
| `opc-da` | status / proxy TCP | Windows DCOM bridge |
| `corba` | IIOP TCP | JDK CORBA удалён; используйте bridge |
| Пакеты уровня `BETA` (50 драйверов) | Лабораторное подмножество или TCP-шлюз + loopback-тест (`SHELL_BETA` / `PARTIAL`; заглушек `STUB` не осталось — `0`) | Аппаратный стенд и полевой пилот через [допуск драйверов](driver-promotion.md) → `PRODUCTION` / `FIELD` |
| `wmi` | PowerShell | Только Windows |

### Примеры (кратко)

### opcua (`ispf-driver-opcua`)

Клиент OPC UA (Eclipse Milo). Poll/read/write через `readPoints` / `writePoint`; опциональный push через subscriptions.

Маппинг точек: `ns=2;s=TagName` (NodeId).

Write (`writePoint`): Milo `writeValue` на Value attribute; тип Variant подбирается по текущему значению узла (boolean, numeric, string, unsigned). Поля `value` или `raw`.

Конфиг:

| Ключ | По умолчанию | Описание |
|-----|---------|----------|
| `endpointUrl` | `opc.tcp://localhost:4840` | OPC UA endpoint |
| `timeoutMs` | `5000` | Таймаут connect/read/write |
| `pollIntervalMs` | `1000` | Интервал poll планировщика |
| `readMode` | `poll` | `poll` — синхронное чтение; `subscribe` — push через ManagedSubscription с fallback на poll при ошибке |
| `securityPolicy` | `None` | `None` (lab по умолчанию) или имя/URI политики Milo (`Basic256Sha256`, `Aes128_Sha256_RsaOaep`, `Aes256_Sha256_RsaPss`, …). Для значения не `None` нужен `pkiDir`. |
| `securityMode` | `None` при политике `None`; иначе `SignAndEncrypt` | `None`, `Sign` или `SignAndEncrypt`. `None` допустим только вместе с `securityPolicy=None`. |
| `pkiDir` | (пусто) | Каталог PKCS12-идентичности (`identity.p12`), экспорта `application.cer` и trust list Milo. Обязателен, если `securityPolicy` не `None`. |

**Browse / discovery:** `GET /api/v1/drivers/runtime/browse?devicePath=…&nodeId=` (опционально). Драйвер реализует `DriverDiscovery`; инспектор Web Console — «Browse OPC UA» на подключённом устройстве.

**Security:** в production используйте `Sign` или `SignAndEncrypt` (режим по умолчанию для любой политики кроме `None`) с взаимным доверием. Скопируйте `application.cer` каждой стороны в `pkiDir/trusted/certs` другой (или вызовите `DefaultTrustListManager.addTrustedCertificate`) до connect. Lab/loopback может оставить `securityPolicy=None`. Драйвер **не** использует небезопасный валидатор сертификатов.

Зрелость: **production**. Loopback-тесты: `OpcUaDeviceDriverTest` (browse, write, `readMode=subscribe`, `Basic256Sha256` / `SignAndEncrypt`).

### s7 (`ispf-driver-s7`)

Siemens S7 по ISO-on-TCP. Poll/read/write через `readPoints` / `writePoint`.

Маппинг точек: `area:dbNumber:offset:type` (например `DB:1:0:REAL`). Для BOOL можно указать бит: `DB:1:0.3:BOOL` (биты 0..7). Без точки читается бит 0.

Поддерживаемые типы: `BOOL`, `BYTE`, `SINT`, `USINT`, `INT`, `UINT`, `WORD`, `DINT`, `UDINT`, `DWORD`, `REAL`, `LREAL`.

Write (`writePoint`):

| Тип | Поле в `DataRecord` |
|-----|---------------------|
| `BOOL` | `value` (boolean); read-modify-write бита 0..7 в байте (`offset` или `offset.bit`) |
| целочисленные | `raw` или `value` (число) |
| `REAL`, `LREAL` | `value` или `raw` (число) |

Конфиг: `host`, `port` (102), `rack`, `slot`, `timeoutMs`.

### iec104 (`ispf-driver-iec104`)

IEC 60870-5-104 master. Конфиг: `host`, `port` (2404), `commonAddress`, `timeoutMs`, `commandMode` (`direct` или `sbo`).

Маппинг точек: `ioa:dataType` (например `2001:BOOL`, `3001:FLOAT`, `1001:M_ME_NA_1`).

**Write (BL-23):** `BOOL` / `M_SP_NA_1` → `singleCommand`; `M_DP_NA_1` → `doubleCommand` (DCS 2 = ON, 1 = OFF). По умолчанию `commandMode=direct` исполняет сразу. `commandMode=sbo` ставит бит выбора IEC 104, ждёт подтверждение активации и только потом исполняет; нет подтверждения или отрицательный ответ — исполнения нет. Сервер с `commandMode=sbo` не принимает execute без живого выбора того же адреса и значения. `FLOAT` / `M_ME_NC_1` → `setShortFloatCommand`; `INT` / `M_ME_NA_1` → `setNormalizedValueCommand`. После write переменная обновляется локально (`quality=GOOD`); poll read может вернуть `NOT_AVAILABLE`, если outstation не отвечает на read command.

Loopback-тест: `Iec104DeviceDriverTest` против `iec104-server`.

Зрелость: **production** (BL-140).

### iec104-server (`ispf-driver-iec104-server`)

IEC 60870-5-104 **slave/server** (j60870). Конфиг: `listenPort` (2404), `commonAddress` (1), `commandMode` (`direct` или `sbo`), `selectTimeoutMs` (по умолчанию 10000). Устройства этого драйвера принимают подключения master; декодированные ASDU (single command, short-float/normalized setpoints, measured values) обновляют состояние IOA и уходят в ingress.

Маппинг точек: `<ioa>` (целое, например `2001`). Переменная: `value`, `quality` (`GOOD`/`NOT_CONNECTED`), `clientConnected`, `clientOriginatorAddress`.

**Write:** `writePoint` меняет серверное состояние IOA (число из `raw`/`value`) и синхронно обновляет переменную; ASDU подключённым master'ам не рассылаются.

Зрелость: **production** (`POLL` + `WRITE` + `QUALITY`). Loopback-тест: `Iec104ServerDeviceDriverTest` (j60870 client end-to-end). Ограничения: любой принятый TCP-коннект ставит `clientConnected=true` (до 104-handshake); `clientOriginatorAddress` не заполняется из ASDU (всегда 0); `writePoint` без проверки подключения.

### bacnet (`ispf-driver-bacnet`)

BACnet/IP read/write property (`present-value`). Конфиг:

| Ключ | По умолчанию | Описание |
|-----|---------|----------|
| `host` | `127.0.0.1` | IP удалённого устройства (обязателен при `discoveryMode=static`) |
| `port` | `47808` | UDP-порт удалённого BACnet/IP |
| `localDeviceId` | `1234` | Instance локального BACnet-устройства |
| `remoteDeviceId` | `1001` | Instance целевого удалённого устройства |
| `discoveryMode` | `static` | `static` — использовать `host`/`port`; `whoIs` — обнаружение через Who-Is/I-Am (`host` опционален на loopback) |
| `timeoutMs` | `5000` | Таймаут connect/read |
| `bindAddress` | `0.0.0.0` | Локальный UDP bind address |
| `bindPort` | как `port` | Локальный UDP bind port, если отличается от удалённого |

Маппинг точек: `objectType:instance:property` (например `analog-value:1:present-value`).

**Выход read:** `value` (типизированная строка: analog float, binary `active`/`inactive`), `property`, опционально `unit` (Haystack-friendly, из BACnet `units` на analog present-value).

**Write:** `analog-value` → `Real`; `binary-value` → `BinaryPV`. Только чтение: `analog-input`, `binary-input`.

Зрелость: **production**. Тесты: guard-rails + собственный UDP `BacnetLoopbackServer`; property read/write + discovery — `BacnetDeviceDriverNetworkTest` и `BacnetUdpExchangeTest`.

### dnp3 (`ispf-driver-dnp3`)

DNP3 TCP **master** с integrity poll Class 0/1/2/3 (собственный кодек ISPF).

Конфиг: `host`, `port`, `localAddress` (master link address, по умолчанию `1`), `outstationAddress` (по умолчанию `1024`), `timeoutMs`, `commandMode` (`direct` или `sbo`).

Маппинг точек: `index:dataType` — `BINARY_INPUT`, `BINARY_OUTPUT`, `ANALOG_INPUT`, `ANALOG_OUTPUT`, `COUNTER` (например `0:ANALOG_INPUT`).

На каждый `readPoints` выполняется `Request.classRequest(0,1,2,3)`; значения и DNP3 flags (`status`) обновляются в переменных объекта.

**Write:** по умолчанию `commandMode=direct`. `BINARY_OUTPUT` отправляет Direct Operate CROB g12v1 latch-on (`0x03`) или latch-off (`0x04`). `ANALOG_OUTPUT` отправляет g41v3 IEEE float32 и байт статуса. Квалификатор `0x28` (один объект). `commandMode=sbo` сначала шлёт Select (функция `0x03`) и только после эха с тем же адресом, значением и статусом 0 шлёт Operate (`0x04`). Несовпавшее или просроченное подтверждение Operate не отправляет. `BINARY_INPUT`, `ANALOG_INPUT` и `COUNTER` записать нельзя. Pulse и trip/close не реализованы.

Зрелость: **production** (`POLL` + `WRITE`) для class poll и этих двух объектов operate (loopback `Dnp3DeviceDriverTest`). Это не полный профиль управления DNP3.

### dlms (`ispf-driver-dlms`)

DLMS/COSEM **master** over TCP **WRAPPER** (`gurux.dlms` + `gurux.net`).

Конфиг: `host`, `port` (по умолчанию `4059`), `clientAddress` (по умолчанию `16`), `logicalDevice` (по умолчанию `1`), `timeoutMs`.

Маппинг точек: `logicalDevice:obis[:objectType[:attribute]]` — по умолчанию `REGISTER`, атрибут `2`.  
Примеры: `1:1.0.1.8.0.255`, `1:0.0.42.0.0.255:DATA:2`.

`readPoints` / `writePoint`: SNRM + AARQ association, Gurux GET/SET. Write: поля `value` или `raw` (число для REGISTER).

Зрелость: **production** (auth NONE; loopback `DlmsDeviceDriverTest`, BL-140).

### jmx (`ispf-driver-jmx`)

Удалённый JMX по RMI. Конфиг: `serviceUrl` (`service:jmx:rmi:///jndi/rmi://host:port/jmxrmi`) — или пусто, тогда URL строится из `host`/`port`. Локального режима (platform MBeanServer) нет; `timeoutMs` заявлен, но сейчас не используется.

Маппинг точек: `objectName::attribute[.compositeKey]` — например `java.lang:type=Memory::HeapMemoryUsage.used`. Предпочитайте разделитель `::`; legacy-форма с одиночным двоеточием ломается на objectName (всегда содержит `:`).

Зрелость: **production**. Loopback-тест: `JmxDeviceDriverTest` (JDK `JMXConnectorServer` + RMI-реестр в той же JVM). Только чтение.

### jdbc (`ispf-driver-jdbc`)

SQL-чтение через любой JDBC-драйвер. Конфиг: `jdbcUrl`, `username`, `password`, `timeoutMs`, `maxRows` (по умолчанию 100, потолок 1000).

Маппинг точек: **полный SELECT на точку** (guard `SELECT` без учёта регистра; соединение открывается с `setReadOnly(true)`). Конфиг-ключа `query` нет.

Локальный `bootRun` (`syncDevDriverPacks`) включает этот пакет, поэтому диалог создания устройства предлагает `jdbc`.

Переменная хранит все строки результата, не больше `maxRows`. Одна колонка — поле `value` в каждой строке. Несколько колонок — по строковому полю на метку колонки (санитизация `[^a-zA-Z0-9_]` → `_`), одна строка записи на строку результата. Пустой результат — одна пустая `value`.

Зрелость: **production**. Loopback-тест: `JdbcDeviceDriverTest` (H2 in-memory). Только чтение (`writePoint` бросает).

### graph-db (`ispf-driver-graph-db`)

Клиент графовых запросов: Neo4j Bolt (`bolt://` URI, официальный neo4j-java-driver) или Gremlin-over-HTTP (`http(s)://` URI) — ветка выбирается по схеме URI. Конфиг: `uri`, `username`, `password`, `timeoutMs`.

Маппинг точек: скрипт запроса (Cypher или Gremlin в зависимости от ветки). Переменная: `value` — Bolt-ветка: первая колонка первой записи; Gremlin-HTTP-ветка: сырой ответ целиком (Gremlin JSON разбирает вызывающая сторона).

Зрелость: **production** для Gremlin-HTTP-ветки (loopback `GraphDbDeviceDriverTest` против встроенного HttpServer); Bolt-ветка требует живой Neo4j и loopback-тестами не покрыта. Только чтение.

### file / folder

`file`: маппинг точек — путь к файлу (относительно `basePath` из конфига или абсолютный). Переменная: `exists`, `size`, `lastModified`, `value` (текстовый превью, первые 4 КБ).  
`folder`: маппинг точек — путь к каталогу. Переменная: `exists`, `fileCount`, `totalBytes`.

Зрелость: **production**. Loopback-тесты: `FileDeviceDriverTest`, `FolderDeviceDriverTest` (JUnit temp dirs).

### application (`ispf-driver-application`)

Запуск локального процесса (ProcessBuilder; `cmd.exe /c` на Windows, `sh -c` на остальных).

Конфиг: `workingDir`, `timeoutMs`. **Команда — это маппинг точки**, а не ключ конфига: значение маппинга — полная командная строка на переменную.

Переменная: `value` (stdout), `exitCode`, `stderr`.

Зрелость: **production**. Loopback-тест: `ApplicationDeviceDriverTest`. Ограничение: `timeoutMs` ограничивает ожидание завершения процесса; молча зависший дочерний процесс убивается по таймауту, но выведенное до этого теряется.

### message-stream (`ispf-driver-message-stream`)

Сырой TCP client или UDP client/listener. Конфиг: `protocol` (`TCP`/`UDP`), `host`, `port`, `listen` (только UDP — TCP listen явно не поддерживается), `bufferSize`.

Маппинг точек: значения маппинга сейчас **не интерпретируются** — на каждый poll поток читается один раз, и одна и та же запись пишется во все точки; условно маппьте точку `feed`. Переменная: `stream` (UTF-8 chunk, пусто по таймауту), `bytesRead`.

Зрелость: **production**. Loopback-тест: `MessageStreamDeviceDriverTest` (UDP listener + TCP client против локального ServerSocket; блокирующее чтение с soTimeout). Только чтение.

### nmea (`ispf-driver-nmea`)

NMEA 0183, **только TCP** (переподключение на каждый poll, до 100 строк за poll). Конфиг: `host`, `port` (10110). Serial-режима нет — ключи `mode`/`serialPort` не реализованы.

Маппинг точек: **префикс** типа предложения, без учёта регистра (`startsWith` по токену типа — `GP` совпадает с `GPGGA`, голое `GGA` — нет); побеждает последняя совпавшая строка poll'а. Переменная: `value` (JSON `{"type":…,"f1":…,"fN":…}`, `{}` при несовпадении), `raw` (последнее совпавшее предложение).

Зрелость: **production**. Loopback-тест: `NmeaDeviceDriverTest` (локальный ServerSocket, поток GGA/RMC). Только чтение.

### telnet / soap

`telnet` (`ispf-driver-telnet`): конфиг `host`, `port`, `username`, `password`, `timeoutMs`; маппинг точек — shell-команда на переменную. Переменная: `value` (вывод), `exitCode`, `stderr`. Зрелость: **production** — loopback `TelnetDeviceDriverTest`. Ограничение: код завершения всегда `0` для завершённых сессий (у Telnet нет канала exit-status).  
`soap` (`ispf-driver-soap`): конфиг `endpointUrl`, `soapAction`, `timeoutMs`; маппинг точек — **полный XML-конверт SOAP**, отправляется как есть (`Content-Type: text/xml`; заголовок `SOAPAction` — только когда задан в конфиге). Переменная: `value` (весь ответ), `statusCode`. HTTP 500 маппится как `statusCode` + fault body, а не бросается. Зрелость: **production** — loopback `SoapDeviceDriverTest` (встроенный HttpServer). Только чтение.

### web-transaction (`ispf-driver-web-transaction`)

Многошаговый HTTP-сценарий. Конфиг: `stepsJson` (шаги по умолчанию), `timeoutMs`.

Маппинг точек: pipe-строка `name:METHOD:url[:body]` или JSON-массив `[{"name","method","url","body"}]`; пустой маппинг — fallback на `stepsJson` из конфига.

Переменная: `statusCode`, `latencyMs`, `value` (тело финального шага). Ограничения: нет cookies/сессии между шагами, нет assertions/извлечения по промежуточным ответам, нет auth, нет per-step заголовков.

Зрелость: **production**. Loopback-тест: `WebTransactionDeviceDriverTest` (2-шаговый сценарий против встроенного HttpServer). Только чтение.

### http-server (`ispf-driver-http-server`)

Встроенный HTTP-сервер — внешние системы шлют POST в платформу. Конфиг: `listenPort`, `contextPath`.

Маппинг точек: `requests` (общий счётчик), `lastPath`, `lastBody`. Переменная: `value`, `count`. Запросы вне `contextPath` получают 404 и не считаются.

Зрелость: **production**. Loopback-тест: `HttpServerDeviceDriverTest`. Только чтение — ранее заявленная через legacy-реестр capability `write` убрана (в матрице только `POLL`).

### modem-at (`ispf-driver-modem-at`)

AT-команды GSM-модема по serial-порту или TCP (мост в стиле RFC2217).

Конфиг: `mode` (`tcp`/`serial`), `host`, `port` (TCP-режим) или `serialPort`, `baudRate` (serial-режим), `timeoutMs`.

Маппинг точек: AT-команда на переменную (`AT+CSQ`, `AT+COPS?`, …). Переменная: `value` (разобранное значение), `response` (сырой ответ модема), `success`.

Зрелость: **production**. Loopback-тест: `ModemAtDeviceDriverTest` (TCP AT-заглушка).

### ip-host (`ispf-driver-ip-host`)

Единый IT-мониторинг. Конфиг: `defaultHost`, `timeoutMs`. Префиксы маппинга точек:

| Префикс | Пример | Проверка |
|---------|--------|----------|
| `PING:` | `PING:8.8.8.8` | ICMP |
| `HTTP:` | `HTTP:https://host/` | HTTP HEAD |
| `TCP:` | `TCP:host:443` | TCP connect |
| `DNS:` | `DNS:example.com` | DNS resolve |
| `SMTP:` | `SMTP:host:25` | SMTP banner |
| `FTP:` | `FTP:host:21` | FTP connect |

Зрелость: **production**. Loopback-тест: `IpHostDeviceDriverTest` (локальные listener'ы + DNS/PING loopback).

### kafka (`ispf-driver-kafka`)

Конфиг: `bootstrapServers`, `topic`, `groupId`, `timeoutMs`, `eventToVariable`.

Маппинг точек: `consume` (последнее сообщение) или `produce:payload`.

Зрелость: **production** (poll/read; `writePoint` — read-only, продюсирование через маппинги `produce:`). Loopback-тест: `KafkaDeviceDriverTest`.

### jms (`ispf-driver-jms`)

JMS-клиент очередей/топиков (ActiveMQ Classic client). Конфиг: `brokerUrl`, `destination`, `destinationType` (`queue`/`topic`), `timeoutMs`.

Маппинг точек: `consume` (receive с таймаутом, деструктивно — AUTO_ACK) или `browse[:depth]` (глубина очереди, скан с ограничением; только очереди — для топика browse отклоняется).

Переменная: `value` (payload / глубина строкой), `depth`.

Зрелость: **production**. Loopback-тест: `JmsDeviceDriverTest` (встроенный ActiveMQ `vm://` broker). Только чтение (`writePoint` бросает).

### imap (`ispf-driver-imap`)

Мониторинг IMAP-ящика (Jakarta Mail / angus-mail). Конфиг: `host`, `port` (993), `username`, `password`, `folder` (`INBOX`), `useSsl` (`true`).

Маппинг точек: `messageCount`, `unseen`, `subject:N` (1-based номер сообщения). Переменная: `value`, `count`.

Зрелость: **production**. Loopback-тест: `ImapDeviceDriverTest` (GreenMail IMAP server). Только чтение. Примечание: store открывается заново на каждый poll.

### pop3 (`ispf-driver-pop3`)

Мониторинг POP3-ящика (Jakarta Mail / angus-mail). Конфиг: `host`, `port` (110), `username`, `password`.

Маппинг точек: `stat` (количество + общий размер) или `retr:N` (1-based номер сообщения). Переменная: `value`, `count`, `sizeBytes`. Примечание: `retr:N` возвращает декодированное содержимое (тело письма), заголовки не включаются.

Зрелость: **production**. Loopback-тест: `Pop3DeviceDriverTest` (GreenMail POP3 server). Только чтение.

### cwmp (`ispf-driver-cwmp`) — PRODUCTION

TR-069 CPE client: Periodic Inform к ACS, обработка `GetParameterValues` RPC.

Конфиг (`driverConfigJson`):

```json
{
  "acsUrl": "http://acs.example:7547/",
  "deviceId": "000000-000000000000",
  "timeoutMs": "5000",
  "informParameters": "Device.DeviceInfo.SoftwareVersion"
}
```

Маппинг точек: имя параметра TR-069 (например `Device.DeviceInfo.SoftwareVersion`) или `connected` (статус последнего Inform).

Write: `POST /api/v1/drivers/runtime/write` с `pointId` и `{ "rows": [{ "value": "..." }] }` — драйвер применяет `SetParameterValues` локально и отправляет `SetParameterValuesResponse` на ACS. Требуется предварительный poll (маппинг точек в памяти). Псевдо-точка `connected` — только чтение.

### gps-tracker (`ispf-driver-gps-tracker`)

TCP **server** — устройства подключаются к платформе. Конфиг: `listenPort`, `bufferSize`.

Маппинг точек: `feed` — последняя строка/буфер.

### flexible (`ispf-driver-flexible`)

Универсальный TCP/UDP. Версия **0.2.0** — legacy-режим и **exchange pipeline** для framed request/response.

#### Legacy (без изменений)

Конфиг: `protocol`, `host`, `port`, `encoding` (`hex`|`utf8`|`escapes`), `timeoutMs`.

Маппинг точек: `request[:responseRegex]` — отправка и опциональный regex capture group 1.

#### Exchange pipeline

Для ASCII/фреймовых протоколов (SOH/ETX, опциональный checksum, structured extractors). Типичный случай — **serial computer format over TCP**: ASCII function code + ASCII-hex floats; checksum на проводе часто **не проверяют** (`checksumAlgorithm: none`), потому что TCP уже обеспечивает целостность на транспортном уровне.

Конфиг устройства:

| Ключ | Значение | Описание |
|------|----------|----------|
| `readMode` | `idle` (по умолчанию) \| `delimiter` | `idle` — читать пока буфер пуст; `delimiter` — до байта `readUntilHex` |
| `readUntilHex` | `03` | терминатор (hex), при `readMode=delimiter` |
| `readMaxBytes` | `8192` | лимит ответа |
| `checksumAlgorithm` | `none` \| `sum16-complement-hex` | `none` — типично для serial-over-TCP; `sum16-complement-hex` — если шлюз требует проверку |
| `checksumMarker` | `&&` | маркер перед checksum |
| `checksumLength` | `4` | длина checksum (hex-символы) |
| произвольные ключи | | подстановка в `${key}` шаблонах запроса |

Маппинг точек (pipeline):

```
req:{template}|var:{k}={v}|verifyChecksum|extract:{type}:{args}
```

| Сегмент | Пример |
|---------|--------|
| `req:` | `\x01${securityCode}i20101` — `\xHH` escapes, `${var}` из config/point |
| `var:` | `tank=01` — переменные на точку |
| `verifyChecksum` | явная проверка (или автоматически при `checksumAlgorithm`) |
| `extract:regex:{pattern}:{group}` | regex capture |
| `extract:asciiHexFloat:{index}` | N-й 8-nibble IEEE float в payload |
| `extract:asciiHexFloat:{index}:after:{marker}` | floats после ASCII-маркера |
| `extract:slice:{start}:{len}` | подстрока |
| `extract:literal:{text}` | константа |

Точки с одинаковым resolved `req:` **группируются** — один TCP/UDP exchange на poll.

Пример (ASCII serial-over-TCP, без checksum): [examples/framed-serial-tcp](readme.md).

Схема ответа: `value`, `raw`, `bytesRead` (STRING/STRING/INTEGER).

### mbus (`ispf-driver-mbus`)

M-Bus meter read (jMBus 3.x). Конфиг: `connectionType` (`tcp`/`serial`), `host`, `port` (10001) или `serialPort` (2400 baud).

Маппинг точек: `primary:secondary:register` (например `1:12345678:energy`); ненулевой secondary address переключает на broadcast primary `0xFD`. Поиск регистра: пара DIB/VIB, имя jMBus `Description` или `FunctionField`; если не найден — первая data record. Переменная: `value` (сырое значение `DataRecord` — коэффициенты масштабирования **не** применяются), `register`, `unit`.

Зрелость: **production**. Loopback-тест: `MbusDeviceDriverTest` (фейковый M-Bus TCP-счётчик, кадры RSP_UD). Только чтение. Ограничения: serial-путь не покрыт тестами; один синхронный round-trip к счётчику на точку.

### omron-fins (`ispf-driver-omron-fins`)

Omron FINS/TCP read. Конфиг: `host`, `port` (9600), `destNode`, `srcNode`.

Маппинг точек: `area:address:count` — области `CIO`, `WR`, `HR`, `AR`, `DM` (например `DM:100:1`). Переменная: `value` (16-битные слова big-endian через запятую), `memoryArea`, `address`, `count`.

Зрелость: **production**. Loopback-тест: `OmronFinsDeviceDriverTest` (фейковый FINS/TCP-сервер: handshake + чтение памяти). Только чтение. Ограничения: `connect()` ленивый (без handshake); новый TCP-сокет на точку за poll.

### asterisk (`ispf-driver-asterisk`)

Asterisk AMI по TCP: баннер → `Action: Login` → блок action → разбор ответа. Конфиг: `host`, `port` (5038), `username`, `secret`.

Маппинг точек: дословный блок AMI action (например `Action: Ping`). Переменная: `value` (первый заголовок `Ping:`/`Message:` или весь ответ), `response` (сырой), `success`.

Зрелость: **production**. Loopback-тест: `AsteriskDeviceDriverTest` (AMI-сервер в тесте). Только чтение. Ограничения: таймауты сокета захардкожены (5 с); одно TCP-соединение на точку за poll; ответ login не валидируется.

### sip (`ispf-driver-sip`)

SIP-проба (фабрики JAIN-SIP, обмен сырым UDP). Конфиг: `host`, `port` (5060), `username`, `domain`, `timeoutMs`.

Маппинг точек: `options` (OPTIONS ping; reachable при 2xx/3xx) или `register` (REGISTER-проба; 200 = `registered`, 401/407 = `challenge`). Переменная: `reachable`, `statusCode`, `value`.

Зрелость: **production**. Loopback-тест: `SipDeviceDriverTest` (UDP SIP-ответчик в тесте). Только чтение. Примечание: в рантайме нужен log4j-1.2 API — модуль несёт `reload4j` (jain-sip-ri объявляет log4j как `provided`).

### radius (`ispf-driver-radius`)

Проверка RADIUS-аутентификации (TinyRadius, **только PAP**). Конфиг: `host`, `port` (1812), `secret`, `username`, `password`, `timeoutMs`.

Маппинг точек: `auth`. Переменная: `value` (`success`/`fail`), `success`, `responseCode` (тип RADIUS-пакета; `-1` при отсутствии ответа — ошибки сворачиваются в failure без исключений).

Зрелость: **production**. Loopback-тест: `RadiusDeviceDriverTest` (TinyRadius `RadiusServer` в процессе: Access-Accept / Access-Reject / недостижимость). Только чтение. Ограничения: нет CHAP/MS-CHAP, нет accounting.

### smpp (`ispf-driver-smpp`)

SMPP 3.x (jsmpp). Конфиг: `host`, `port`, `systemId`, `password`.

Маппинг точек:

| Маппинг | Poll | Write |
|---------|------|-------|
| `bind` | статус сессии | не пишется |
| `outbound` / `write` | idle (`value=idle`) — SMS не шлётся | `to`/`destination` + `text`/`body`/`message`/`value` → `submit_sm` |
| `destination:message` | отправка `submit_sm` | опциональный override destination/message |

Переменная: `value`, `bound`, `messageId`. На каждый submit — новая сессия bind.

Возможности: **read**, **write**. Зрелость: **production**. Loopback: `SmppDeviceDriverTest`.

### smb (`ispf-driver-smb`)

SMB/CIFS (smbj). Конфиг: `host`, `share`, `username`, `password`, `domain`.

Маппинг точек: путь к файлу в share → `exists`, `size`.

### ldap (`ispf-driver-ldap`)

Проверки LDAP-каталога (UnboundID SDK). Конфиг: `host`, `port` (389), `bindDn`, `password`, `useSsl`.

Маппинг точек: LDAP-фильтр `(objectClass=person)` → количество записей, или `filter:attribute` (разделение по последнему `:`; фильтр автоматически оборачивается в скобки) → значение атрибута, например `cn=admin:mail`. Переменная: `value`, `count`.

Зрелость: **production**. Loopback-тест: `LdapDeviceDriverTest` (UnboundID `InMemoryDirectoryServer`). Только чтение. Ограничения: base DN захардкожен в root DSE (`""`) — реальные каталоги могут отклонять анонимный поиск с пустой базой; новое соединение на каждый poll.

### dhcp (`ispf-driver-dhcp`)

DHCP DISCOVER-проба (минимальный клиент, пакеты собираются вручную). Конфиг: `interfaceName`, `bindAddress`, `timeoutMs`, плюс опциональные `serverPort` (67), `listenPort` (68), `broadcastAddress` (`255.255.255.255`) — значения по умолчанию требуют привилегированных портов и broadcast.

Маппинг точек: `serverIp` (option 54, fallback на yiaddr) или `lease` (`obtained`/`none`). Переменная: `value`, `leased`, `leaseSeconds` (option 51).

Зрелость: **production**. Loopback-тест: `DhcpDeviceDriverTest` (UDP OFFER-ответчик в тесте через инъектируемые порты). Только чтение. Ограничение: только DISCOVER — без REQUEST/renew, парсятся только options 54/51.

### ingress-syslog (`ispf-driver-ingress-syslog`)

**Сырой захват** syslog-датаграмм по UDP (порт по умолчанию 514; `bindAddress` применяется). Извлечения полей RFC5424/3164 нет — текст сообщения пересылается нераспарсенным.

Каждая датаграмма → фиксированная переменная `lastDatagram` (`message`, `sourceHost`, `sourcePort`, `bytes`) с `observedAt`. `readPoints` публикует статистику (`messagesReceived`, `lastMessage`, `listening`) во все маппированные точки.

Зрелость: **production**. Loopback-тест: `SyslogIngressDeviceDriverTest` (датаграмма → запись + статистика). Только чтение.

### ingress-snmp-trap (`ispf-driver-ingress-snmp-trap`)

**Сырой захват** SNMP-трапов на UDP/162 (привилегированный на Linux; `bindAddress` применяется). BER-payload сохраняется как opaque bytes — декод OID/varbind сознательно downstream (correlator/rules).

Каждый трап → фиксированная переменная `lastTrap` (`payloadBase64`, `payloadHex` превью, `sourceHost`, `bytes`) с `observedAt`. `readPoints` → статистика (`trapsReceived`, `listening`).

Зрелость: **production**. Loopback-тест: `SnmpTrapIngressDeviceDriverTest`. Только чтение.

### ingress-sflow (`ispf-driver-ingress-sflow`)

**Сырой захват** sFlow v5 датаграмм на UDP/6343 (`bindAddress` применяется). Декод flow-записей — downstream, by design.

Каждая датаграмма → фиксированная переменная `lastDatagram` (`payloadBase64`, `sourceHost`, `bytes`) с `observedAt`. `readPoints` → статистика (`datagramsReceived`, `listening`).

Зрелость: **production**. Loopback-тест: `SflowIngressDeviceDriverTest`. Только чтение.

### xmpp (`ispf-driver-xmpp`)

XMPP client probe (Smack 4.4). Конфиг: `host`, `port` (5222), `username`, `password`, `domain`, `securityMode`.

Маппинг точек: `presence` (connected + authenticated) или `rosterCount` (число записей roster). Переменная: `value`, `connected`, `authenticated`.

Зрелость: **production**. Loopback-тест: `XmppDeviceDriverTest` (встроенный в тест XMPP-сервер: stream negotiation + SCRAM-SHA-1 + ping end-to-end). Ограничения: `SecurityMode.disabled` — **без TLS**; в рантайме нужны модули `smack-xmlparser-xpp3` и `smack-java8` (переведены в `implementation` — без них Smack падает с `ExceptionInInitializerError`).

### ipmi (`ispf-driver-ipmi`)

IPMI 2.0 по RMCP+ (Verax IPMI client). Конфиг: `host`, `port` (623), `username`, `password`, `timeoutMs`.

Маппинг точек: `power` (статус питания шасси) или `sensor:<name>` (`Get Sensor Reading` — реальное чтение сенсора; `value` — сырое значение). Переменная: `value`, `reachable`, `raw`.

Зрелость: **production**. Loopback-тест: `IpmiDeviceDriverTest` (RMCP ping-путь + codec seam). Только чтение. Ограничения: полная аутентифицированная RMCP+-сессия end-to-end loopback-тестом не покрыта (вместо этого тестируется codec seam); RMCP ping используется как fallback достижимости.

### wmi (`ispf-driver-wmi`)

WMI-запрос через локальный вызов PowerShell/CIM — **только Windows**. Конфиг: `namespace` (`root\cimv2`), `query`, `timeoutMs`.

Маппинг точек: `WQL[:property]` — например `SELECT FreePhysicalMemory FROM Win32_OperatingSystem:FreePhysicalMemory`. Переменная: `value`, `supported` (false не на Windows), `status`.

Зрелость: **BETA** (работает только на Windows; на Linux-агентах CI нет верифицируемого партнёра обмена). Тест: `WmiDeviceDriverTest` (happy-path запускается только на Windows; на остальных ОС проверяется `supported=false`). Только чтение.

### odbc (`ispf-driver-odbc`)

Generic ODBC read через JDBC-мост. **Нужен внешний ODBC-JDBC bridge JAR** — в JDK его нет с Java 8; без него драйвер возвращает `NOT_AVAILABLE`. Конфиг: `url`, `username`, `password`, `query`, `timeoutMs`.

Маппинг точек: имя колонки первой строки результата. Переменная: `value`, `status`.

Зрелость: **production**. Loopback-тест: `OdbcDeviceDriverTest` (против H2 в режиме совместимости с мостом — проверяет путь query/mapping, **не** реальный ODBC bridge). Только чтение.

### ethernet-ip (`ispf-driver-ethernet-ip`)

EtherNet/IP CIP-клиент поверх encapsulation-протокола (по умолчанию TCP/44818): `RegisterSession`, затем UCMM (unconnected) обмены `SendRRData`. Конфиг: `host`, `port`, `timeoutMs`.

Маппинг точек: путь CIP-тега (символьные сегменты через точку, например `Program:MainProgram.Counter`). CIP Read Tag (0x4C) декодирует атомарные типы BOOL/SINT/INT/DINT/REAL (little-endian); `writePoint` выполняет CIP Write Tag (0x4D) с типом, запомненным при последнем чтении тега (fallback: вывод типа из Java-значения). Переменная: `value`, `quality` (`GOOD` / `BAD:0x..` / `NOT_AVAILABLE`), `connected`, `sessionHandle`, `tagPath`.

Зрелость: **production**. Loopback-тест: `EthernetIpDeviceDriverTest` (CIP-эмулятор в тесте: чтение / запись / статус ошибки / отказ соединения). Ограничения: только UCMM (без connected Class-3), element count 1 (без массивов/структур/UDT, без фрагментации), один обмен на точку за poll, без ListIdentity discovery.

### vmware (`ispf-driver-vmware`)

VMware vSphere SOAP (vim25) клиент по HTTP(S): `RetrieveServiceContent` при connect, `SessionManager.Login` с cookie `vmware_soap_session`, `PropertyCollector.RetrieveProperties` на каждый poll; один re-login + retry при фолте `NotAuthenticated`; `Logout` при disconnect. Конфиг: `host`, `username`, `password`, `timeoutMs`, `useHttp`.

Маппинг точек: путь свойства — `about.X` раскрывается в `content.about.X` (например `about.version`) или `connected`. Переменная: `value`, `statusCode`.

Зрелость: **production**. Loopback-тест: `VmwareDeviceDriverTest` (фейковый vSphere-эндпоинт, проверяющий сессионный флоу). Только чтение. Ограничения: XML собирается вручную (без WSDL codegen); object set — только ServiceInstance; сложные/массивные значения сводятся к тексту.

### smi-s (`ispf-driver-smis`)

SMI-S клиент: CIM-XML по HTTP(S) — `EnumerateInstances` для `CIM_RegisteredProfile` против `/cimom`; свойства `INSTANCE` раскладываются в ключи `Class:Property`, CIM-ответ `ERROR` завершает чтение ошибкой. Конфиг: `host`, `port` (5989), `username`, `password`, `namespace` (`root/pg`), `timeoutMs`, `useHttp`.

Маппинг точек: `ClassName:PropertyName` (например `CIM_RegisteredProfile:RegisteredName`). Переменная: `value`, `statusCode`; значения `PROPERTY.ARRAY` склеиваются запятыми; отсутствующие свойства читаются как `NOT_AVAILABLE`.

Зрелость: **production**. Loopback-тест: `SmisDeviceDriverTest` (CIM-XML сервер в тесте: значения, массивы, CIM ERROR, отказ соединения). Только чтение.

## Добавление своего драйвера

1. Создайте модуль `packages/ispf-driver-xxx`, зависимость на `ispf-driver-api`.
2. Реализуйте `DeviceDriver`.
3. Зарегистрируйте в `DriverCatalog` (`ispf-server`).
4. Добавьте `implementation(project(...))` в `ispf-server/build.gradle.kts`.
5. Определите model с переменными драйвера или примените MIXIN-модель к `DEVICE`.

## Диагностика

- Логи: `com.ispf.server.driver` (уровень DEBUG в `local`/`dev`)
- `driverStatus` на объекте устройства
- WARN в логе при ошибке poll (SNMP timeout); опциональный OID — один раз DEBUG, poll продолжается
