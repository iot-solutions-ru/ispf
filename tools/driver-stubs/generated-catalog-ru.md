## Зарегистрированный каталог драйверов (163)

Поле `maturity` в `GET /api/v1/drivers`: `PRODUCTION`, `BETA`, `STUB`. Метки задаются в `DriverProductionMatrix` / `DriverMaturityRegistry` на сервере и отображаются в Web Console при выборе драйвера.

Поле `capabilities` — строковый набор из `DriverCapabilityRegistry` / `DriverProductionMatrix` (ADR-0022): `read`, `write`, `subscribe`, `discovery`, `observed_at`, `quality`. Пример: `opcua` → `read`, `write`, `subscribe`, `discovery`, `observed_at`.

`evidence` — `LOOPBACK_VERIFIED` или `FIELD`. `FIELD` — именной заводской допуск (`DriverEvidenceRegistry`); этот набор пуст, поэтому каждый драйвер каталога — `LOOPBACK_VERIFIED`. `readOnly` истинен, когда нет `write`. Веб-консоль показывает оба признака рядом с бейджем зрелости. `list_drivers` возвращает те же поля.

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

| `driverId` | Модуль | Зрелость | Лицензия | Назначение |
|------------|--------|----------|----------|------------|
| `amqp` | `ispf-driver-amqp` | PRODUCTION | Apache-2.0 | AMQP 0-9-1 Driver: AMQP 0-9-1 subset (header/start/tune/open/channel/basic.publish+get) — NOT AMQP 1.0, NOT full RabbitMQ feature set (лабораторный кодек и loopback-тест) |
| `ansi-c12` | `ispf-driver-ansi-c12` | BETA | Apache-2.0 | ANSI C12 Lab Driver: ANSI C12 meter lab over TCP (logon + standard tables); not ANSI C12.18/C12.22 certified probe or relay (PARTIAL) |
| `application` | `ispf-driver-application` | PRODUCTION | Apache-2.0 | Локальные shell/скрипты → переменные ISPF |
| `as-interface` | `ispf-driver-as-interface` | BETA | Apache-2.0 | AS-Interface Driver: AS-Interface master call over TCP gateway; not AS-i PHY (PARTIAL) |
| `asterisk` | `ispf-driver-asterisk` | PRODUCTION | Apache-2.0 | Asterisk Manager Interface (AMI) |
| `aws-iot-core` | `ispf-driver-aws-iot-core` | BETA | Apache-2.0 | AWS IoT Core Driver: MQTT 3.1.1 client with AWS IoT–shaped topic mappings (not full IoT Core SDK / SigV4) (PARTIAL) |
| `azure-iot-hub` | `ispf-driver-azure-iot-hub` | BETA | Apache-2.0 | Azure IoT Hub Driver: MQTT 3.1.1 client with Azure IoT Hub topic conventions (not full IoT Hub SDK) (PARTIAL) |
| `bacnet` | `ispf-driver-bacnet` | PRODUCTION | Apache-2.0 | BACnet/IP клиент (clean-room codec) |
| `bacnet-mstp` | `ispf-driver-bacnet-mstp` | BETA | Apache-2.0 | BACnet MS/TP TCP Driver: BACnet MS/TP clause-9 over TCP serial-server: frame type 5 Read/WriteProperty; not native RS-485 MS/TP master (PARTIAL) |
| `barcode-scanner` | `ispf-driver-barcode-scanner` | PRODUCTION | Apache-2.0 | Barcode scanner Driver: TCP newline-terminated scan stream: last-scan reads, value+CRLF writes (лабораторный кодек и loopback-тест) |
| `beckhoff-ads` | `ispf-driver-beckhoff-ads` | PRODUCTION | Apache-2.0 | Beckhoff ADS Driver: Reads/writes ADS variables by indexGroup/indexOffset over AMS/TCP (INT/DINT/REAL/STRING) (лабораторный кодек и loopback-тест) |
| `bluetooth-le` | `ispf-driver-bluetooth-le` | BETA | Apache-2.0 | Bluetooth H4 HCI Driver: H4 HCI commands over TCP; not a BLE radio and not a full GATT client; HCI_Reset and HCI_Read_BD_ADDR (PARTIAL) |
| `camera-ai` | `ispf-driver-camera-ai` | PRODUCTION | Apache-2.0 | Camera AI edge Driver: HTTP/1.1 client for edge vision/AI inference endpoints (GET read / POST write; no TLS) (лабораторный кодек и loopback-тест) |
| `canbus-gateway` | `ispf-driver-canbus-gateway` | BETA | Apache-2.0 | CAN bus gateway Driver: CAN via LAWICEL SLCAN over TCP (standard t frames); not SocketCAN / Peak-Vector SDK (PARTIAL) |
| `canopen` | `ispf-driver-canopen` | BETA | Apache-2.0 | CANopen Driver: CANopen SDO via LAWICEL SLCAN over TCP (standard t frames); not SocketCAN / CiA stack / Vector-Peak SDK (PARTIAL) |
| `cc-link` | `ispf-driver-cc-link` | BETA | Apache-2.0 | CC-Link SLMP 3E Driver: MELSEC SLMP 3E binary (MC protocol) over TCP for D/R/W devices; CC-Link IE gateway path, not CC-Link RS-485 ASIC / CLPA stack (PARTIAL) |
| `cc-link-ie` | `ispf-driver-cc-link-ie` | BETA | Apache-2.0 | CC-Link IE SLMP 3E Driver: MELSEC SLMP 3E binary (MC protocol) over TCP for D/R/W via CC-Link IE gateway; not CC-Link RS-485 ASIC / IE Field ASIC / CLPA stack (PARTIAL) |
| `coap` | `ispf-driver-coap` | PRODUCTION | Apache-2.0 | CoAP GET клиент (только чтение) |
| `codesys` | `ispf-driver-codesys` | BETA | Apache-2.0 | CODESYS Gateway Driver: CODESYS-lab text GET/SET gateway on TCP 1217 — not CODESYS network protocol / PLCHandler (PARTIAL) |
| `controlnet` | `ispf-driver-controlnet` | BETA | Apache-2.0 | ControlNet CIP Driver: ControlNet CIP Get_Attribute_Single over TCP gateway; not native ControlNet coax (PARTIAL) |
| `corba` | `ispf-driver-corba` | BETA | Apache-2.0 | CORBA IIOP TCP shell (без ORB в современном JDK) |
| `cwmp` | `ispf-driver-cwmp` | PRODUCTION | Apache-2.0 | TR-069/CWMP Inform + Get/SetParameterValues |
| `dali` | `ispf-driver-dali` | BETA | Apache-2.0 | DALI Driver: IEC 62386 DALI forward frames (two bytes) over TCP; not native Manchester PHY / vendor USB dongle SDK (PARTIAL) |
| `delta-dvp` | `ispf-driver-delta-dvp` | PRODUCTION | Apache-2.0 | Delta DVP Driver: Modbus TCP FC3/FC6 for Delta DVP/AS holding registers (лабораторный кодек и loopback-тест) |
| `device-net` | `ispf-driver-device-net` | BETA | Apache-2.0 | DeviceNet CIP Driver: DeviceNet CIP Get_Attribute_Single over TCP gateway; not DeviceNet CAN PHY (PARTIAL) |
| `dhcp` | `ispf-driver-dhcp` | PRODUCTION | Apache-2.0 | DHCP discover probe |
| `dlms` | `ispf-driver-dlms` | PRODUCTION | Apache-2.0 | DLMS/COSEM master счётчиков (TCP WRAPPER) |
| `dnp3` | `ispf-driver-dnp3` | PRODUCTION | Apache-2.0 | DNP3 TCP master — class poll, CROB latch и g41v3 analog direct operate |
| `eebus` | `ispf-driver-eebus` | BETA | Apache-2.0 | EEBus SPINE-lite TCP Lab Driver: EEBus SPINE-lite TCP lab (ASCII GET/SET); not SHIP TLS/SPINE stack, not official EEBus SDK (PARTIAL) |
| `email` | `ispf-driver-email` | PRODUCTION | Apache-2.0 | Исходящая почта через HTTP relay |
| `enocean` | `ispf-driver-enocean` | PRODUCTION | Apache-2.0 | EnOcean Driver: EnOcean ESP3 serial-over-TCP (sync 0x55, CRC8 poly 0x07); not Alliance SDK / TCM radio PHY (лабораторный кодек и loopback-тест) |
| `ethercat` | `ispf-driver-ethercat` | BETA | Apache-2.0 | EtherCAT Datagram Driver: EtherCAT datagram over TCP (LRD/LWR logical access); not IgH / SOEM / hard RT master (PARTIAL) |
| `ethernet-ip` | `ispf-driver-ethernet-ip` | PRODUCTION | Apache-2.0 | EtherNet/IP CIP UCMM Read/Write Tag (класс Allen-Bradley) |
| `ethernet-powerlink` | `ispf-driver-ethernet-powerlink` | BETA | Apache-2.0 | Ethernet POWERLINK Driver: POWERLINK frame over TCP gateway; not a hard MN (PARTIAL) |
| `fanuc-focas` | `ispf-driver-fanuc-focas` | BETA | Apache-2.0 | Fanuc FOCAS Gateway Lab Driver: FOCAS-shaped TCP gateway lab — length-prefixed ASCII pmc/cnc/stat on 8193; not FOCAS library / proprietary SDK / real CNC (PARTIAL) |
| `fatek` | `ispf-driver-fatek` | PRODUCTION | Apache-2.0 | Fatek FACON Driver: Fatek FACON ASCII command 46/47 register read-write over TCP (лабораторный кодек и loopback-тест) |
| `file` | `ispf-driver-file` | PRODUCTION | Apache-2.0 | Опрос локального файла (метаданные/содержимое) |
| `flexible` | `ispf-driver-flexible` | PRODUCTION | Apache-2.0 | Гибкий TCP/UDP poller с настраиваемым framing |
| `folder` | `ispf-driver-folder` | PRODUCTION | Apache-2.0 | Опрос содержимого локальной директории |
| `foundation-fieldbus` | `ispf-driver-foundation-fieldbus` | BETA | Apache-2.0 | Foundation Fieldbus HSE Driver: Foundation Fieldbus length-prefixed HSE-style probe over TCP; not an FDA session and not native H1 (PARTIAL) |
| `fuji-sph` | `ispf-driver-fuji-sph` | BETA | Apache-2.0 | Fuji SPH Driver: Fuji SPH/MICREX computer-link ASCII lab (D/M/R) over TCP — not MICREX-SX (PARTIAL) |
| `ge-srtp` | `ispf-driver-ge-srtp` | BETA | Apache-2.0 | GE SRTP Driver: SRTP-lab MAILBOX read/write for %R/%AI/%AQ/%I/%Q over TCP — not full SRTP (PARTIAL) |
| `genicam` | `ispf-driver-genicam` | PRODUCTION | Apache-2.0 | GenICam Driver: GigE Vision GVCP discovery over UDP (control-protocol header starting 42 01 00 02); not GVSP stream / GenTL / camera SDK (лабораторный кодек и loopback-тест) |
| `gps-tracker` | `ispf-driver-gps-tracker` | PRODUCTION | Apache-2.0 | TCP listener GPS/M2M трекеров |
| `graph-db` | `ispf-driver-graph-db` | PRODUCTION | Apache-2.0 | Запросы к графовой БД (Neo4j / Gremlin) |
| `graphql` | `ispf-driver-graphql` | PRODUCTION | Apache-2.0 | GraphQL Driver: POSTs GraphQL queries (and optional mutations) over HTTP and maps data fields to points (лабораторный кодек и loopback-тест) |
| `grpc` | `ispf-driver-grpc` | BETA | Apache-2.0 | gRPC HTTP/2 Lab Driver: lab HTTP/2 preface and empty SETTINGS; not HPACK and not a protobuf RPC (PARTIAL) |
| `hart-ip` | `ispf-driver-hart-ip` | PRODUCTION | Apache-2.0 | HART-IP Driver: HART-IP over TCP: session initiate and pass-through short-frame PV read (commands 1 and 3); not a full HCF stack, not an FSK modem (лабораторный кодек и loopback-тест) |
| `hart-serial` | `ispf-driver-hart-serial` | PRODUCTION | Apache-2.0 | HART Serial Gateway Driver: HART short-frame over TCP serial gateway: preamble plus command 1/3 PV read; not an FSK modem, not a full HCF stack (лабораторный кодек и loopback-тест) |
| `haystack` | `ispf-driver-haystack` | PRODUCTION | Apache-2.0 | Клиент Project Haystack HTTP JSON |
| `hitachi-hidic` | `ispf-driver-hitachi-hidic` | BETA | Apache-2.0 | Hitachi HIDIC Driver: Hitachi HIDIC/EH host-link ASCII lab (WR/R/M) over TCP — not verified HIDIC (PARTIAL) |
| `http` | `ispf-driver-http` | PRODUCTION | Apache-2.0 | HTTP/HTTPS клиент (GET/POST JSON/text) |
| `http-server` | `ispf-driver-http-server` | PRODUCTION | Apache-2.0 | Встроенный HTTP-сервер для входящих запросов |
| `icmp` | `ispf-driver-icmp` | BETA | Apache-2.0 | ICMP ping / проверка доступности и RTT |
| `idec-microsmart` | `ispf-driver-idec-microsmart` | PRODUCTION | Apache-2.0 | IDEC MicroSmart Driver: IDEC MicroSmart Host Link ASCII (D/M/R read-write) over TCP (лабораторный кодек и loopback-тест) |
| `iec101` | `ispf-driver-iec101` | PRODUCTION | Apache-2.0 | IEC 60870-5-101 Driver: IEC 60870-5-101 unbalanced FT1.2 over TCP: C_IC_NA_1, M_ME_NC_1, M_SP_NA_1, C_SC_NA_1, C_SE_NC_1. COT 1, common address 2, IOA 2, link address 1. (лабораторный кодек и loopback-тест) |
| `iec103` | `ispf-driver-iec103` | PRODUCTION | Apache-2.0 | IEC 60870-5-103 Driver: IEC 60870-5-103 FT1.2 over TCP: ASDU 1/2/7/8/9/10/20/40; FUN/INF addressing; COT 1, ASDU address 1, link address 1. (лабораторный кодек и loopback-тест) |
| `iec104` | `ispf-driver-iec104` | PRODUCTION | Apache-2.0 | IEC 60870-5-104 клиент (телемеханика) |
| `iec104-server` | `ispf-driver-iec104-server` | PRODUCTION | Apache-2.0 | IEC 60870-5-104 сервер/slave |
| `iec61850` | `ispf-driver-iec61850` | BETA | Apache-2.0 | IEC 61850 MMS Driver: IEC 61850 MMS client over TPKT/COTP (RFC 1006) on TCP 102; not a full SCL / 61850-8-1 stack (PARTIAL) |
| `iec61850-goose` | `ispf-driver-iec61850-goose` | BETA | Apache-2.0 | IEC 61850 GOOSE Driver: IEC 61850-8-1 GOOSE header (APPID/Length/Reserved) over UDP; not VLAN tagging / full ASN.1 GOOSE stack (PARTIAL) |
| `iec61850-sv` | `ispf-driver-iec61850-sv` | BETA | Apache-2.0 | IEC 61850 Sampled Values Driver: IEC 61850-9-2 SAV header (APPID/Length/Reserved) over UDP; not IEC 61869 / 9-2LE full stack (PARTIAL) |
| `iec62056` | `ispf-driver-iec62056` | PRODUCTION | Apache-2.0 | IEC 62056-21 Mode C Driver: IEC 62056-21 Mode C ASCII readout over TCP (sign-on /?! , identification, OBIS data lines); companion to the separate DLMS/COSEM pack — not a full APDU stack (лабораторный кодек и loopback-тест) |
| `ieee2030-5` | `ispf-driver-ieee2030-5` | PRODUCTION | Apache-2.0 | IEEE 2030.5 SEP2 Driver: IEEE 2030.5 (SEP2) HTTP/XML GET subset for EndDeviceList and MeterReading-style resources (лабораторный кодек и loopback-тест) |
| `imap` | `ispf-driver-imap` | PRODUCTION | Apache-2.0 | Опрос IMAP почтового ящика |
| `ingress-sflow` | `ispf-driver-ingress-sflow` | PRODUCTION | Apache-2.0 | sFlow v5 UDP listener (сырой ingress) |
| `ingress-snmp-trap` | `ispf-driver-ingress-snmp-trap` | PRODUCTION | Apache-2.0 | SNMP trap UDP listener (сырой ingress) |
| `ingress-syslog` | `ispf-driver-ingress-syslog` | PRODUCTION | Apache-2.0 | Syslog UDP listener (сырой ingress) |
| `interbus` | `ispf-driver-interbus` | BETA | Apache-2.0 | INTERBUS Driver: INTERBUS process image over TCP; not the Phoenix ASIC (PARTIAL) |
| `io-link` | `ispf-driver-io-link` | BETA | Apache-2.0 | IO-Link ISDU Driver: IO-Link ISDU over TCP master gateway; not the PHY (PARTIAL) |
| `ip-host` | `ispf-driver-ip-host` | PRODUCTION | Apache-2.0 | Мультипроверка хоста (PING/HTTP/TCP/DNS/SMTP/FTP) |
| `ipmi` | `ispf-driver-ipmi` | PRODUCTION | Apache-2.0 | IPMI LAN BMC probe |
| `isa100` | `ispf-driver-isa100` | BETA | Apache-2.0 | ISA100 Gateway Lab Driver: ISA100 gateway ASCII/JSON lab over TCP 4840; not ISA100.11a RF / Wireless Compliance Institute stack (PARTIAL) |
| `j1939` | `ispf-driver-j1939` | BETA | Apache-2.0 | SAE J1939 Driver: SAE J1939 via LAWICEL SLCAN over TCP (extended T frames); not SocketCAN / ISO-TP / Vector-Peak SDK (PARTIAL) |
| `jdbc` | `ispf-driver-jdbc` | PRODUCTION | Apache-2.0 | SQL JDBC SELECT poll |
| `jms` | `ispf-driver-jms` | PRODUCTION | Apache-2.0 | JMS клиент (класс ActiveMQ) |
| `jmx` | `ispf-driver-jmx` | PRODUCTION | Apache-2.0 | JMX poll атрибутов MBean (local/remote) |
| `kafka` | `ispf-driver-kafka` | PRODUCTION | Apache-2.0 | Apache Kafka consumer/poll |
| `keyence-hostlink` | `ispf-driver-keyence-hostlink` | PRODUCTION | Apache-2.0 | Keyence Host Link Driver: Reads/writes Keyence Host Link ASCII registers (RDS/WR) over TCP (лабораторный кодек и loopback-тест) |
| `knx` | `ispf-driver-knx` | PRODUCTION | Apache-2.0 | KNX/IP Driver: KNXnet/IP Tunneling subset: search/connect + GroupValue Read/Write (cEMI) over UDP (лабораторный кодек и loopback-тест) |
| `knx-tp` | `ispf-driver-knx-tp` | PRODUCTION | Apache-2.0 | KNXnet/IP Driver: KNXnet/IP SEARCH + Tunneling GroupValue Read/Write over UDP (лабораторный кодек и loopback-тест) |
| `ldap` | `ispf-driver-ldap` | PRODUCTION | Apache-2.0 | LDAP search probe |
| `lonworks` | `ispf-driver-lonworks` | BETA | Apache-2.0 | LonWorks LonTalk-IP Gateway Lab Driver: LonWorks LonTalk-IP gateway lab (ASCII GET/SET); not native LonTalk twisted-pair master, not Echelon/Adesto stack (PARTIAL) |
| `lorawan` | `ispf-driver-lorawan` | PRODUCTION | Apache-2.0 | LoRaWAN Semtech UDP Driver: Semtech UDP packet-forwarder network server: PUSH_DATA/PUSH_ACK and PULL_DATA/PULL_ACK / PULL_RESP on UDP 1700; DevEUI point mapping. (лабораторный кодек и loopback-тест) |
| `ls-xgt` | `ispf-driver-ls-xgt` | PRODUCTION | Apache-2.0 | LS XGT Driver: XGT dedicated read over TCP (not a certified FEnet stack) (лабораторный кодек и loopback-тест) |
| `lwm2m` | `ispf-driver-lwm2m` | PRODUCTION | Apache-2.0 | LwM2M Driver: OMA LwM2M resource read via CoAP GET (RFC 7252); not a full bootstrap/observe stack (лабораторный кодек и loopback-тест) |
| `matter` | `ispf-driver-matter` | BETA | Apache-2.0 | Matter Controller Gateway Lab Driver: Matter TCP gateway lab (newline JSON attr/cmd on 5540); not CSA Matter operational messages / CHIP SDK / Thread-BLE commissioning (PARTIAL) |
| `mbus` | `ispf-driver-mbus` | PRODUCTION | Apache-2.0 | M-Bus протокол счётчиков (read-only v0.1) |
| `message-stream` | `ispf-driver-message-stream` | PRODUCTION | Apache-2.0 | Универсальный TCP/UDP поток сообщений |
| `mitsubishi-melsec` | `ispf-driver-mitsubishi-melsec` | PRODUCTION | Apache-2.0 | Mitsubishi MELSEC Driver: Reads/writes MELSEC D registers via MC Protocol 3E binary (SLMP-compatible) over TCP (лабораторный кодек и loopback-тест) |
| `mitsubishi-slmp` | `ispf-driver-mitsubishi-slmp` | PRODUCTION | Apache-2.0 | Mitsubishi SLMP Driver: Reads/writes Mitsubishi PLC D registers via SLMP 3E binary over TCP (лабораторный кодек и loopback-тест) |
| `modbus-rtu` | `ispf-driver-modbus-rtu` | PRODUCTION | Apache-2.0 | Modbus RTU master по последовательному порту |
| `modbus-tcp` | `ispf-driver-modbus` | PRODUCTION | Apache-2.0 | Modbus TCP master (чтение/запись holding/input/coils) |
| `modbus-udp` | `ispf-driver-modbus-udp` | PRODUCTION | Apache-2.0 | Modbus UDP master |
| `modem-at` | `ispf-driver-modem-at` | PRODUCTION | Apache-2.0 | GSM/cellular AT-команды (TCP/serial) |
| `mqtt` | `ispf-driver-mqtt` | PRODUCTION | Apache-2.0 | MQTT 3.1.1 клиент (Paho mqttv3): подписка на топики и опциональная запись/publish |
| `mqtt-sn` | `ispf-driver-mqtt-sn` | PRODUCTION | Apache-2.0 | MQTT-SN Driver: MQTT-SN 1.2 UDP client: CONNECT, REGISTER/SUBSCRIBE, PUBLISH QoS1 (лабораторный кодек и loopback-тест) |
| `mtconnect` | `ispf-driver-mtconnect` | PRODUCTION | Apache-2.0 | MTConnect Driver: HTTP/1.1 GET of MTConnect Agent /current or /sample XML; extracts data-item values (лабораторный кодек и loopback-тест) |
| `nats` | `ispf-driver-nats` | PRODUCTION | Apache-2.0 | NATS Driver: NATS text protocol client: INFO/CONNECT, SUB for reads, PUB for writes (лабораторный кодек и loopback-тест) |
| `nmea` | `ispf-driver-nmea` | PRODUCTION | Apache-2.0 | Разбор NMEA 0183 (GNSS/датчики) |
| `ocpp` | `ispf-driver-ocpp` | PRODUCTION | Apache-2.0 | OCPP Driver: OCPP 1.6 JSON Charge Point subset (BootNotification/Heartbeat/StatusNotification) over WebSocket (лабораторный кодек и loopback-тест) |
| `odata` | `ispf-driver-odata` | PRODUCTION | Apache-2.0 | OData Driver: Polls OData JSON v4 subset endpoints (value array / property) over HTTP GET (лабораторный кодек и loopback-тест) |
| `odbc` | `ispf-driver-odbc` | PRODUCTION | Apache-2.0 | ODBC через внешний JDBC bridge JAR (SQL read) |
| `omron-fins` | `ispf-driver-omron-fins` | PRODUCTION | Apache-2.0 | Omron FINS ПЛК (read-only v0.1) |
| `onvif` | `ispf-driver-onvif` | PRODUCTION | Apache-2.0 | ONVIF Device Driver: ONVIF Device SOAP subset: GetDeviceInformation, GetCapabilities, Get/SetHostname (лабораторный кодек и loopback-тест) |
| `opc-ae` | `ispf-driver-opc-ae` | BETA | Apache-2.0 | OPC A&E HTTP/JSON Gateway Lab Driver: HTTP/JSON A&E gateway lab — not OPC Classic DCOM A&E; newline JSON alarm poll / ack / enable over TCP (PARTIAL) |
| `opc-bridge` | `ispf-driver-opc-bridge` | BETA | Apache-2.0 | Оболочка OPC/LON TCP bridge |
| `opc-da` | `ispf-driver-opc-da` | BETA | Apache-2.0 | Оболочка OPC Classic DA (нужен Windows DCOM/bridge) |
| `opc-hda` | `ispf-driver-opc-hda` | BETA | Apache-2.0 | OPC HDA HTTP/JSON Gateway Lab Driver: HDA gateway lab — not OPC Classic DCOM HDA; HTTP/JSON last-value / raw sample poll and lab insert over TCP (PARTIAL) |
| `opcua` | `ispf-driver-opcua` | PRODUCTION | Apache-2.0 | OPC UA клиент (Eclipse Milo): poll/subscribe/write/browse |
| `opcua-pubsub` | `ispf-driver-opcua-pubsub` | BETA | Apache-2.0 | OPC UA PubSub UADP/UDP Lab Driver: lab UADP version/publisher header; not a full OPC UA PubSub DataSetMessage or security stack (PARTIAL) |
| `opcua-server` | `ispf-driver-opcua-server` | PRODUCTION | Apache-2.0 | OPC UA сервер (Eclipse Milo), публикация переменных ISPF |
| `openadr` | `ispf-driver-openadr` | PRODUCTION | Apache-2.0 | OpenADR Driver: OpenADR 2.0b oadrPoll VEN over HTTP/1.1 POST (not a full VTN or XML signature stack) (лабораторный кодек и loopback-тест) |
| `panasonic-mewto` | `ispf-driver-panasonic-mewto` | PRODUCTION | Apache-2.0 | Panasonic MEWTOCOL Driver: Reads/writes Panasonic MEWTOCOL-COM ASCII D/R registers over TCP (лабораторный кодек и loopback-тест) |
| `plcnext` | `ispf-driver-plcnext` | BETA | Apache-2.0 | PLCnext Driver: PLCnext RSC-lab HTTP/JSON symbol read/write on port 41100 — not PLCnext RSC binary/gRPC (PARTIAL) |
| `pop3` | `ispf-driver-pop3` | PRODUCTION | Apache-2.0 | Опрос POP3 почтового ящика |
| `profibus` | `ispf-driver-profibus` | BETA | Apache-2.0 | PROFIBUS DP FDL-over-TCP Driver: PROFIBUS DP FDL over TCP (serial-server): SD1 station probe, SD2 slave/byte R/W; not RS-485 DP PHY / FDL ASIC (PARTIAL) |
| `profibus-pa` | `ispf-driver-profibus-pa` | BETA | Apache-2.0 | PROFIBUS PA FDL-over-TCP Driver: PROFIBUS PA FDL over TCP (serial-server): SD1/SD2 for slot/addr/pa points; not native PA PHY / DP-PA coupler (PARTIAL) |
| `profinet` | `ispf-driver-profinet` | BETA | Apache-2.0 | PROFINET DCP Driver: PROFINET DCP Identify over TCP gateway; not PROFINET RT/IRT (PARTIAL) |
| `pulsar` | `ispf-driver-pulsar` | BETA | Apache-2.0 | Apache Pulsar Lab Driver: lab binary header plus BaseCommand CONNECT; not a protobuf broker (PARTIAL) |
| `radius` | `ispf-driver-radius` | PRODUCTION | Apache-2.0 | Проверка RADIUS authentication |
| `redis` | `ispf-driver-redis` | PRODUCTION | Apache-2.0 | Redis Driver: Polls Redis keys via RESP GET and writes via SET (лабораторный кодек и loopback-тест) |
| `rockwell-csp` | `ispf-driver-rockwell-csp` | BETA | Apache-2.0 | Rockwell CSP Driver: CSP (PCCC-over-Ethernet) lab typed read/write (N/F/B) on TCP 2222 — not EtherNet/IP (PARTIAL) |
| `rockwell-df1` | `ispf-driver-rockwell-df1` | PRODUCTION | Apache-2.0 | Rockwell DF1 Driver: DF1 full-duplex protected-mode typed read/write (N/F/B) over TCP serial bridge (not native serial exclusive-owner; not EtherNet/IP CIP) (лабораторный кодек и loopback-тест) |
| `rtsp` | `ispf-driver-rtsp` | PRODUCTION | Apache-2.0 | RTSP Driver: RTSP/1.0 TCP DESCRIBE client with Session/Content-Base parsing (not RTP media, not full session stack) (лабораторный кодек и loopback-тест) |
| `s7` | `ispf-driver-s7` | PRODUCTION | Apache-2.0 | Siemens S7 ISO-on-TCP чтение/запись ПЛК |
| `schneider-umac` | `ispf-driver-schneider-umac` | PRODUCTION | Apache-2.0 | Schneider Unity/Modicon Driver: Modbus TCP FC3/FC6 for Modicon/Unity holding registers (not UMAS/Unity Pro proprietary) (лабораторный кодек и loopback-тест) |
| `scpi` | `ispf-driver-scpi` | PRODUCTION | Apache-2.0 | SCPI Driver: Polls IEEE 488.2-style SCPI queries over TCP and writes ASCII set commands (лабораторный кодек и loopback-тест) |
| `secs-gem` | `ispf-driver-secs-gem` | PRODUCTION | Apache-2.0 | SECS/GEM HSMS Driver: SEMI E37 HSMS over TCP: Select.req/rsp, S1F1/S1F2, S1F13/S1F14, S2F13/S2F14 VID, S6F1 status, S2F41 RCMD; not SECS-I serial (лабораторный кодек и loopback-тест) |
| `sigfox` | `ispf-driver-sigfox` | PRODUCTION | Apache-2.0 | Sigfox Driver: Sigfox backend callback over plain HTTP/1.1 GET /uplink (no TLS; not Backend SDK) (лабораторный кодек и loopback-тест) |
| `sip` | `ispf-driver-sip` | PRODUCTION | LicenseRef-NIST-PublicDomain | SIP OPTIONS/REGISTER probe доступности |
| `smb` | `ispf-driver-smb` | BETA | Apache-2.0 | Доступ к SMB/CIFS шарам |
| `smi-s` | `ispf-driver-smis` | PRODUCTION | Apache-2.0 | SMI-S storage CIM-XML poll |
| `smpp` | `ispf-driver-smpp` | PRODUCTION | Apache-2.0 | SMPP SMSC клиент |
| `sms` | `ispf-driver-sms` | PRODUCTION | Apache-2.0 | Исходящие SMS через HTTP relay |
| `snmp` | `ispf-driver-snmp` | PRODUCTION | Apache-2.0 | SNMP v1/v2c/v3 клиент GET/SET |
| `soap` | `ispf-driver-soap` | PRODUCTION | Apache-2.0 | SOAP HTTP клиент |
| `someip` | `ispf-driver-someip` | PRODUCTION | Apache-2.0 | SOME/IP Driver: AUTOSAR SOME/IP over TCP: 16-byte big-endian header, REQUEST/RESPONSE (messageType 0x00/0x80); service:method point mapping on port 30490. (лабораторный кодек и loopback-тест) |
| `sparkplug-b` | `ispf-driver-sparkplug-b` | PRODUCTION | Apache-2.0 | MQTT Sparkplug B Driver: Sparkplug B host: MQTT 3.1.1 subscribe NBIRTH/DBIRTH/DDATA, DCMD write, metric name mapping (лабораторный кодек и loopback-тест) |
| `ssh` | `ispf-driver-ssh` | PRODUCTION | Apache-2.0 | Удалённое выполнение SSH (JSch) |
| `stomp` | `ispf-driver-stomp` | PRODUCTION | Apache-2.0 | STOMP Driver: STOMP 1.2 over TCP or WebSocket. A point is destination or destination\|JSON path (лабораторный кодек и loopback-тест) |
| `telnet` | `ispf-driver-telnet` | PRODUCTION | Apache-2.0 | Telnet-сессия удалённых команд |
| `thread` | `ispf-driver-thread` | PRODUCTION | Apache-2.0 | Thread Spinel HDLC Driver: OpenThread Spinel HDLC over TCP (CMD_RESET 7E 80 01 02 92 7E); not 802.15.4 Thread radio / RCP silicon (лабораторный кодек и loopback-тест) |
| `toshiba-t-series` | `ispf-driver-toshiba-t-series` | BETA | Apache-2.0 | Toshiba T-series Driver: Toshiba T-series computer-link ASCII lab (D/X/Y) over TCP — not verified Toshiba computer-link (PARTIAL) |
| `uds` | `ispf-driver-uds` | PRODUCTION | Apache-2.0 | UDS (ISO 14229) Driver: DoIP/UDS subset over TCP (0x10/0x22/0x2E) — not full ISO-TP / ISO 13400 stack (лабораторный кодек и loopback-тест) |
| `unitronics` | `ispf-driver-unitronics` | PRODUCTION | Apache-2.0 | Unitronics Driver: Unitronics PCOM ASCII (MI/MB read-write) over TCP (лабораторный кодек и loopback-тест) |
| `virtual` | `ispf-driver-virtual` | PRODUCTION | Apache-2.0 | Симулятор / виртуальные профили устройств для демо и тестов |
| `visa` | `ispf-driver-visa` | PRODUCTION | Apache-2.0 | VISA-style TCP SOCKET Driver: SOCKET-only VISA-style resource strings (TCPIP::host::port::SOCKET) for SCPI-over-TCP — not NI-VISA (лабораторный кодек и loopback-тест) |
| `vmware` | `ispf-driver-vmware` | PRODUCTION | Apache-2.0 | VMware vSphere SOAP (Login + RetrieveProperties) |
| `wago` | `ispf-driver-wago` | PRODUCTION | Apache-2.0 | WAGO Driver: Modbus TCP FC3/FC6 for WAGO PFC holding registers (not CODESYS proprietary) (лабораторный кодек и loopback-тест) |
| `weather-station` | `ispf-driver-weather-station` | PRODUCTION | Apache-2.0 | Weather station Driver: Davis Vantage LOOP command over TCP (LOOP\\n + ACK); not the full 99-byte Vantage packet; not a Vaisala sensor (лабораторный кодек и loopback-тест) |
| `web-transaction` | `ispf-driver-web-transaction` | PRODUCTION | Apache-2.0 | Многошаговый HTTP transaction script |
| `webhook` | `ispf-driver-webhook` | PRODUCTION | Apache-2.0 | Исходящие webhook POST JSON уведомления |
| `websocket` | `ispf-driver-websocket` | PRODUCTION | Apache-2.0 | WebSocket Driver: RFC6455 client. useTls encrypts the socket. Retries connect unless configuration is wrong (лабораторный кодек и loopback-тест) |
| `weighbridge` | `ispf-driver-weighbridge` | PRODUCTION | Apache-2.0 | Weighbridge Driver: TCP MT-SICS level 0 (S/Z/T); not every truck-scale dialect (лабораторный кодек и loopback-тест) |
| `wirelesshart` | `ispf-driver-wirelesshart` | BETA | Apache-2.0 | WirelessHART Gateway Driver: WirelessHART gateway via HART-IP TCP (8-byte header, pass-through); not 802.15.4 WirelessHART radio / HCF stack (PARTIAL) |
| `wisun` | `ispf-driver-wisun` | PRODUCTION | Apache-2.0 | Wi-SUN Border-Router CoAP Driver: CoAP RFC 7252 CON GET over UDP (port 5683); not Wi-SUN FAN PHY / FAN stack (лабораторный кодек и loopback-тест) |
| `wmbus` | `ispf-driver-wmbus` | PRODUCTION | Apache-2.0 | Wireless M-Bus TCP Driver: Wireless M-Bus EN 13757-4 Format-A over TCP serial-server: CRC-16/EN-13757, CI 0x7A; not RF PHY (лабораторный кодек и loopback-тест) |
| `wmi` | `ispf-driver-wmi` | BETA | Apache-2.0 | Windows WMI через PowerShell (только Windows) |
| `xmpp` | `ispf-driver-xmpp` | PRODUCTION | Apache-2.0 | XMPP клиент (Smack) |
| `yaskawa-memobus` | `ispf-driver-yaskawa-memobus` | PRODUCTION | Apache-2.0 | Yaskawa Memobus Driver: Reads/writes Yaskawa Memobus holding registers via Modbus TCP FC3/FC6 (лабораторный кодек и loopback-тест) |
| `zigbee` | `ispf-driver-zigbee` | BETA | Apache-2.0 | Zigbee ASH EZSP UART Driver: ASH (EZSP UART) over TCP; not 802.15.4 and not a ZCL stack (PARTIAL) |
| `zwave` | `ispf-driver-zwave` | PRODUCTION | Apache-2.0 | Z-Wave Serial API Driver: Z-Wave Serial API over TCP (SOF 0x01, ACK 0x06, XOR checksum); not Z-Wave RF / chipmaker SDK (лабораторный кодек и loopback-тест) |

Подробные конфиги базовых драйверов — в разделах ниже. Остальные следуют тому же шаблону: `driverConfigJson` + `driverPointMappingsJson`, см. `DriverMetadata` в модуле.
