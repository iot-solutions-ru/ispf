#!/usr/bin/env python3
"""Regenerate full driver catalog tables in docs/en/drivers.md and docs/ru/drivers.md.

Single source of truth:
  - tools/driver-readiness-audit.py (DriverProductionMatrix.java + protocol-stub-ids.json + gradle/driver-packs.json)
  - Java DriverMetadata annotations/fields in each driver module
"""
from __future__ import annotations

import argparse
import importlib.util
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]

PURPOSE_EN = {
    "virtual": "Simulator / virtual device profiles for demos and tests",
    "mqtt": "MQTT 3.1.1 client (Paho mqttv3): subscribe topics and optional publish/write",
    "modbus-tcp": "Modbus TCP master (FC read/write holding/input/coils)",
    "modbus-rtu": "Modbus RTU master over serial",
    "modbus-udp": "Modbus UDP master",
    "snmp": "SNMP v1/v2c/v3 GET/SET poll client",
    "http": "HTTP/HTTPS client poll (GET/POST JSON/text)",
    "email": "Outbound email via HTTP relay gateway",
    "sms": "Outbound SMS via HTTP relay gateway",
    "webhook": "Outbound webhook POST JSON notifications",
    "haystack": "Project Haystack HTTP JSON client",
    "http-server": "Embedded HTTP server endpoint for inbound requests",
    "icmp": "ICMP ping reachability / RTT probe",
    "ssh": "SSH remote command execution (JSch)",
    "coap": "CoAP GET client (read-only)",
    "opcua": "OPC UA client (Eclipse Milo): poll/subscribe/write/browse",
    "opcua-server": "OPC UA server (Eclipse Milo) exposing ISPF variables",
    "opc-da": "OPC Classic DA connectivity shell (needs Windows DCOM/bridge)",
    "opc-bridge": "OPC/LON TCP bridge connectivity shell",
    "s7": "Siemens S7 ISO-on-TCP PLC read/write",
    "iec104": "IEC 60870-5-104 client (telecontrol)",
    "iec104-server": "IEC 60870-5-104 server/slave",
    "bacnet": "BACnet/IP client (clean-room codec)",
    "dnp3": "DNP3 TCP master — class poll plus CROB latch and g41v3 analog direct operate",
    "ethernet-ip": "EtherNet/IP CIP UCMM Read/Write Tag (Allen-Bradley class)",
    "dlms": "DLMS/COSEM meter master (TCP WRAPPER)",
    "jmx": "JMX local/remote MBean attribute poll",
    "jdbc": "SQL JDBC SELECT poll",
    "odbc": "ODBC via external JDBC bridge JAR (SQL read)",
    "file": "Local file metadata/content poll",
    "folder": "Local directory listing poll",
    "application": "Local shell/script execution mapped to variables",
    "message-stream": "Generic TCP/UDP message stream framing",
    "nmea": "NMEA 0183 GNSS/sensor sentence parse",
    "telnet": "Telnet remote command session",
    "soap": "SOAP HTTP client",
    "ip-host": "Multi-check host probe (PING/HTTP/TCP/DNS/SMTP/FTP)",
    "ldap": "LDAP search probe",
    "dhcp": "DHCP discover probe",
    "imap": "IMAP mailbox poll",
    "pop3": "POP3 mailbox poll",
    "radius": "RADIUS authentication check",
    "ipmi": "IPMI LAN BMC probe",
    "wmi": "Windows WMI via PowerShell (Windows only)",
    "kafka": "Apache Kafka consumer/poll",
    "jms": "JMS client (ActiveMQ-class)",
    "cwmp": "TR-069/CWMP Inform + Get/SetParameterValues",
    "web-transaction": "Multi-step HTTP transaction script",
    "graph-db": "Graph DB query (Neo4j / Gremlin)",
    "vmware": "VMware vSphere SOAP (Login + RetrieveProperties)",
    "smi-s": "SMI-S storage CIM-XML poll",
    "gps-tracker": "GPS/M2M TCP tracker listener",
    "flexible": "Flexible TCP/UDP custom framing poller",
    "mbus": "M-Bus meter protocol (read-only v0.1)",
    "modem-at": "GSM/cellular modem AT commands over TCP/serial",
    "omron-fins": "Omron FINS PLC (read-only v0.1)",
    "asterisk": "Asterisk Manager Interface (AMI) commands",
    "sip": "SIP OPTIONS/REGISTER reachability probe",
    "xmpp": "XMPP messaging client (Smack)",
    "smpp": "SMPP SMSC client",
    "smb": "SMB/CIFS file share access",
    "corba": "CORBA IIOP TCP reachability shell (no ORB in modern JDK)",
    "ingress-syslog": "Syslog UDP listener (raw capture ingress)",
    "ingress-snmp-trap": "SNMP trap UDP listener (raw capture ingress)",
    "ingress-sflow": "sFlow v5 UDP listener (raw capture ingress)",
}

