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
| `amqp` | `ispf-driver-amqp` | LAB-TESTED | PRODUCTION | Apache-2.0 | Подмножество AMQP 0-9-1 (header/start/tune/open/channel/basic.publish+get) — не AMQP 1.0 и не полный набор возможностей RabbitMQ |
| `ansi-c12` | `ispf-driver-ansi-c12` | BETA | BETA | Apache-2.0 | Лабораторный обмен со счётчиком ANSI C12 по TCP (logon + стандартные таблицы); не сертифицированный зонд или реле ANSI C12.18/C12.22 |
| `application` | `ispf-driver-application` | PRODUCTION | PRODUCTION | Apache-2.0 | Локальные shell/скрипты → переменные ISPF |
| `as-interface` | `ispf-driver-as-interface` | BETA | BETA | Apache-2.0 | Вызов мастера AS-Interface через TCP-шлюз; не физический уровень AS-i |
| `asterisk` | `ispf-driver-asterisk` | LAB-TESTED | PRODUCTION | Apache-2.0 | Менеджерный интерфейс Asterisk (AMI) |
| `aws-iot-core` | `ispf-driver-aws-iot-core` | BETA | BETA | Apache-2.0 | Клиент MQTT 3.1.1 с топиками в стиле AWS IoT (без полного SDK IoT Core и без SigV4) |
| `azure-iot-hub` | `ispf-driver-azure-iot-hub` | BETA | BETA | Apache-2.0 | Клиент MQTT 3.1.1 с соглашениями о топиках Azure IoT Hub (без полного SDK IoT Hub) |
| `bacnet` | `ispf-driver-bacnet` | PRODUCTION | PRODUCTION | Apache-2.0 | BACnet/IP клиент (clean-room codec) |
| `bacnet-mstp` | `ispf-driver-bacnet-mstp` | BETA | BETA | Apache-2.0 | BACnet MS/TP (clause 9) через TCP-сервер последовательных портов: кадры типа 5 Read/WriteProperty; не нативный мастер MS/TP по RS-485 |
| `barcode-scanner` | `ispf-driver-barcode-scanner` | LAB-TESTED | PRODUCTION | Apache-2.0 | Поток сканирования по TCP с завершением строкой: чтение последнего скана, запись значения с CRLF |
| `beckhoff-ads` | `ispf-driver-beckhoff-ads` | LAB-TESTED | PRODUCTION | Apache-2.0 | Чтение и запись переменных ADS по indexGroup/indexOffset поверх AMS/TCP (INT/DINT/REAL/STRING) |
| `bluetooth-le` | `ispf-driver-bluetooth-le` | BETA | BETA | Apache-2.0 | Команды H4 HCI поверх TCP; не радиоканал BLE и не полный клиент GATT; HCI_Reset и HCI_Read_BD_ADDR |
| `camera-ai` | `ispf-driver-camera-ai` | LAB-TESTED | PRODUCTION | Apache-2.0 | HTTP/1.1-клиент для периферийных конечных точек видеоаналитики/ИИ (GET — чтение, POST — запись; без TLS) |
| `canbus-gateway` | `ispf-driver-canbus-gateway` | BETA | BETA | Apache-2.0 | CAN через LAWICEL SLCAN поверх TCP (стандартные кадры t); не SocketCAN и не SDK Peak/Vector |
| `canopen` | `ispf-driver-canopen` | BETA | BETA | Apache-2.0 | CANopen SDO через LAWICEL SLCAN поверх TCP (стандартные кадры t); не SocketCAN, не стек CiA и не SDK Vector/Peak |
| `cc-link` | `ispf-driver-cc-link` | BETA | BETA | Apache-2.0 | MELSEC SLMP 3E binary (протокол MC) по TCP для устройств D/R/W; путь через шлюз CC-Link IE, не RS-485 ASIC CC-Link и не стек CLPA |
| `cc-link-ie` | `ispf-driver-cc-link-ie` | BETA | BETA | Apache-2.0 | MELSEC SLMP 3E binary (протокол MC) по TCP для D/R/W через шлюз CC-Link IE; не RS-485 ASIC CC-Link, не ASIC IE Field и не стек CLPA |
| `coap` | `ispf-driver-coap` | LAB-TESTED | PRODUCTION | Apache-2.0 | CoAP GET клиент (только чтение) |
| `codesys` | `ispf-driver-codesys` | BETA | BETA | Apache-2.0 | Лабораторный текстовый шлюз GET/SET CODESYS на TCP 1217 — не сетевой протокол CODESYS и не PLCHandler |
| `controlnet` | `ispf-driver-controlnet` | BETA | BETA | Apache-2.0 | ControlNet CIP Get_Attribute_Single через TCP-шлюз; не нативная коаксиальная сеть ControlNet |
| `corba` | `ispf-driver-corba` | BETA | BETA | Apache-2.0 | CORBA IIOP TCP shell (без ORB в современном JDK) |
| `cwmp` | `ispf-driver-cwmp` | LAB-TESTED | PRODUCTION | Apache-2.0 | TR-069/CWMP: Inform и Get/SetParameterValues |
| `dali` | `ispf-driver-dali` | BETA | BETA | Apache-2.0 | Прямые кадры IEC 62386 DALI (два байта) по TCP; не физический уровень Manchester и не SDK USB-адаптера производителя |
| `delta-dvp` | `ispf-driver-delta-dvp` | LAB-TESTED | PRODUCTION | Apache-2.0 | Modbus TCP FC3/FC6 для holding-регистров Delta DVP/AS |
| `device-net` | `ispf-driver-device-net` | BETA | BETA | Apache-2.0 | DeviceNet CIP Get_Attribute_Single через TCP-шлюз; не физический уровень DeviceNet CAN |
| `dhcp` | `ispf-driver-dhcp` | LAB-TESTED | PRODUCTION | Apache-2.0 | Проба DHCP discover |
| `dlms` | `ispf-driver-dlms` | PRODUCTION | PRODUCTION | Apache-2.0 | DLMS/COSEM master счётчиков (TCP WRAPPER) |
| `dnp3` | `ispf-driver-dnp3` | PRODUCTION | PRODUCTION | Apache-2.0 | DNP3 TCP master — class poll, CROB latch и g41v3 analog direct operate |
| `eebus` | `ispf-driver-eebus` | BETA | BETA | Apache-2.0 | Лабораторный TCP-обмен EEBus SPINE-lite (ASCII GET/SET); не SHIP TLS/стек SPINE и не официальный SDK EEBus |
| `email` | `ispf-driver-email` | LAB-TESTED | PRODUCTION | Apache-2.0 | Исходящая почта через HTTP relay |
| `enocean` | `ispf-driver-enocean` | LAB-TESTED | PRODUCTION | Apache-2.0 | EnOcean ESP3 (последовательный порт поверх TCP; sync 0x55, CRC8 poly 0x07); не SDK Alliance и не радиоуровень TCM |
| `ethercat` | `ispf-driver-ethercat` | BETA | BETA | Apache-2.0 | Датаграммы EtherCAT поверх TCP (логический доступ LRD/LWR); не IgH/SOEM и не мастер жёсткого реального времени |
| `ethernet-ip` | `ispf-driver-ethernet-ip` | PRODUCTION | PRODUCTION | Apache-2.0 | EtherNet/IP CIP UCMM Read/Write Tag (класс Allen-Bradley) |
| `ethernet-powerlink` | `ispf-driver-ethernet-powerlink` | BETA | BETA | Apache-2.0 | Кадры POWERLINK через TCP-шлюз; не управляющий узел жёсткого реального времени |
| `fanuc-focas` | `ispf-driver-fanuc-focas` | BETA | BETA | Apache-2.0 | Лабораторный TCP-шлюз в стиле FOCAS — ASCII pmc/cnc/stat с префиксом длины на порту 8193; не библиотека FOCAS, не проприетарный SDK и не реальный ЧПУ |
| `fatek` | `ispf-driver-fatek` | LAB-TESTED | PRODUCTION | Apache-2.0 | Чтение/запись регистров Fatek FACON, ASCII-команды 46/47, по TCP |
| `file` | `ispf-driver-file` | PRODUCTION | PRODUCTION | Apache-2.0 | Опрос локального файла (метаданные/содержимое) |
| `flexible` | `ispf-driver-flexible` | PRODUCTION | PRODUCTION | Apache-2.0 | Гибкий TCP/UDP poller с настраиваемым framing |
| `folder` | `ispf-driver-folder` | PRODUCTION | PRODUCTION | Apache-2.0 | Опрос содержимого локальной директории |
| `foundation-fieldbus` | `ispf-driver-foundation-fieldbus` | BETA | BETA | Apache-2.0 | Зонд Foundation Fieldbus в стиле HSE с префиксом длины по TCP; не сессия FDA и не нативный H1 |
| `fuji-sph` | `ispf-driver-fuji-sph` | BETA | BETA | Apache-2.0 | Лабораторный ASCII-обмен Fuji SPH/MICREX computer-link (D/M/R) по TCP — не MICREX-SX |
| `ge-srtp` | `ispf-driver-ge-srtp` | BETA | BETA | Apache-2.0 | Лабораторное чтение/запись SRTP MAILBOX для %R/%AI/%AQ/%I/%Q по TCP — не полный SRTP |
| `genicam` | `ispf-driver-genicam` | LAB-TESTED | PRODUCTION | Apache-2.0 | Обнаружение GigE Vision GVCP по UDP (заголовок управляющего протокола 42 01 00 02); не поток GVSP, не GenTL и не SDK камер |
| `gps-tracker` | `ispf-driver-gps-tracker` | PRODUCTION | PRODUCTION | Apache-2.0 | TCP listener GPS/M2M трекеров |
| `graph-db` | `ispf-driver-graph-db` | LAB-TESTED | PRODUCTION | Apache-2.0 | Запросы к графовой БД (Neo4j / Gremlin) |
| `graphql` | `ispf-driver-graphql` | LAB-TESTED | PRODUCTION | Apache-2.0 | POST-запросы GraphQL (и необязательные мутации) по HTTP; поля data сопоставляются с точками |
| `grpc` | `ispf-driver-grpc` | BETA | BETA | Apache-2.0 | Лабораторные HTTP/2 preface и пустой SETTINGS; без HPACK и без protobuf RPC |
| `hart-ip` | `ispf-driver-hart-ip` | LAB-TESTED | PRODUCTION | Apache-2.0 | HART-IP по TCP: инициация сессии и сквозное чтение PV короткими кадрами (команды 1 и 3); не полный стек HCF и не FSK-модем |
| `hart-serial` | `ispf-driver-hart-serial` | LAB-TESTED | PRODUCTION | Apache-2.0 | Короткие кадры HART через TCP-шлюз последовательного порта: преамбула и чтение PV командами 1/3; не FSK-модем и не полный стек HCF |
| `haystack` | `ispf-driver-haystack` | LAB-TESTED | PRODUCTION | Apache-2.0 | Клиент Project Haystack HTTP JSON |
| `hitachi-hidic` | `ispf-driver-hitachi-hidic` | BETA | BETA | Apache-2.0 | Лабораторный ASCII-обмен Hitachi HIDIC/EH host-link (WR/R/M) по TCP — не проверенный HIDIC |
| `http` | `ispf-driver-http` | PRODUCTION | PRODUCTION | Apache-2.0 | HTTP/HTTPS клиент (GET/POST JSON/text) |
| `http-server` | `ispf-driver-http-server` | LAB-TESTED | PRODUCTION | Apache-2.0 | Встроенный HTTP-сервер для входящих запросов |
| `icmp` | `ispf-driver-icmp` | BETA | BETA | Apache-2.0 | ICMP ping / проверка доступности и RTT |
| `idec-microsmart` | `ispf-driver-idec-microsmart` | LAB-TESTED | PRODUCTION | Apache-2.0 | ASCII Host Link IDEC MicroSmart (чтение/запись D/M/R) по TCP |
| `iec101` | `ispf-driver-iec101` | LAB-TESTED | PRODUCTION | Apache-2.0 | IEC 60870-5-101, несбалансированный FT1.2 по TCP: C_IC_NA_1, M_ME_NC_1, M_SP_NA_1, C_SC_NA_1, C_SE_NC_1. COT 1, общий адрес 2, IOA 2, адрес канала 1 |
| `iec103` | `ispf-driver-iec103` | LAB-TESTED | PRODUCTION | Apache-2.0 | IEC 60870-5-103, FT1.2 по TCP: ASDU 1/2/7/8/9/10/20/40; адресация FUN/INF; COT 1, адрес ASDU 1, адрес канала 1 |
| `iec104` | `ispf-driver-iec104` | PRODUCTION | PRODUCTION | Apache-2.0 | IEC 60870-5-104 клиент (телемеханика) |
| `iec104-server` | `ispf-driver-iec104-server` | PRODUCTION | PRODUCTION | Apache-2.0 | IEC 60870-5-104 сервер/slave |
| `iec61850` | `ispf-driver-iec61850` | BETA | BETA | Apache-2.0 | Клиент IEC 61850 MMS поверх TPKT/COTP (RFC 1006) на TCP 102; не полный стек SCL / 61850-8-1 |
| `iec61850-goose` | `ispf-driver-iec61850-goose` | BETA | BETA | Apache-2.0 | Заголовок IEC 61850-8-1 GOOSE (APPID/Length/Reserved) по UDP; без VLAN-тегов и без полного стека ASN.1 GOOSE |
| `iec61850-sv` | `ispf-driver-iec61850-sv` | BETA | BETA | Apache-2.0 | Заголовок IEC 61850-9-2 SAV (APPID/Length/Reserved) по UDP; не полный стек IEC 61869 / 9-2LE |
| `iec62056` | `ispf-driver-iec62056` | LAB-TESTED | PRODUCTION | Apache-2.0 | ASCII-считывание IEC 62056-21 режима C по TCP (sign-on /?!, идентификация, строки данных OBIS); дополняет отдельный пакет DLMS/COSEM — не полный стек APDU |
| `ieee2030-5` | `ispf-driver-ieee2030-5` | LAB-TESTED | PRODUCTION | Apache-2.0 | Подмножество IEEE 2030.5 (SEP2): HTTP/XML GET для EndDeviceList и ресурсов вида MeterReading |
| `imap` | `ispf-driver-imap` | LAB-TESTED | PRODUCTION | Apache-2.0 | Опрос IMAP почтового ящика |
| `ingress-sflow` | `ispf-driver-ingress-sflow` | LAB-TESTED | PRODUCTION | Apache-2.0 | sFlow v5 UDP listener (сырой ingress) |
| `ingress-snmp-trap` | `ispf-driver-ingress-snmp-trap` | LAB-TESTED | PRODUCTION | Apache-2.0 | SNMP trap UDP listener (сырой ingress) |
| `ingress-syslog` | `ispf-driver-ingress-syslog` | LAB-TESTED | PRODUCTION | Apache-2.0 | Syslog UDP listener (сырой ingress) |
| `interbus` | `ispf-driver-interbus` | BETA | BETA | Apache-2.0 | Образ процесса INTERBUS по TCP; не ASIC Phoenix |
| `io-link` | `ispf-driver-io-link` | BETA | BETA | Apache-2.0 | IO-Link ISDU через TCP-шлюз мастера; не физический уровень |
| `ip-host` | `ispf-driver-ip-host` | LAB-TESTED | PRODUCTION | Apache-2.0 | Мультипроверка хоста (PING/HTTP/TCP/DNS/SMTP/FTP) |
| `ipmi` | `ispf-driver-ipmi` | LAB-TESTED | PRODUCTION | Apache-2.0 | Проба IPMI LAN для BMC |
| `isa100` | `ispf-driver-isa100` | BETA | BETA | Apache-2.0 | Лабораторный ASCII/JSON-шлюз ISA100 по TCP 4840; не радиоуровень ISA100.11a и не стек Wireless Compliance Institute |
| `j1939` | `ispf-driver-j1939` | BETA | BETA | Apache-2.0 | SAE J1939 через LAWICEL SLCAN поверх TCP (расширенные кадры T); не SocketCAN, не ISO-TP и не SDK Vector/Peak |
| `jdbc` | `ispf-driver-jdbc` | PRODUCTION | PRODUCTION | Apache-2.0 | Опрос SQL-запросом SELECT через JDBC |
| `jms` | `ispf-driver-jms` | LAB-TESTED | PRODUCTION | Apache-2.0 | JMS клиент (класс ActiveMQ) |
| `jmx` | `ispf-driver-jmx` | LAB-TESTED | PRODUCTION | Apache-2.0 | JMX poll атрибутов MBean (local/remote) |
| `kafka` | `ispf-driver-kafka` | LAB-TESTED | PRODUCTION | Apache-2.0 | Потребитель/опрос Apache Kafka |
| `keyence-hostlink` | `ispf-driver-keyence-hostlink` | LAB-TESTED | PRODUCTION | Apache-2.0 | Чтение/запись регистров Keyence Host Link ASCII (RDS/WR) по TCP |
| `knx` | `ispf-driver-knx` | LAB-TESTED | PRODUCTION | Apache-2.0 | Подмножество KNXnet/IP Tunneling: search/connect и GroupValue Read/Write (cEMI) по UDP |
| `knx-tp` | `ispf-driver-knx-tp` | LAB-TESTED | PRODUCTION | Apache-2.0 | KNXnet/IP SEARCH и Tunneling GroupValue Read/Write по UDP |
| `ldap` | `ispf-driver-ldap` | LAB-TESTED | PRODUCTION | Apache-2.0 | Проба поиска LDAP |
| `lonworks` | `ispf-driver-lonworks` | BETA | BETA | Apache-2.0 | Лабораторный шлюз LonWorks LonTalk-IP (ASCII GET/SET); не нативный мастер LonTalk по витой паре и не стек Echelon/Adesto |
| `lorawan` | `ispf-driver-lorawan` | LAB-TESTED | PRODUCTION | Apache-2.0 | Сетевой сервер Semtech UDP packet-forwarder: PUSH_DATA/PUSH_ACK и PULL_DATA/PULL_ACK/PULL_RESP на UDP 1700; сопоставление точек по DevEUI |
| `ls-xgt` | `ispf-driver-ls-xgt` | LAB-TESTED | PRODUCTION | Apache-2.0 | Выделенное чтение XGT по TCP (не сертифицированный стек FEnet) |
| `lwm2m` | `ispf-driver-lwm2m` | LAB-TESTED | PRODUCTION | Apache-2.0 | Чтение ресурсов OMA LwM2M через CoAP GET (RFC 7252); не полный стек bootstrap/observe |
| `matter` | `ispf-driver-matter` | BETA | BETA | Apache-2.0 | Лабораторный TCP-шлюз Matter (JSON attr/cmd с переводом строки на 5540); не рабочие сообщения CSA Matter, не CHIP SDK и не ввод в эксплуатацию Thread/BLE |
| `mbus` | `ispf-driver-mbus` | LAB-TESTED | PRODUCTION | Apache-2.0 | M-Bus протокол счётчиков (read-only v0.1) |
| `message-stream` | `ispf-driver-message-stream` | LAB-TESTED | PRODUCTION | Apache-2.0 | Универсальный TCP/UDP поток сообщений |
| `mitsubishi-melsec` | `ispf-driver-mitsubishi-melsec` | LAB-TESTED | PRODUCTION | Apache-2.0 | Чтение/запись регистров MELSEC D по MC Protocol 3E binary (совместимо с SLMP) по TCP |
| `mitsubishi-slmp` | `ispf-driver-mitsubishi-slmp` | LAB-TESTED | PRODUCTION | Apache-2.0 | Чтение/запись регистров D ПЛК Mitsubishi по SLMP 3E binary через TCP |
| `modbus-rtu` | `ispf-driver-modbus-rtu` | PRODUCTION | PRODUCTION | Apache-2.0 | Modbus RTU master по последовательному порту |
| `modbus-tcp` | `ispf-driver-modbus` | PRODUCTION | PRODUCTION | Apache-2.0 | Modbus TCP master (чтение/запись holding/input/coils) |
| `modbus-udp` | `ispf-driver-modbus-udp` | PRODUCTION | PRODUCTION | Apache-2.0 | Мастер Modbus UDP |
| `modem-at` | `ispf-driver-modem-at` | LAB-TESTED | PRODUCTION | Apache-2.0 | GSM/cellular AT-команды (TCP/serial) |
| `mqtt` | `ispf-driver-mqtt` | PRODUCTION | PRODUCTION | Apache-2.0 | MQTT 3.1.1 клиент (Paho mqttv3): подписка на топики и опциональная запись/publish |
| `mqtt-sn` | `ispf-driver-mqtt-sn` | LAB-TESTED | PRODUCTION | Apache-2.0 | Клиент MQTT-SN 1.2 по UDP: CONNECT, REGISTER/SUBSCRIBE, PUBLISH QoS1 |
| `mtconnect` | `ispf-driver-mtconnect` | LAB-TESTED | PRODUCTION | Apache-2.0 | HTTP/1.1 GET XML /current или /sample агента MTConnect; извлекает значения data-item |
| `nats` | `ispf-driver-nats` | LAB-TESTED | PRODUCTION | Apache-2.0 | Клиент текстового протокола NATS: INFO/CONNECT, SUB для чтения, PUB для записи |
| `nmea` | `ispf-driver-nmea` | LAB-TESTED | PRODUCTION | Apache-2.0 | Разбор NMEA 0183 (GNSS/датчики) |
| `ocpp` | `ispf-driver-ocpp` | LAB-TESTED | PRODUCTION | Apache-2.0 | Подмножество OCPP 1.6 JSON для Charge Point (BootNotification/Heartbeat/StatusNotification) по WebSocket |
| `odata` | `ispf-driver-odata` | LAB-TESTED | PRODUCTION | Apache-2.0 | Опрос конечных точек подмножества OData JSON v4 (массив value / свойство) по HTTP GET |
| `odbc` | `ispf-driver-odbc` | LAB-TESTED | PRODUCTION | Apache-2.0 | ODBC через внешний JDBC bridge JAR (SQL read) |
| `omron-fins` | `ispf-driver-omron-fins` | LAB-TESTED | PRODUCTION | Apache-2.0 | Omron FINS ПЛК (read-only v0.1) |
| `onvif` | `ispf-driver-onvif` | LAB-TESTED | PRODUCTION | Apache-2.0 | Подмножество ONVIF Device SOAP: GetDeviceInformation, GetCapabilities, Get/SetHostname |
| `opc-ae` | `ispf-driver-opc-ae` | BETA | BETA | Apache-2.0 | Лабораторный HTTP/JSON-шлюз A&E — не OPC Classic DCOM A&E; опрос, квитирование и включение аварий через JSON с переводом строки по TCP |
| `opc-bridge` | `ispf-driver-opc-bridge` | BETA | BETA | Apache-2.0 | Оболочка OPC/LON TCP bridge |
| `opc-da` | `ispf-driver-opc-da` | BETA | BETA | Apache-2.0 | Оболочка OPC Classic DA (нужен Windows DCOM/bridge) |
| `opc-hda` | `ispf-driver-opc-hda` | BETA | BETA | Apache-2.0 | Лабораторный шлюз HDA — не OPC Classic DCOM HDA; опрос последнего значения и сырых отсчётов через HTTP/JSON и лабораторная вставка по TCP |
| `opcua` | `ispf-driver-opcua` | PRODUCTION | PRODUCTION | Apache-2.0 | OPC UA клиент (Eclipse Milo): poll/subscribe/write/browse |
| `opcua-pubsub` | `ispf-driver-opcua-pubsub` | BETA | BETA | Apache-2.0 | Лабораторный заголовок UADP (версия/издатель); не полный DataSetMessage OPC UA PubSub и не стек безопасности |
| `opcua-server` | `ispf-driver-opcua-server` | PRODUCTION | PRODUCTION | Apache-2.0 | OPC UA сервер (Eclipse Milo), публикация переменных ISPF |
| `openadr` | `ispf-driver-openadr` | LAB-TESTED | PRODUCTION | Apache-2.0 | VEN OpenADR 2.0b: oadrPoll через HTTP/1.1 POST (без полного VTN и без стека XML-подписей) |
| `panasonic-mewto` | `ispf-driver-panasonic-mewto` | LAB-TESTED | PRODUCTION | Apache-2.0 | Чтение/запись регистров D/R Panasonic MEWTOCOL-COM (ASCII) по TCP |
| `plcnext` | `ispf-driver-plcnext` | BETA | BETA | Apache-2.0 | Лабораторное чтение/запись символов PLCnext RSC через HTTP/JSON на порту 41100 — не бинарный RSC/gRPC PLCnext |
| `pop3` | `ispf-driver-pop3` | LAB-TESTED | PRODUCTION | Apache-2.0 | Опрос POP3 почтового ящика |
| `profibus` | `ispf-driver-profibus` | BETA | BETA | Apache-2.0 | PROFIBUS DP FDL по TCP (сервер последовательных портов): зондирование станции SD1, чтение/запись slave/byte SD2; не физический уровень RS-485 DP и не ASIC FDL |
| `profibus-pa` | `ispf-driver-profibus-pa` | BETA | BETA | Apache-2.0 | PROFIBUS PA FDL по TCP (сервер последовательных портов): SD1/SD2 для точек slot/addr/pa; не нативный физический уровень PA и не coupler DP-PA |
| `profinet` | `ispf-driver-profinet` | BETA | BETA | Apache-2.0 | PROFINET DCP Identify через TCP-шлюз; не PROFINET RT/IRT |
| `pulsar` | `ispf-driver-pulsar` | BETA | BETA | Apache-2.0 | Лабораторный бинарный заголовок и BaseCommand CONNECT; не protobuf-брокер |
| `radius` | `ispf-driver-radius` | LAB-TESTED | PRODUCTION | Apache-2.0 | Проверка RADIUS authentication |
| `redis` | `ispf-driver-redis` | LAB-TESTED | PRODUCTION | Apache-2.0 | Опрос ключей Redis командой RESP GET и запись командой SET |
| `rockwell-csp` | `ispf-driver-rockwell-csp` | BETA | BETA | Apache-2.0 | Лабораторное типизированное чтение/запись CSP (PCCC поверх Ethernet) для N/F/B на TCP 2222 — не EtherNet/IP |
| `rockwell-df1` | `ispf-driver-rockwell-df1` | LAB-TESTED | PRODUCTION | Apache-2.0 | DF1 полнодуплексный защищённый режим, типизированное чтение/запись (N/F/B) через TCP-мост последовательного порта (не нативный эксклюзивный последовательный порт; не EtherNet/IP CIP) |
| `rtsp` | `ispf-driver-rtsp` | LAB-TESTED | PRODUCTION | Apache-2.0 | TCP-клиент RTSP/1.0 DESCRIBE с разбором Session/Content-Base (без медиапотока RTP и без полного стека сессий) |
| `s7` | `ispf-driver-s7` | PRODUCTION | PRODUCTION | Apache-2.0 | Siemens S7 ISO-on-TCP чтение/запись ПЛК |
| `schneider-umac` | `ispf-driver-schneider-umac` | LAB-TESTED | PRODUCTION | Apache-2.0 | Modbus TCP FC3/FC6 для holding-регистров Modicon/Unity (не проприетарный UMAS/Unity Pro) |
| `scpi` | `ispf-driver-scpi` | LAB-TESTED | PRODUCTION | Apache-2.0 | Опрос запросов SCPI в стиле IEEE 488.2 по TCP и запись ASCII-команд установки |
| `secs-gem` | `ispf-driver-secs-gem` | LAB-TESTED | PRODUCTION | Apache-2.0 | SEMI E37 HSMS по TCP: Select.req/rsp, S1F1/S1F2, S1F13/S1F14, S2F13/S2F14 VID, статус S6F1, S2F41 RCMD; не последовательный SECS-I |
| `sigfox` | `ispf-driver-sigfox` | LAB-TESTED | PRODUCTION | Apache-2.0 | Обратный вызов бэкенда Sigfox по обычному HTTP/1.1 GET /uplink (без TLS; не SDK Backend) |
| `sip` | `ispf-driver-sip` | LAB-TESTED | PRODUCTION | LicenseRef-NIST-PublicDomain | SIP OPTIONS/REGISTER probe доступности |
| `smb` | `ispf-driver-smb` | BETA | BETA | Apache-2.0 | Доступ к SMB/CIFS шарам |
| `smi-s` | `ispf-driver-smis` | LAB-TESTED | PRODUCTION | Apache-2.0 | Опрос хранилищ по SMI-S (CIM-XML) |
| `smpp` | `ispf-driver-smpp` | LAB-TESTED | PRODUCTION | Apache-2.0 | SMPP SMSC клиент |
| `sms` | `ispf-driver-sms` | LAB-TESTED | PRODUCTION | Apache-2.0 | Исходящие SMS через HTTP relay |
| `snmp` | `ispf-driver-snmp` | PRODUCTION | PRODUCTION | Apache-2.0 | SNMP v1/v2c/v3 клиент GET/SET |
| `soap` | `ispf-driver-soap` | LAB-TESTED | PRODUCTION | Apache-2.0 | SOAP HTTP клиент |
| `someip` | `ispf-driver-someip` | LAB-TESTED | PRODUCTION | Apache-2.0 | AUTOSAR SOME/IP по TCP: 16-байтный заголовок big-endian, REQUEST/RESPONSE (messageType 0x00/0x80); сопоставление точек service:method на порту 30490 |
| `sparkplug-b` | `ispf-driver-sparkplug-b` | LAB-TESTED | PRODUCTION | Apache-2.0 | Хост Sparkplug B: подписка MQTT 3.1.1 на NBIRTH/DBIRTH/DDATA, запись через DCMD, сопоставление имён метрик |
| `ssh` | `ispf-driver-ssh` | LAB-TESTED | PRODUCTION | Apache-2.0 | Удалённое выполнение SSH (JSch) |
| `stomp` | `ispf-driver-stomp` | LAB-TESTED | PRODUCTION | Apache-2.0 | STOMP 1.2 по TCP или WebSocket. Точка — destination или destination\|путь JSON |
| `telnet` | `ispf-driver-telnet` | LAB-TESTED | PRODUCTION | Apache-2.0 | Telnet-сессия удалённых команд |
| `thread` | `ispf-driver-thread` | LAB-TESTED | PRODUCTION | Apache-2.0 | OpenThread Spinel HDLC по TCP (CMD_RESET 7E 80 01 02 92 7E); не радио 802.15.4 Thread и не кремний RCP |
| `toshiba-t-series` | `ispf-driver-toshiba-t-series` | BETA | BETA | Apache-2.0 | Лабораторный ASCII-обмен Toshiba T-series computer-link (D/X/Y) по TCP — не проверенный computer-link Toshiba |
| `uds` | `ispf-driver-uds` | LAB-TESTED | PRODUCTION | Apache-2.0 | Подмножество DoIP/UDS по TCP (0x10/0x22/0x2E) — не полный ISO-TP / ISO 13400 |
| `unitronics` | `ispf-driver-unitronics` | LAB-TESTED | PRODUCTION | Apache-2.0 | ASCII PCOM Unitronics (чтение/запись MI/MB) по TCP |
| `virtual` | `ispf-driver-virtual` | PRODUCTION | PRODUCTION | Apache-2.0 | Симулятор / виртуальные профили устройств для демо и тестов |
| `visa` | `ispf-driver-visa` | LAB-TESTED | PRODUCTION | Apache-2.0 | Строки ресурсов в стиле VISA только для SOCKET (TCPIP::host::port::SOCKET) для SCPI по TCP — не NI-VISA |
| `vmware` | `ispf-driver-vmware` | LAB-TESTED | PRODUCTION | Apache-2.0 | VMware vSphere SOAP (Login и RetrieveProperties) |
| `wago` | `ispf-driver-wago` | LAB-TESTED | PRODUCTION | Apache-2.0 | Modbus TCP FC3/FC6 для holding-регистров WAGO PFC (не проприетарный CODESYS) |
| `weather-station` | `ispf-driver-weather-station` | LAB-TESTED | PRODUCTION | Apache-2.0 | Команда Davis Vantage LOOP по TCP (LOOP\n + ACK); не полный 99-байтный пакет Vantage; не датчик Vaisala |
| `web-transaction` | `ispf-driver-web-transaction` | LAB-TESTED | PRODUCTION | Apache-2.0 | Многошаговый HTTP transaction script |
| `webhook` | `ispf-driver-webhook` | LAB-TESTED | PRODUCTION | Apache-2.0 | Исходящие webhook POST JSON уведомления |
| `websocket` | `ispf-driver-websocket` | LAB-TESTED | PRODUCTION | Apache-2.0 | Клиент RFC 6455. useTls шифрует сокет. Повторяет подключение, если конфигурация не ошибочна |
| `weighbridge` | `ispf-driver-weighbridge` | LAB-TESTED | PRODUCTION | Apache-2.0 | TCP MT-SICS уровня 0 (S/Z/T); не каждый диалект автомобильных весов |
| `wirelesshart` | `ispf-driver-wirelesshart` | BETA | BETA | Apache-2.0 | Шлюз WirelessHART через HART-IP по TCP (8-байтный заголовок, сквозная передача); не радио 802.15.4 WirelessHART и не стек HCF |
| `wisun` | `ispf-driver-wisun` | LAB-TESTED | PRODUCTION | Apache-2.0 | CoAP RFC 7252 CON GET по UDP (порт 5683); не физический уровень Wi-SUN FAN и не стек FAN |
| `wmbus` | `ispf-driver-wmbus` | LAB-TESTED | PRODUCTION | Apache-2.0 | Wireless M-Bus EN 13757-4 Format-A через TCP-сервер последовательных портов: CRC-16/EN-13757, CI 0x7A; не радиоуровень |
| `wmi` | `ispf-driver-wmi` | BETA | BETA | Apache-2.0 | Windows WMI через PowerShell (только Windows) |
| `xmpp` | `ispf-driver-xmpp` | LAB-TESTED | PRODUCTION | Apache-2.0 | XMPP клиент (Smack) |
| `yaskawa-memobus` | `ispf-driver-yaskawa-memobus` | LAB-TESTED | PRODUCTION | Apache-2.0 | Чтение/запись holding-регистров Yaskawa Memobus через Modbus TCP FC3/FC6 |
| `zigbee` | `ispf-driver-zigbee` | BETA | BETA | Apache-2.0 | ASH (EZSP UART) по TCP; не 802.15.4 и не стек ZCL |
| `zwave` | `ispf-driver-zwave` | LAB-TESTED | PRODUCTION | Apache-2.0 | Serial API Z-Wave по TCP (SOF 0x01, ACK 0x06, XOR-контрольная сумма); не радио Z-Wave и не SDK производителя чипа |

Подробные конфиги базовых драйверов — в разделах ниже. Остальные следуют тому же шаблону: `driverConfigJson` + `driverPointMappingsJson`, см. `DriverMetadata` в модуле.
