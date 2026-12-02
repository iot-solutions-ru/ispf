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