PURPOSE_RU = {
    "virtual": "Симулятор / виртуальные профили устройств для демо и тестов",
    "mqtt": "MQTT 3.1.1 клиент (Paho mqttv3): подписка на топики и опциональная запись/publish",
    "modbus-tcp": "Modbus TCP master (чтение/запись holding/input/coils)",
    "modbus-rtu": "Modbus RTU master по последовательному порту",
    "modbus-udp": "Мастер Modbus UDP",
    "snmp": "SNMP v1/v2c/v3 клиент GET/SET",
    "http": "HTTP/HTTPS клиент (GET/POST JSON/text)",
    "email": "Исходящая почта через HTTP relay",
    "sms": "Исходящие SMS через HTTP relay",
    "webhook": "Исходящие webhook POST JSON уведомления",
    "haystack": "Клиент Project Haystack HTTP JSON",
    "http-server": "Встроенный HTTP-сервер для входящих запросов",
    "icmp": "ICMP ping / проверка доступности и RTT",
    "ssh": "Удалённое выполнение SSH (JSch)",
    "coap": "CoAP GET клиент (только чтение)",
    "opcua": "OPC UA клиент (Eclipse Milo): poll/subscribe/write/browse",
    "opcua-server": "OPC UA сервер (Eclipse Milo), публикация переменных ISPF",
    "opc-da": "Оболочка OPC Classic DA (нужен Windows DCOM/bridge)",
    "opc-bridge": "Оболочка OPC/LON TCP bridge",
    "s7": "Siemens S7 ISO-on-TCP чтение/запись ПЛК",
    "iec104": "IEC 60870-5-104 клиент (телемеханика)",
    "iec104-server": "IEC 60870-5-104 сервер/slave",
    "bacnet": "BACnet/IP клиент (clean-room codec)",
    "dnp3": "DNP3 TCP master — class poll, CROB latch и g41v3 analog direct operate",
    "ethernet-ip": "EtherNet/IP CIP UCMM Read/Write Tag (класс Allen-Bradley)",
    "dlms": "DLMS/COSEM master счётчиков (TCP WRAPPER)",
    "jmx": "JMX poll атрибутов MBean (local/remote)",
    "jdbc": "Опрос SQL-запросом SELECT через JDBC",
    "odbc": "ODBC через внешний JDBC bridge JAR (SQL read)",
    "file": "Опрос локального файла (метаданные/содержимое)",
    "folder": "Опрос содержимого локальной директории",
    "application": "Локальные shell/скрипты → переменные ISPF",
    "message-stream": "Универсальный TCP/UDP поток сообщений",
    "nmea": "Разбор NMEA 0183 (GNSS/датчики)",
    "telnet": "Telnet-сессия удалённых команд",
    "soap": "SOAP HTTP клиент",
    "ip-host": "Мультипроверка хоста (PING/HTTP/TCP/DNS/SMTP/FTP)",
    "ldap": "Проба поиска LDAP",
    "dhcp": "Проба DHCP discover",
    "imap": "Опрос IMAP почтового ящика",
    "pop3": "Опрос POP3 почтового ящика",
    "radius": "Проверка RADIUS authentication",
    "ipmi": "Проба IPMI LAN для BMC",
    "wmi": "Windows WMI через PowerShell (только Windows)",
    "kafka": "Потребитель/опрос Apache Kafka",
    "jms": "JMS клиент (класс ActiveMQ)",
    "cwmp": "TR-069/CWMP: Inform и Get/SetParameterValues",
    "web-transaction": "Многошаговый HTTP transaction script",
    "graph-db": "Запросы к графовой БД (Neo4j / Gremlin)",
    "vmware": "VMware vSphere SOAP (Login и RetrieveProperties)",
    "smi-s": "Опрос хранилищ по SMI-S (CIM-XML)",
    "gps-tracker": "TCP listener GPS/M2M трекеров",
    "flexible": "Гибкий TCP/UDP poller с настраиваемым framing",
    "mbus": "M-Bus протокол счётчиков (read-only v0.1)",
    "modem-at": "GSM/cellular AT-команды (TCP/serial)",
    "omron-fins": "Omron FINS ПЛК (read-only v0.1)",
    "asterisk": "Менеджерный интерфейс Asterisk (AMI)",
    "sip": "SIP OPTIONS/REGISTER probe доступности",
    "xmpp": "XMPP клиент (Smack)",
    "smpp": "SMPP SMSC клиент",
    "smb": "Доступ к SMB/CIFS шарам",
    "corba": "CORBA IIOP TCP shell (без ORB в современном JDK)",
    "ingress-syslog": "Syslog UDP listener (сырой ingress)",
    "ingress-snmp-trap": "SNMP trap UDP listener (сырой ingress)",
    "ingress-sflow": "sFlow v5 UDP listener (сырой ingress)",
}


def load_readiness_audit():
    sys.dont_write_bytecode = True
    spec = importlib.util.spec_from_file_location(
        "driver_readiness_audit",
        ROOT / "tools" / "driver-readiness-audit.py",
    )
    assert spec and spec.loader
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


def load_stub_meta() -> dict[str, dict[str, str]]:
    stub_meta: dict[str, dict[str, str]] = {}
    cur = None
    for line in (ROOT / "tools/driver-stubs/protocol-stubs.yaml").read_text(encoding="utf-8").splitlines():
        if line.startswith("  - id:"):
            cur = line.split(":", 1)[1].strip()
            stub_meta[cur] = {}
        elif cur and line.startswith("    name:"):
            stub_meta[cur]["name"] = line.split(":", 1)[1].strip()
        elif cur and line.startswith("    description:"):
            stub_meta[cur]["description"] = line.split(":", 1)[1].strip()
    return stub_meta


def parse_java_driver_metadata(path: Path) -> tuple[str, str]:
    """Extract (display_name, description) from Java `new DriverMetadata(...)` with balanced parens."""
    if not path.is_file():
        return ("", "")
    text = path.read_text(encoding="utf-8", errors="ignore")
    m = re.search(r"new\s+DriverMetadata\s*\(", text)
    if not m:
        return ("", "")
    i = m.end()
    depth, in_str, esc = 1, False, False
    args: list[str] = []
    cur: list[str] = []
    while i < len(text) and depth > 0:
        ch = text[i]
        if esc:
            cur.append(ch)
            esc = False
        elif ch == "\\" and in_str:
            cur.append(ch)
            esc = True
        elif ch == '"':
            in_str = not in_str
            cur.append(ch)
        elif not in_str:
            if ch == "(":
                depth += 1
                cur.append(ch)
            elif ch == ")":
                depth -= 1
                if depth > 0:
                    cur.append(ch)
            elif ch == "," and depth == 1:
                args.append("".join(cur))
                cur = []
            else:
                cur.append(ch)
        else:
            cur.append(ch)
        i += 1
    if cur:
        args.append("".join(cur))
    vals: list[str] = []
    for arg in args[:4]:
        parts = re.findall(r'"((?:[^"\\]|\\.)*)"', arg)
        vals.append("".join(parts).strip() if parts else "")
    while len(vals) < 4:
        vals.append("")
    return (vals[1], vals[3])


def en_purpose(driver_id: str, java_desc: str, mat: str, stub_meta: dict) -> str:
    if driver_id in PURPOSE_EN:
        return PURPOSE_EN[driver_id]
    if java_desc:
        return java_desc
    if mat == "STUB" and driver_id in stub_meta:
        return stub_meta[driver_id].get("description") or stub_meta[driver_id].get("name") or driver_id
    return f"{driver_id} device driver"


PURPOSE_RU_EXTRA = {
    "amqp": "Подмножество AMQP 0-9-1 (header/start/tune/open/channel/basic.publish+get) — не AMQP 1.0 и не полный набор возможностей RabbitMQ",
    "ansi-c12": "Лабораторный обмен со счётчиком ANSI C12 по TCP (logon + стандартные таблицы); не сертифицированный зонд или реле ANSI C12.18/C12.22",
    "as-interface": "Вызов мастера AS-Interface через TCP-шлюз; не физический уровень AS-i",
    "aws-iot-core": "Клиент MQTT 3.1.1 с топиками в стиле AWS IoT (без полного SDK IoT Core и без SigV4)",
    "azure-iot-hub": "Клиент MQTT 3.1.1 с соглашениями о топиках Azure IoT Hub (без полного SDK IoT Hub)",
    "bacnet-mstp": "BACnet MS/TP (clause 9) через TCP-сервер последовательных портов: кадры типа 5 Read/WriteProperty; не нативный мастер MS/TP по RS-485",
    "barcode-scanner": "Поток сканирования по TCP с завершением строкой: чтение последнего скана, запись значения с CRLF",
    "beckhoff-ads": "Чтение и запись переменных ADS по indexGroup/indexOffset поверх AMS/TCP (INT/DINT/REAL/STRING)",
    "bluetooth-le": "Команды H4 HCI поверх TCP; не радиоканал BLE и не полный клиент GATT; HCI_Reset и HCI_Read_BD_ADDR",
    "camera-ai": "HTTP/1.1-клиент для периферийных конечных точек видеоаналитики/ИИ (GET — чтение, POST — запись; без TLS)",
    "canbus-gateway": "CAN через LAWICEL SLCAN поверх TCP (стандартные кадры t); не SocketCAN и не SDK Peak/Vector",
    "canopen": "CANopen SDO через LAWICEL SLCAN поверх TCP (стандартные кадры t); не SocketCAN, не стек CiA и не SDK Vector/Peak",
    "cc-link": "MELSEC SLMP 3E binary (протокол MC) по TCP для устройств D/R/W; путь через шлюз CC-Link IE, не RS-485 ASIC CC-Link и не стек CLPA",
    "cc-link-ie": "MELSEC SLMP 3E binary (протокол MC) по TCP для D/R/W через шлюз CC-Link IE; не RS-485 ASIC CC-Link, не ASIC IE Field и не стек CLPA",
    "codesys": "Лабораторный текстовый шлюз GET/SET CODESYS на TCP 1217 — не сетевой протокол CODESYS и не PLCHandler",
    "controlnet": "ControlNet CIP Get_Attribute_Single через TCP-шлюз; не нативная коаксиальная сеть ControlNet",
    "dali": "Прямые кадры IEC 62386 DALI (два байта) по TCP; не физический уровень Manchester и не SDK USB-адаптера производителя",
    "delta-dvp": "Modbus TCP FC3/FC6 для holding-регистров Delta DVP/AS",
    "device-net": "DeviceNet CIP Get_Attribute_Single через TCP-шлюз; не физический уровень DeviceNet CAN",
    "eebus": "Лабораторный TCP-обмен EEBus SPINE-lite (ASCII GET/SET); не SHIP TLS/стек SPINE и не официальный SDK EEBus",
    "enocean": "EnOcean ESP3 (последовательный порт поверх TCP; sync 0x55, CRC8 poly 0x07); не SDK Alliance и не радиоуровень TCM",
    "ethercat": "Датаграммы EtherCAT поверх TCP (логический доступ LRD/LWR); не IgH/SOEM и не мастер жёсткого реального времени",
    "ethernet-powerlink": "Кадры POWERLINK через TCP-шлюз; не управляющий узел жёсткого реального времени",
    "fanuc-focas": "Лабораторный TCP-шлюз в стиле FOCAS — ASCII pmc/cnc/stat с префиксом длины на порту 8193; не библиотека FOCAS, не проприетарный SDK и не реальный ЧПУ",
    "fatek": "Чтение/запись регистров Fatek FACON, ASCII-команды 46/47, по TCP",
    "foundation-fieldbus": "Зонд Foundation Fieldbus в стиле HSE с префиксом длины по TCP; не сессия FDA и не нативный H1",
    "fuji-sph": "Лабораторный ASCII-обмен Fuji SPH/MICREX computer-link (D/M/R) по TCP — не MICREX-SX",
    "ge-srtp": "Лабораторное чтение/запись SRTP MAILBOX для %R/%AI/%AQ/%I/%Q по TCP — не полный SRTP",
    "genicam": "Обнаружение GigE Vision GVCP по UDP (заголовок управляющего протокола 42 01 00 02); не поток GVSP, не GenTL и не SDK камер",
    "graphql": "POST-запросы GraphQL (и необязательные мутации) по HTTP; поля data сопоставляются с точками",
    "grpc": "Лабораторные HTTP/2 preface и пустой SETTINGS; без HPACK и без protobuf RPC",
    "hart-ip": "HART-IP по TCP: инициация сессии и сквозное чтение PV короткими кадрами (команды 1 и 3); не полный стек HCF и не FSK-модем",
    "hart-serial": "Короткие кадры HART через TCP-шлюз последовательного порта: преамбула и чтение PV командами 1/3; не FSK-модем и не полный стек HCF",
    "hitachi-hidic": "Лабораторный ASCII-обмен Hitachi HIDIC/EH host-link (WR/R/M) по TCP — не проверенный HIDIC",
    "idec-microsmart": "ASCII Host Link IDEC MicroSmart (чтение/запись D/M/R) по TCP",
    "iec101": "IEC 60870-5-101, несбалансированный FT1.2 по TCP: C_IC_NA_1, M_ME_NC_1, M_SP_NA_1, C_SC_NA_1, C_SE_NC_1. COT 1, общий адрес 2, IOA 2, адрес канала 1",
    "iec103": "IEC 60870-5-103, FT1.2 по TCP: ASDU 1/2/7/8/9/10/20/40; адресация FUN/INF; COT 1, адрес ASDU 1, адрес канала 1",
    "iec61850": "Клиент IEC 61850 MMS поверх TPKT/COTP (RFC 1006) на TCP 102; не полный стек SCL / 61850-8-1",
    "iec61850-goose": "Заголовок IEC 61850-8-1 GOOSE (APPID/Length/Reserved) по UDP; без VLAN-тегов и без полного стека ASN.1 GOOSE",
    "iec61850-sv": "Заголовок IEC 61850-9-2 SAV (APPID/Length/Reserved) по UDP; не полный стек IEC 61869 / 9-2LE",
    "iec62056": "ASCII-считывание IEC 62056-21 режима C по TCP (sign-on /?!, идентификация, строки данных OBIS); дополняет отдельный пакет DLMS/COSEM — не полный стек APDU",
    "ieee2030-5": "Подмножество IEEE 2030.5 (SEP2): HTTP/XML GET для EndDeviceList и ресурсов вида MeterReading",
    "interbus": "Образ процесса INTERBUS по TCP; не ASIC Phoenix",
    "io-link": "IO-Link ISDU через TCP-шлюз мастера; не физический уровень",
    "isa100": "Лабораторный ASCII/JSON-шлюз ISA100 по TCP 4840; не радиоуровень ISA100.11a и не стек Wireless Compliance Institute",
    "j1939": "SAE J1939 через LAWICEL SLCAN поверх TCP (расширенные кадры T); не SocketCAN, не ISO-TP и не SDK Vector/Peak",
    "keyence-hostlink": "Чтение/запись регистров Keyence Host Link ASCII (RDS/WR) по TCP",
    "knx": "Подмножество KNXnet/IP Tunneling: search/connect и GroupValue Read/Write (cEMI) по UDP",
    "knx-tp": "KNXnet/IP SEARCH и Tunneling GroupValue Read/Write по UDP",
    "lonworks": "Лабораторный шлюз LonWorks LonTalk-IP (ASCII GET/SET); не нативный мастер LonTalk по витой паре и не стек Echelon/Adesto",
    "lorawan": "Сетевой сервер Semtech UDP packet-forwarder: PUSH_DATA/PUSH_ACK и PULL_DATA/PULL_ACK/PULL_RESP на UDP 1700; сопоставление точек по DevEUI",
    "ls-xgt": "Выделенное чтение XGT по TCP (не сертифицированный стек FEnet)",
    "lwm2m": "Чтение ресурсов OMA LwM2M через CoAP GET (RFC 7252); не полный стек bootstrap/observe",
    "matter": "Лабораторный TCP-шлюз Matter (JSON attr/cmd с переводом строки на 5540); не рабочие сообщения CSA Matter, не CHIP SDK и не ввод в эксплуатацию Thread/BLE",
    "mitsubishi-melsec": "Чтение/запись регистров MELSEC D по MC Protocol 3E binary (совместимо с SLMP) по TCP",
    "mitsubishi-slmp": "Чтение/запись регистров D ПЛК Mitsubishi по SLMP 3E binary через TCP",
    "mqtt-sn": "Клиент MQTT-SN 1.2 по UDP: CONNECT, REGISTER/SUBSCRIBE, PUBLISH QoS1",
    "mtconnect": "HTTP/1.1 GET XML /current или /sample агента MTConnect; извлекает значения data-item",
    "nats": "Клиент текстового протокола NATS: INFO/CONNECT, SUB для чтения, PUB для записи",
    "ocpp": "Подмножество OCPP 1.6 JSON для Charge Point (BootNotification/Heartbeat/StatusNotification) по WebSocket",
    "odata": "Опрос конечных точек подмножества OData JSON v4 (массив value / свойство) по HTTP GET",
    "onvif": "Подмножество ONVIF Device SOAP: GetDeviceInformation, GetCapabilities, Get/SetHostname",
    "opc-ae": "Лабораторный HTTP/JSON-шлюз A&E — не OPC Classic DCOM A&E; опрос, квитирование и включение аварий через JSON с переводом строки по TCP",
    "opc-hda": "Лабораторный шлюз HDA — не OPC Classic DCOM HDA; опрос последнего значения и сырых отсчётов через HTTP/JSON и лабораторная вставка по TCP",
    "opcua-pubsub": "Лабораторный заголовок UADP (версия/издатель); не полный DataSetMessage OPC UA PubSub и не стек безопасности",
    "openadr": "VEN OpenADR 2.0b: oadrPoll через HTTP/1.1 POST (без полного VTN и без стека XML-подписей)",
    "panasonic-mewto": "Чтение/запись регистров D/R Panasonic MEWTOCOL-COM (ASCII) по TCP",
    "plcnext": "Лабораторное чтение/запись символов PLCnext RSC через HTTP/JSON на порту 41100 — не бинарный RSC/gRPC PLCnext",
    "profibus": "PROFIBUS DP FDL по TCP (сервер последовательных портов): зондирование станции SD1, чтение/запись slave/byte SD2; не физический уровень RS-485 DP и не ASIC FDL",
    "profibus-pa": "PROFIBUS PA FDL по TCP (сервер последовательных портов): SD1/SD2 для точек slot/addr/pa; не нативный физический уровень PA и не coupler DP-PA",
    "profinet": "PROFINET DCP Identify через TCP-шлюз; не PROFINET RT/IRT",
    "pulsar": "Лабораторный бинарный заголовок и BaseCommand CONNECT; не protobuf-брокер",
    "redis": "Опрос ключей Redis командой RESP GET и запись командой SET",
    "rockwell-csp": "Лабораторное типизированное чтение/запись CSP (PCCC поверх Ethernet) для N/F/B на TCP 2222 — не EtherNet/IP",
    "rockwell-df1": "DF1 полнодуплексный защищённый режим, типизированное чтение/запись (N/F/B) через TCP-мост последовательного порта (не нативный эксклюзивный последовательный порт; не EtherNet/IP CIP)",
    "rtsp": "TCP-клиент RTSP/1.0 DESCRIBE с разбором Session/Content-Base (без медиапотока RTP и без полного стека сессий)",
    "schneider-umac": "Modbus TCP FC3/FC6 для holding-регистров Modicon/Unity (не проприетарный UMAS/Unity Pro)",
    "scpi": "Опрос запросов SCPI в стиле IEEE 488.2 по TCP и запись ASCII-команд установки",
    "secs-gem": "SEMI E37 HSMS по TCP: Select.req/rsp, S1F1/S1F2, S1F13/S1F14, S2F13/S2F14 VID, статус S6F1, S2F41 RCMD; не последовательный SECS-I",
    "sigfox": "Обратный вызов бэкенда Sigfox по обычному HTTP/1.1 GET /uplink (без TLS; не SDK Backend)",
    "someip": "AUTOSAR SOME/IP по TCP: 16-байтный заголовок big-endian, REQUEST/RESPONSE (messageType 0x00/0x80); сопоставление точек service:method на порту 30490",
    "sparkplug-b": "Хост Sparkplug B: подписка MQTT 3.1.1 на NBIRTH/DBIRTH/DDATA, запись через DCMD, сопоставление имён метрик",
    "stomp": "STOMP 1.2 по TCP или WebSocket. Точка — destination или destination|путь JSON",
    "thread": "OpenThread Spinel HDLC по TCP (CMD_RESET 7E 80 01 02 92 7E); не радио 802.15.4 Thread и не кремний RCP",
    "toshiba-t-series": "Лабораторный ASCII-обмен Toshiba T-series computer-link (D/X/Y) по TCP — не проверенный computer-link Toshiba",
    "uds": "Подмножество DoIP/UDS по TCP (0x10/0x22/0x2E) — не полный ISO-TP / ISO 13400",
    "unitronics": "ASCII PCOM Unitronics (чтение/запись MI/MB) по TCP",
    "visa": "Строки ресурсов в стиле VISA только для SOCKET (TCPIP::host::port::SOCKET) для SCPI по TCP — не NI-VISA",
    "wago": "Modbus TCP FC3/FC6 для holding-регистров WAGO PFC (не проприетарный CODESYS)",
    "weather-station": "Команда Davis Vantage LOOP по TCP (LOOP\\n + ACK); не полный 99-байтный пакет Vantage; не датчик Vaisala",
    "websocket": "Клиент RFC 6455. useTls шифрует сокет. Повторяет подключение, если конфигурация не ошибочна",
    "weighbridge": "TCP MT-SICS уровня 0 (S/Z/T); не каждый диалект автомобильных весов",
    "wirelesshart": "Шлюз WirelessHART через HART-IP по TCP (8-байтный заголовок, сквозная передача); не радио 802.15.4 WirelessHART и не стек HCF",
    "wisun": "CoAP RFC 7252 CON GET по UDP (порт 5683); не физический уровень Wi-SUN FAN и не стек FAN",
    "wmbus": "Wireless M-Bus EN 13757-4 Format-A через TCP-сервер последовательных портов: CRC-16/EN-13757, CI 0x7A; не радиоуровень",
    "yaskawa-memobus": "Чтение/запись holding-регистров Yaskawa Memobus через Modbus TCP FC3/FC6",
    "zigbee": "ASH (EZSP UART) по TCP; не 802.15.4 и не стек ZCL",
    "zwave": "Serial API Z-Wave по TCP (SOF 0x01, ACK 0x06, XOR-контрольная сумма); не радио Z-Wave и не SDK производителя чипа",
}

PURPOSE_RU.update(PURPOSE_RU_EXTRA)

RU_ASSURANCE_NOTE = {
    "PRODUCTION": "",
    "LAB-TESTED": " (проверен лабораторным кодеком и loopback-тестом; без interop и полевой проверки)",
    "BETA": " (бета: подмножество протокола или оболочка)",
    "STUB": " (заглушка)",
}


def ru_purpose(driver_id: str, en: str, java_name: str, mat: str, assurance: str, stub_meta: dict) -> str:
    if driver_id in PURPOSE_RU:
        return PURPOSE_RU[driver_id]
    if mat == "STUB" and driver_id in stub_meta:
        name = stub_meta[driver_id].get("name", driver_id)
        desc = stub_meta[driver_id].get("description", "")
        return f"{name}: {desc} (stub TCP-доступности; кодек пока не реализован)"
    raise SystemExit(
        f"driver '{driver_id}' has no Russian description: add it to PURPOSE_RU / PURPOSE_RU_EXTRA in "
        "tools/driver-stubs/generate-driver-catalog-docs.py (English: " + (en or "n/a") + ")"
    )


def build_rows():
    audit_mod = load_readiness_audit()
    audit_rows, summary = audit_mod.audit()
    catalog = json.loads((ROOT / "gradle/driver-packs.json").read_text(encoding="utf-8"))
    stub_meta = load_stub_meta()
    rows = []
    for audit_row in audit_rows:
        driver_id = audit_row.driver_id
        module = audit_row.pack_id
        entry = catalog[module]
        java_path = ROOT / "packages" / module / "src/main/java" / (entry["driverClass"].replace(".", "/") + ".java")
        java_name, java_desc = parse_java_driver_metadata(java_path)
        en = en_purpose(driver_id, java_desc, audit_row.maturity, stub_meta)
        ru = ru_purpose(driver_id, en, java_name, audit_row.maturity, audit_row.assurance, stub_meta)
        rows.append(
            (
                driver_id,
                module,
                audit_row.maturity,
                audit_row.assurance,
                audit_row.readiness,
                entry.get("licenseType", "Apache-2.0"),
                en,
                ru,
            )
        )
    return rows, summary


def render_en(rows, summary: dict) -> str:
    by_mat = summary["byMaturity"]
    by_ready = summary["byReadiness"]
    prod = by_mat.get("PRODUCTION", 0)
    beta = by_mat.get("BETA", 0)
    stub = by_mat.get("STUB", 0)
    ready_lab = by_ready.get("READY_LAB", 0)
    shell_beta = by_ready.get("SHELL_BETA", 0)
    partial = by_ready.get("PARTIAL", 0)
    stub_lab = by_ready.get("STUB_LAB", 0)
    by_assurance = summary["byAssurance"]
    a_prod = by_assurance.get("PRODUCTION", 0)
    a_lab = by_assurance.get("LAB-TESTED", 0)

    lines = [
        f"## Registered driver catalog ({len(rows)})",
        "",
        "The `maturity` field in `GET /api/v1/drivers`: `PRODUCTION`, `BETA`, `STUB`. Labels come from `DriverProductionMatrix` / `DriverMaturityRegistry` on the server and are shown in the Web Console when selecting a driver.",
        "",
        "The `capabilities` field — string set from `DriverCapabilityRegistry` / `DriverProductionMatrix` (ADR-0022): `read`, `write`, `subscribe`, `discovery`, `observed_at`, `quality`. Example: `opcua` → `read`, `write`, `subscribe`, `discovery`, `observed_at`.",
        "",
        "`evidence` is `LOOPBACK_VERIFIED` or `FIELD`. `FIELD` is a named plant gate (`DriverEvidenceRegistry`); that set is empty, so every catalog driver is `LOOPBACK_VERIFIED`. `readOnly` is true when `write` is absent. The Web Console shows both next to the maturity badge. `list_drivers` returns the same fields.",
        "",
        "### Assurance labels (what the evidence actually proves)",
        "",
        "The registry `maturity` is a code-level label. The catalog below also states an **assurance** label that is derived from evidence (`tools/driver-readiness-audit.py`, enforced by `ContextPackContractParityTest`). Use the assurance label — not the registry label — in tenders and acceptance documents:",
        "",
        "| Assurance | Rule |",
        "|-----------|------|",
        "| `PRODUCTION` | Registry `PRODUCTION` **and** at least one of: named plant verification in `DriverEvidenceRegistry` (`FIELD`); a real third-party peer in the `driver-interop.yml` CI matrix (Mosquitto, Modbus/OPC UA/SNMP/BACnet/IEC 104/DNP3/DLMS/EtherNet-IP/S7 fixtures); the driver has no external peer by design (`virtual`, `file`, `folder`, `application`, `flexible`, `jdbc`) |",
        "| `LAB-TESTED` | Registry `PRODUCTION`, but the only evidence is an in-process lab codec plus a loopback test: no third-party peer, no real device, no field run. Do **not** present as production-proven |",
        "| `BETA` / `STUB` | Same as the registry label |",
        "",
        f"Counts: **{a_prod}** `PRODUCTION`, **{a_lab}** `LAB-TESTED`, **{beta}** `BETA`, **{stub}** `STUB` (registry: {prod} `PRODUCTION`). A driver moves to `PRODUCTION` assurance only by adding an interop-lab fixture or a named `FIELD` verification — never by editing documentation.",
        "",
        "### Matrix & readiness status (derived from `DriverProductionMatrix`)",
        "",
        f"Current catalog totals: **{prod} PRODUCTION**, **{beta} BETA**, **{stub} STUB** across **{len(rows)}** driver packs (`READY_LAB={ready_lab}`, `PARTIAL={partial}`, `SHELL_BETA={shell_beta}`, `STUB_LAB={stub_lab}`). Promotion from `BETA` (or new `STUB` scaffolds under `ispf-driver-stub-kit`) to `PRODUCTION` is demand-driven through [0002-dogfooding-gate](decisions/0002-dogfooding-gate.md) and verified mechanically by `DriverProductionMatrixTest` + `tools/driver-readiness-audit.py`:",
        "",
        "1. The app team describes the scenario (device, point mapping, acceptance test).",
        "2. A platform PR implements/verifies the protocol codec and driver loopback test in `ispf-driver-<id>` (`DriverMaturityEvidence`).",
        "3. `DriverProductionMatrix` is updated and this catalog is regenerated (`python tools/driver-stubs/generate-driver-catalog-docs.py`).",
        "",
        "Representative `BETA` / shell entries (full list in the table below and `DriverProductionMatrixTest.BETA_BY_DECISION`):",
        "",
        "| `driverId` | Maturity | Readiness | Note |",
        "|------------|----------|-----------|------|",
        "| `corba` | BETA | `PARTIAL` | CORBA IIOP TCP shell — needs a third-party ORB |",
        "| `opc-da`, `opc-bridge` | BETA | `SHELL_BETA` | Classic OPC shells — prefer `opcua` or external DA→UA |",
        "| `icmp`, `smb`, `wmi` | BETA | `PARTIAL` | Compact reachability probe, SMB parser-only test, or Windows-only WMI |",
        "| Field-PHY & lab-subset protocols (`profinet`, `ethercat`, `iec61850`, `profibus`, `canopen`, `zigbee`, `bluetooth-le`, `grpc`, `pulsar`, …) | BETA | `PARTIAL` | Lab subset or TCP gateway without hardware PHY/full field stack |",
        "| `vmware`, `smi-s` | LAB-TESTED | `READY_LAB` | vSphere SOAP (`Login` + `RetrieveProperties`) / SMI-S CIM-XML parse |",
        "",
        "Loopback tests (BL-26): `EthernetIpDeviceDriverTest`, `OpcDaDeviceDriverTest`, `OpcBridgeDeviceDriverTest`, `CorbaDeviceDriverTest`, `VmwareDeviceDriverTest` (`useHttp`), `SmisDeviceDriverTest` (`useHttp`).",
        "",
        "See [ROADMAP.md § Phase 17.4](roadmap.md) and [driver-readiness](../evidence/ot-trust/driver-readiness.md).",
        "",
        "### Complete `driverId` catalog",
        "",
        "What each driver does (all packs from `gradle/driver-packs.json`, maturity/readiness from `DriverProductionMatrix`):",
        "",
        "| `driverId` | Module | Assurance | Registry maturity | License | What it does |",
        "|------------|--------|-----------|-------------------|---------|--------------|",
    ]
    for driver_id, module, mat, assurance, _readiness, lic, en, _ru in rows:
        lines.append(f"| `{driver_id}` | `{module}` | {assurance} | {mat} | {lic} | {en.replace('|', '\\|')} |")
    lines.append("")
    lines.append(
        "Detailed configs for base drivers — in the sections below. Others follow the same pattern: `driverConfigJson` + `driverPointMappingsJson`, see `DriverMetadata` in the module."
    )
    return "\n".join(lines) + "\n"


def render_ru(rows, summary: dict) -> str:
    by_mat = summary["byMaturity"]
    by_ready = summary["byReadiness"]
    prod = by_mat.get("PRODUCTION", 0)
    beta = by_mat.get("BETA", 0)
    stub = by_mat.get("STUB", 0)
    ready_lab = by_ready.get("READY_LAB", 0)
    shell_beta = by_ready.get("SHELL_BETA", 0)
    partial = by_ready.get("PARTIAL", 0)
    stub_lab = by_ready.get("STUB_LAB", 0)
    by_assurance = summary["byAssurance"]
    a_prod = by_assurance.get("PRODUCTION", 0)
    a_lab = by_assurance.get("LAB-TESTED", 0)

    lines = [
        f"## Зарегистрированный каталог драйверов ({len(rows)})",
        "",
        "Поле `maturity` в `GET /api/v1/drivers`: `PRODUCTION`, `BETA`, `STUB`. Метки задаются в `DriverProductionMatrix` / `DriverMaturityRegistry` на сервере и отображаются в Web Console при выборе драйвера.",
        "",
        "Поле `capabilities` — строковый набор из `DriverCapabilityRegistry` / `DriverProductionMatrix` (ADR-0022): `read`, `write`, `subscribe`, `discovery`, `observed_at`, `quality`. Пример: `opcua` → `read`, `write`, `subscribe`, `discovery`, `observed_at`.",
        "",
        "`evidence` — `LOOPBACK_VERIFIED` или `FIELD`. `FIELD` — именной заводской допуск (`DriverEvidenceRegistry`); этот набор пуст, поэтому каждый драйвер каталога — `LOOPBACK_VERIFIED`. `readOnly` истинен, когда нет `write`. Веб-консоль показывает оба признака рядом с бейджем зрелости. `list_drivers` возвращает те же поля.",
        "",
        "### Уровни доказанности (что подтверждено фактически)",
        "",
        "Зрелость в реестре (`maturity`) — метка уровня кода. Ниже в каталоге указан также **уровень доказанности**, выводимый из свидетельств (`tools/driver-readiness-audit.py`, проверяется `ContextPackContractParityTest`). В тендерах и приёмочных документах используйте уровень доказанности, а не метку реестра:",
        "",
        "| Уровень | Правило |",
        "|---------|---------|",
        "| `PRODUCTION` | В реестре `PRODUCTION` **и** выполнено хотя бы одно: именная проверка на площадке в `DriverEvidenceRegistry` (`FIELD`); реальный сторонний партнёр в матрице CI `driver-interop.yml` (Mosquitto, стенды Modbus/OPC UA/SNMP/BACnet/IEC 104/DNP3/DLMS/EtherNet-IP/S7); у драйвера по построению нет внешнего партнёра (`virtual`, `file`, `folder`, `application`, `flexible`, `jdbc`) |",
        "| `LAB-TESTED` | В реестре `PRODUCTION`, но подтверждением служит только лабораторный кодек в одном процессе и loopback-тест: нет стороннего партнёра, реального устройства и полевой проверки. **Нельзя** выдавать за проверенный в промышленной эксплуатации |",
        "| `BETA` / `STUB` | Совпадает с меткой реестра |",
        "",
        f"Итого: **{a_prod}** `PRODUCTION`, **{a_lab}** `LAB-TESTED`, **{beta}** `BETA`, **{stub}** `STUB` (в реестре `PRODUCTION` — {prod}). Драйвер получает уровень `PRODUCTION` только после добавления стенда в interop-лабораторию или именной проверки `FIELD`, а не правкой документации.",
        "",
        "Расшифровка кодов готовности (`readiness`): `READY_LAB` — в реестре `PRODUCTION`, есть исходники и loopback-тест (лабораторный уровень, не полевой); `PARTIAL` — `BETA` или неполная реализация; `SHELL_BETA` — оболочка из top-20 в статусе `BETA`; `STUB_LAB` — заглушка протокола с тестом контракта пакета.",
        "",
        "### Порядок перевода драйверов из `BETA` в `PRODUCTION` и допуск к площадке",
        "",
        f"В текущем каталоге (`DriverProductionMatrix`) **{prod}** драйверов уровня **`PRODUCTION`**, **{beta}** — **`BETA`**, пустых заглушек **`STUB`** — **{stub}** (`READY_LAB={ready_lab}`, `PARTIAL={partial}`, `SHELL_BETA={shell_beta}`, `STUB_LAB={stub_lab}`; `ispf-driver-stub-kit` используется как заготовка при добавлении новых протоколов). Перевод драйвера из `BETA` в `PRODUCTION` выполняется по запросу проектной команды ([ADR-0002](decisions/0002-dogfooding-gate.md) и [допуск драйверов](driver-promotion.md)):",
        "",
        "1. Проектная команда фиксирует целевое устройство, маппинг точек и приёмочный сценарий.",
        "2. В модуле `ispf-driver-<id>` дорабатывается полный кодек и добавляется тест обмена с эмулятором/стендом (`DriverMaturityEvidence`).",
        "3. Обновляется запись в `DriverProductionMatrix` и перегенерируется каталог (`python tools/driver-stubs/generate-driver-catalog-docs.py`).",
        "",
        "Основные драйверы, остающиеся в статусе `BETA`:",
        "",
        "| `driverId` | Зрелость | Готовность | Причина |",
        "|------------|----------|------------|---------|",
        "| `corba` | BETA | `PARTIAL` | Оболочка подключения CORBA IIOP — требует внешней ORB |",
        "| `opc-da`, `opc-bridge` | BETA | `SHELL_BETA` | Оболочки Classic OPC — рекомендуется использовать `opcua` или внешний шлюз DA→UA |",
        "| `icmp`, `smb`, `wmi` | BETA | `PARTIAL` | Компактные пробы либо зависимость от Windows-окружения без Linux-стенда в CI |",
        "| TCP-шлюзы полевых шин и лабораторные подмножества (`profinet`, `ethercat`, `iec61850`, `profibus`, `canopen`, `zigbee`, `bluetooth-le`, `grpc`, `pulsar` и др.) | BETA | `PARTIAL` | Передача кадра поверх TCP без аппаратного уровня шины или подмножество протокола |",
        "",
        "### Полный каталог `driverId`",
        "",
        "Что делает каждый драйвер (все packs из `gradle/driver-packs.json`, зрелость из `DriverProductionMatrix`):",
        "",
        "| `driverId` | Модуль | Уровень доказанности | Зрелость в реестре | Лицензия | Назначение |",
        "|------------|--------|----------------------|--------------------|----------|------------|",
    ]
    for driver_id, module, mat, assurance, _readiness, lic, _en, ru in rows:
        lines.append(f"| `{driver_id}` | `{module}` | {assurance} | {mat} | {lic} | {ru.replace('|', '\\|')} |")
    lines.append("")
    lines.append(
        "Подробные конфиги базовых драйверов — в разделах ниже. Остальные следуют тому же шаблону: `driverConfigJson` + `driverPointMappingsJson`, см. `DriverMetadata` в модуле."
    )
    return "\n".join(lines) + "\n"


def extract_spliced(path: Path, start_markers: tuple[str, ...], end_marker: str, body: str) -> str:
    text = path.read_text(encoding="utf-8")
    start = None
    for marker in start_markers:
        if marker in text:
            start = text.index(marker)
            break
    if start is None:
        raise SystemExit(f"Start marker not found in {path}: {start_markers}")
    end = text.index(end_marker, start)
    return text[:start] + body.rstrip() + "\n\n" + text[end:]


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--check", action="store_true", help="Verify generated catalog files match without modifying disk")
    args = ap.parse_args(argv)

    rows, summary = build_rows()
    assert rows, "driver catalog is empty"
    en_body = render_en(rows, summary)
    ru_body = render_ru(rows, summary)

    en_generated = ROOT / "tools/driver-stubs/generated-catalog-en.md"
    ru_generated = ROOT / "tools/driver-stubs/generated-catalog-ru.md"
    en_doc = ROOT / "docs/en/drivers.md"
    ru_doc = ROOT / "docs/ru/drivers.md"

    en_doc_new = extract_spliced(
        en_doc,
        ("## Registered driver catalog (163)", "## Registered driver catalog (162)", "## Registered driver catalog (58)"),
        "### v0.1 limitations (native / full stack required)",
        en_body,
    )
    ru_doc_new = extract_spliced(
        ru_doc,
        ("## Зарегистрированный каталог драйверов (163)", "## Зарегистрированный каталог драйверов (162)", "## Каталог зарегистрированных драйверов (58)"),
        "### Ограничения v0.1 (нужен native / полный стек)",
        ru_body,
    )

    targets = [
        (en_generated, en_body),
        (ru_generated, ru_body),
        (en_doc, en_doc_new),
        (ru_doc, ru_doc_new),
    ]
    if args.check:
        mismatches = [
            str(p.relative_to(ROOT))
            for p, expected in targets
            if not p.exists() or p.read_text(encoding="utf-8") != expected
        ]
        if mismatches:
            print(f"Driver catalog docs out of date: {', '.join(mismatches)}", file=sys.stderr)
            return 1
        print(f"driver catalog docs OK ({len(rows)} drivers, maturity={summary['byMaturity']}, readiness={summary['byReadiness']})")
        return 0

    for path, content in targets:
        path.write_text(content, encoding="utf-8")
        print(f"updated {path.relative_to(ROOT)}")
    print(f"catalog rows: {len(rows)} maturity={summary['byMaturity']} readiness={summary['byReadiness']}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
