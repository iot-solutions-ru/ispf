## Registered driver catalog (163)

The `maturity` field in `GET /api/v1/drivers`: `PRODUCTION`, `BETA`, `STUB`. Labels come from `DriverProductionMatrix` / `DriverMaturityRegistry` on the server and are shown in the Web Console when selecting a driver.

The `capabilities` field — string set from `DriverCapabilityRegistry` / `DriverProductionMatrix` (ADR-0022): `read`, `write`, `subscribe`, `discovery`, `observed_at`, `quality`. Example: `opcua` → `read`, `write`, `subscribe`, `discovery`, `observed_at`.

`evidence` is `LOOPBACK_VERIFIED` or `FIELD`. `FIELD` is a named plant gate (`DriverEvidenceRegistry`); that set is empty, so every catalog driver is `LOOPBACK_VERIFIED`. `readOnly` is true when `write` is absent. The Web Console shows both next to the maturity badge. `list_drivers` returns the same fields.

### Assurance labels (what the evidence actually proves)

The registry `maturity` is a code-level label. The catalog below also states an **assurance** label that is derived from evidence (`tools/driver-readiness-audit.py`, enforced by `ContextPackContractParityTest`). Use the assurance label — not the registry label — in tenders and acceptance documents:

| Assurance | Rule |
|-----------|------|
| `PRODUCTION` | Registry `PRODUCTION` **and** at least one of: named plant verification in `DriverEvidenceRegistry` (`FIELD`); a real third-party peer in the `driver-interop.yml` CI matrix (Mosquitto, Modbus/OPC UA/SNMP/BACnet/IEC 104/DNP3/DLMS/EtherNet-IP/S7 fixtures); the driver has no external peer by design (`virtual`, `file`, `folder`, `application`, `flexible`, `jdbc`) |
| `LAB-TESTED` | Registry `PRODUCTION`, but the only evidence is an in-process lab codec plus a loopback test: no third-party peer, no real device, no field run. Do **not** present as production-proven |
| `BETA` / `STUB` | Same as the registry label |

Counts: **22** `PRODUCTION`, **91** `LAB-TESTED`, **50** `BETA`, **0** `STUB` (registry: 113 `PRODUCTION`). A driver moves to `PRODUCTION` assurance only by adding an interop-lab fixture or a named `FIELD` verification — never by editing documentation.

### Matrix & readiness status (derived from `DriverProductionMatrix`)

Current catalog totals: **113 PRODUCTION**, **50 BETA**, **0 STUB** across **163** driver packs (`READY_LAB=113`, `PARTIAL=48`, `SHELL_BETA=2`, `STUB_LAB=0`). Promotion from `BETA` (or new `STUB` scaffolds under `ispf-driver-stub-kit`) to `PRODUCTION` is demand-driven through [0002-dogfooding-gate](decisions/0002-dogfooding-gate.md) and verified mechanically by `DriverProductionMatrixTest` + `tools/driver-readiness-audit.py`:

1. The app team describes the scenario (device, point mapping, acceptance test).
2. A platform PR implements/verifies the protocol codec and driver loopback test in `ispf-driver-<id>` (`DriverMaturityEvidence`).
3. `DriverProductionMatrix` is updated and this catalog is regenerated (`python tools/driver-stubs/generate-driver-catalog-docs.py`).

Representative `BETA` / shell entries (full list in the table below and `DriverProductionMatrixTest.BETA_BY_DECISION`):

| `driverId` | Maturity | Readiness | Note |
|------------|----------|-----------|------|
| `corba` | BETA | `PARTIAL` | CORBA IIOP TCP shell — needs a third-party ORB |
| `opc-da`, `opc-bridge` | BETA | `SHELL_BETA` | Classic OPC shells — prefer `opcua` or external DA→UA |
| `icmp`, `smb`, `wmi` | BETA | `PARTIAL` | Compact reachability probe, SMB parser-only test, or Windows-only WMI |
| Field-PHY & lab-subset protocols (`profinet`, `ethercat`, `iec61850`, `profibus`, `canopen`, `zigbee`, `bluetooth-le`, `grpc`, `pulsar`, …) | BETA | `PARTIAL` | Lab subset or TCP gateway without hardware PHY/full field stack |
| `vmware`, `smi-s` | LAB-TESTED | `READY_LAB` | vSphere SOAP (`Login` + `RetrieveProperties`) / SMI-S CIM-XML parse |

Loopback tests (BL-26): `EthernetIpDeviceDriverTest`, `OpcDaDeviceDriverTest`, `OpcBridgeDeviceDriverTest`, `CorbaDeviceDriverTest`, `VmwareDeviceDriverTest` (`useHttp`), `SmisDeviceDriverTest` (`useHttp`).

See [ROADMAP.md § Phase 17.4](roadmap.md) and [driver-readiness](../evidence/ot-trust/driver-readiness.md).

### Complete `driverId` catalog

What each driver does (all packs from `gradle/driver-packs.json`, maturity/readiness from `DriverProductionMatrix`):

| `driverId` | Module | Assurance | Registry maturity | License | What it does |
|------------|--------|-----------|-------------------|---------|--------------|
| `amqp` | `ispf-driver-amqp` | LAB-TESTED | PRODUCTION | Apache-2.0 | AMQP 0-9-1 subset (header/start/tune/open/channel/basic.publish+get) — NOT AMQP 1.0, NOT full RabbitMQ feature set |
| `ansi-c12` | `ispf-driver-ansi-c12` | BETA | BETA | Apache-2.0 | ANSI C12 meter lab over TCP (logon + standard tables); not ANSI C12.18/C12.22 certified probe or relay |
| `application` | `ispf-driver-application` | PRODUCTION | PRODUCTION | Apache-2.0 | Local shell/script execution mapped to variables |
| `as-interface` | `ispf-driver-as-interface` | BETA | BETA | Apache-2.0 | AS-Interface master call over TCP gateway; not AS-i PHY |
| `asterisk` | `ispf-driver-asterisk` | LAB-TESTED | PRODUCTION | Apache-2.0 | Asterisk Manager Interface (AMI) commands |
| `aws-iot-core` | `ispf-driver-aws-iot-core` | BETA | BETA | Apache-2.0 | MQTT 3.1.1 client with AWS IoT–shaped topic mappings (not full IoT Core SDK / SigV4) |
| `azure-iot-hub` | `ispf-driver-azure-iot-hub` | BETA | BETA | Apache-2.0 | MQTT 3.1.1 client with Azure IoT Hub topic conventions (not full IoT Hub SDK) |
| `bacnet` | `ispf-driver-bacnet` | PRODUCTION | PRODUCTION | Apache-2.0 | BACnet/IP client (clean-room codec) |
| `bacnet-mstp` | `ispf-driver-bacnet-mstp` | BETA | BETA | Apache-2.0 | BACnet MS/TP clause-9 over TCP serial-server: frame type 5 Read/WriteProperty; not native RS-485 MS/TP master |
| `barcode-scanner` | `ispf-driver-barcode-scanner` | LAB-TESTED | PRODUCTION | Apache-2.0 | TCP newline-terminated scan stream: last-scan reads, value+CRLF writes |
| `beckhoff-ads` | `ispf-driver-beckhoff-ads` | LAB-TESTED | PRODUCTION | Apache-2.0 | Reads/writes ADS variables by indexGroup/indexOffset over AMS/TCP (INT/DINT/REAL/STRING) |
| `bluetooth-le` | `ispf-driver-bluetooth-le` | BETA | BETA | Apache-2.0 | H4 HCI commands over TCP; not a BLE radio and not a full GATT client; HCI_Reset and HCI_Read_BD_ADDR |
| `camera-ai` | `ispf-driver-camera-ai` | LAB-TESTED | PRODUCTION | Apache-2.0 | HTTP/1.1 client for edge vision/AI inference endpoints (GET read / POST write; no TLS) |
| `canbus-gateway` | `ispf-driver-canbus-gateway` | BETA | BETA | Apache-2.0 | CAN via LAWICEL SLCAN over TCP (standard t frames); not SocketCAN / Peak-Vector SDK |
| `canopen` | `ispf-driver-canopen` | BETA | BETA | Apache-2.0 | CANopen SDO via LAWICEL SLCAN over TCP (standard t frames); not SocketCAN / CiA stack / Vector-Peak SDK |
| `cc-link` | `ispf-driver-cc-link` | BETA | BETA | Apache-2.0 | MELSEC SLMP 3E binary (MC protocol) over TCP for D/R/W devices; CC-Link IE gateway path, not CC-Link RS-485 ASIC / CLPA stack |
| `cc-link-ie` | `ispf-driver-cc-link-ie` | BETA | BETA | Apache-2.0 | MELSEC SLMP 3E binary (MC protocol) over TCP for D/R/W via CC-Link IE gateway; not CC-Link RS-485 ASIC / IE Field ASIC / CLPA stack |
| `coap` | `ispf-driver-coap` | LAB-TESTED | PRODUCTION | Apache-2.0 | CoAP GET client (read-only) |
| `codesys` | `ispf-driver-codesys` | BETA | BETA | Apache-2.0 | CODESYS-lab text GET/SET gateway on TCP 1217 — not CODESYS network protocol / PLCHandler |
| `controlnet` | `ispf-driver-controlnet` | BETA | BETA | Apache-2.0 | ControlNet CIP Get_Attribute_Single over TCP gateway; not native ControlNet coax |
| `corba` | `ispf-driver-corba` | BETA | BETA | Apache-2.0 | CORBA IIOP TCP reachability shell (no ORB in modern JDK) |
| `cwmp` | `ispf-driver-cwmp` | LAB-TESTED | PRODUCTION | Apache-2.0 | TR-069/CWMP Inform + Get/SetParameterValues |
| `dali` | `ispf-driver-dali` | BETA | BETA | Apache-2.0 | IEC 62386 DALI forward frames (two bytes) over TCP; not native Manchester PHY / vendor USB dongle SDK |
| `delta-dvp` | `ispf-driver-delta-dvp` | LAB-TESTED | PRODUCTION | Apache-2.0 | Modbus TCP FC3/FC6 for Delta DVP/AS holding registers |
| `device-net` | `ispf-driver-device-net` | BETA | BETA | Apache-2.0 | DeviceNet CIP Get_Attribute_Single over TCP gateway; not DeviceNet CAN PHY |
| `dhcp` | `ispf-driver-dhcp` | LAB-TESTED | PRODUCTION | Apache-2.0 | DHCP discover probe |
| `dlms` | `ispf-driver-dlms` | PRODUCTION | PRODUCTION | Apache-2.0 | DLMS/COSEM meter master (TCP WRAPPER) |
| `dnp3` | `ispf-driver-dnp3` | PRODUCTION | PRODUCTION | Apache-2.0 | DNP3 TCP master — class poll plus CROB latch and g41v3 analog direct operate |
| `eebus` | `ispf-driver-eebus` | BETA | BETA | Apache-2.0 | EEBus SPINE-lite TCP lab (ASCII GET/SET); not SHIP TLS/SPINE stack, not official EEBus SDK |
| `email` | `ispf-driver-email` | LAB-TESTED | PRODUCTION | Apache-2.0 | Outbound email via HTTP relay gateway |
| `enocean` | `ispf-driver-enocean` | LAB-TESTED | PRODUCTION | Apache-2.0 | EnOcean ESP3 serial-over-TCP (sync 0x55, CRC8 poly 0x07); not Alliance SDK / TCM radio PHY |
| `ethercat` | `ispf-driver-ethercat` | BETA | BETA | Apache-2.0 | EtherCAT datagram over TCP (LRD/LWR logical access); not IgH / SOEM / hard RT master |
| `ethernet-ip` | `ispf-driver-ethernet-ip` | PRODUCTION | PRODUCTION | Apache-2.0 | EtherNet/IP CIP UCMM Read/Write Tag (Allen-Bradley class) |
| `ethernet-powerlink` | `ispf-driver-ethernet-powerlink` | BETA | BETA | Apache-2.0 | POWERLINK frame over TCP gateway; not a hard MN |
| `fanuc-focas` | `ispf-driver-fanuc-focas` | BETA | BETA | Apache-2.0 | FOCAS-shaped TCP gateway lab — length-prefixed ASCII pmc/cnc/stat on 8193; not FOCAS library / proprietary SDK / real CNC |
| `fatek` | `ispf-driver-fatek` | LAB-TESTED | PRODUCTION | Apache-2.0 | Fatek FACON ASCII command 46/47 register read-write over TCP |
| `file` | `ispf-driver-file` | PRODUCTION | PRODUCTION | Apache-2.0 | Local file metadata/content poll |
| `flexible` | `ispf-driver-flexible` | PRODUCTION | PRODUCTION | Apache-2.0 | Flexible TCP/UDP custom framing poller |
| `folder` | `ispf-driver-folder` | PRODUCTION | PRODUCTION | Apache-2.0 | Local directory listing poll |
| `foundation-fieldbus` | `ispf-driver-foundation-fieldbus` | BETA | BETA | Apache-2.0 | Foundation Fieldbus length-prefixed HSE-style probe over TCP; not an FDA session and not native H1 |
| `fuji-sph` | `ispf-driver-fuji-sph` | BETA | BETA | Apache-2.0 | Fuji SPH/MICREX computer-link ASCII lab (D/M/R) over TCP — not MICREX-SX |
| `ge-srtp` | `ispf-driver-ge-srtp` | BETA | BETA | Apache-2.0 | SRTP-lab MAILBOX read/write for %R/%AI/%AQ/%I/%Q over TCP — not full SRTP |
| `genicam` | `ispf-driver-genicam` | LAB-TESTED | PRODUCTION | Apache-2.0 | GigE Vision GVCP discovery over UDP (control-protocol header starting 42 01 00 02); not GVSP stream / GenTL / camera SDK |
| `gps-tracker` | `ispf-driver-gps-tracker` | PRODUCTION | PRODUCTION | Apache-2.0 | GPS/M2M TCP tracker listener |
| `graph-db` | `ispf-driver-graph-db` | LAB-TESTED | PRODUCTION | Apache-2.0 | Graph DB query (Neo4j / Gremlin) |
| `graphql` | `ispf-driver-graphql` | LAB-TESTED | PRODUCTION | Apache-2.0 | POSTs GraphQL queries (and optional mutations) over HTTP and maps data fields to points |
| `grpc` | `ispf-driver-grpc` | BETA | BETA | Apache-2.0 | lab HTTP/2 preface and empty SETTINGS; not HPACK and not a protobuf RPC |
| `hart-ip` | `ispf-driver-hart-ip` | LAB-TESTED | PRODUCTION | Apache-2.0 | HART-IP over TCP: session initiate and pass-through short-frame PV read (commands 1 and 3); not a full HCF stack, not an FSK modem |
| `hart-serial` | `ispf-driver-hart-serial` | LAB-TESTED | PRODUCTION | Apache-2.0 | HART short-frame over TCP serial gateway: preamble plus command 1/3 PV read; not an FSK modem, not a full HCF stack |
| `haystack` | `ispf-driver-haystack` | LAB-TESTED | PRODUCTION | Apache-2.0 | Project Haystack HTTP JSON client |
| `hitachi-hidic` | `ispf-driver-hitachi-hidic` | BETA | BETA | Apache-2.0 | Hitachi HIDIC/EH host-link ASCII lab (WR/R/M) over TCP — not verified HIDIC |
| `http` | `ispf-driver-http` | PRODUCTION | PRODUCTION | Apache-2.0 | HTTP/HTTPS client poll (GET/POST JSON/text) |
| `http-server` | `ispf-driver-http-server` | LAB-TESTED | PRODUCTION | Apache-2.0 | Embedded HTTP server endpoint for inbound requests |
| `icmp` | `ispf-driver-icmp` | BETA | BETA | Apache-2.0 | ICMP ping reachability / RTT probe |
| `idec-microsmart` | `ispf-driver-idec-microsmart` | LAB-TESTED | PRODUCTION | Apache-2.0 | IDEC MicroSmart Host Link ASCII (D/M/R read-write) over TCP |
| `iec101` | `ispf-driver-iec101` | LAB-TESTED | PRODUCTION | Apache-2.0 | IEC 60870-5-101 unbalanced FT1.2 over TCP: C_IC_NA_1, M_ME_NC_1, M_SP_NA_1, C_SC_NA_1, C_SE_NC_1. COT 1, common address 2, IOA 2, link address 1. |
| `iec103` | `ispf-driver-iec103` | LAB-TESTED | PRODUCTION | Apache-2.0 | IEC 60870-5-103 FT1.2 over TCP: ASDU 1/2/7/8/9/10/20/40; FUN/INF addressing; COT 1, ASDU address 1, link address 1. |
| `iec104` | `ispf-driver-iec104` | PRODUCTION | PRODUCTION | Apache-2.0 | IEC 60870-5-104 client (telecontrol) |
| `iec104-server` | `ispf-driver-iec104-server` | PRODUCTION | PRODUCTION | Apache-2.0 | IEC 60870-5-104 server/slave |
| `iec61850` | `ispf-driver-iec61850` | BETA | BETA | Apache-2.0 | IEC 61850 MMS client over TPKT/COTP (RFC 1006) on TCP 102; not a full SCL / 61850-8-1 stack |
| `iec61850-goose` | `ispf-driver-iec61850-goose` | BETA | BETA | Apache-2.0 | IEC 61850-8-1 GOOSE header (APPID/Length/Reserved) over UDP; not VLAN tagging / full ASN.1 GOOSE stack |
| `iec61850-sv` | `ispf-driver-iec61850-sv` | BETA | BETA | Apache-2.0 | IEC 61850-9-2 SAV header (APPID/Length/Reserved) over UDP; not IEC 61869 / 9-2LE full stack |
| `iec62056` | `ispf-driver-iec62056` | LAB-TESTED | PRODUCTION | Apache-2.0 | IEC 62056-21 Mode C ASCII readout over TCP (sign-on /?! , identification, OBIS data lines); companion to the separate DLMS/COSEM pack — not a full APDU stack |
| `ieee2030-5` | `ispf-driver-ieee2030-5` | LAB-TESTED | PRODUCTION | Apache-2.0 | IEEE 2030.5 (SEP2) HTTP/XML GET subset for EndDeviceList and MeterReading-style resources |
| `imap` | `ispf-driver-imap` | LAB-TESTED | PRODUCTION | Apache-2.0 | IMAP mailbox poll |
| `ingress-sflow` | `ispf-driver-ingress-sflow` | LAB-TESTED | PRODUCTION | Apache-2.0 | sFlow v5 UDP listener (raw capture ingress) |
| `ingress-snmp-trap` | `ispf-driver-ingress-snmp-trap` | LAB-TESTED | PRODUCTION | Apache-2.0 | SNMP trap UDP listener (raw capture ingress) |
| `ingress-syslog` | `ispf-driver-ingress-syslog` | LAB-TESTED | PRODUCTION | Apache-2.0 | Syslog UDP listener (raw capture ingress) |
| `interbus` | `ispf-driver-interbus` | BETA | BETA | Apache-2.0 | INTERBUS process image over TCP; not the Phoenix ASIC |
| `io-link` | `ispf-driver-io-link` | BETA | BETA | Apache-2.0 | IO-Link ISDU over TCP master gateway; not the PHY |
| `ip-host` | `ispf-driver-ip-host` | LAB-TESTED | PRODUCTION | Apache-2.0 | Multi-check host probe (PING/HTTP/TCP/DNS/SMTP/FTP) |
| `ipmi` | `ispf-driver-ipmi` | LAB-TESTED | PRODUCTION | Apache-2.0 | IPMI LAN BMC probe |
| `isa100` | `ispf-driver-isa100` | BETA | BETA | Apache-2.0 | ISA100 gateway ASCII/JSON lab over TCP 4840; not ISA100.11a RF / Wireless Compliance Institute stack |
| `j1939` | `ispf-driver-j1939` | BETA | BETA | Apache-2.0 | SAE J1939 via LAWICEL SLCAN over TCP (extended T frames); not SocketCAN / ISO-TP / Vector-Peak SDK |
| `jdbc` | `ispf-driver-jdbc` | PRODUCTION | PRODUCTION | Apache-2.0 | SQL JDBC SELECT poll |
| `jms` | `ispf-driver-jms` | LAB-TESTED | PRODUCTION | Apache-2.0 | JMS client (ActiveMQ-class) |
| `jmx` | `ispf-driver-jmx` | LAB-TESTED | PRODUCTION | Apache-2.0 | JMX local/remote MBean attribute poll |
| `kafka` | `ispf-driver-kafka` | LAB-TESTED | PRODUCTION | Apache-2.0 | Apache Kafka consumer/poll |
| `keyence-hostlink` | `ispf-driver-keyence-hostlink` | LAB-TESTED | PRODUCTION | Apache-2.0 | Reads/writes Keyence Host Link ASCII registers (RDS/WR) over TCP |
| `knx` | `ispf-driver-knx` | LAB-TESTED | PRODUCTION | Apache-2.0 | KNXnet/IP Tunneling subset: search/connect + GroupValue Read/Write (cEMI) over UDP |
| `knx-tp` | `ispf-driver-knx-tp` | LAB-TESTED | PRODUCTION | Apache-2.0 | KNXnet/IP SEARCH + Tunneling GroupValue Read/Write over UDP |
| `ldap` | `ispf-driver-ldap` | LAB-TESTED | PRODUCTION | Apache-2.0 | LDAP search probe |
| `lonworks` | `ispf-driver-lonworks` | BETA | BETA | Apache-2.0 | LonWorks LonTalk-IP gateway lab (ASCII GET/SET); not native LonTalk twisted-pair master, not Echelon/Adesto stack |
| `lorawan` | `ispf-driver-lorawan` | LAB-TESTED | PRODUCTION | Apache-2.0 | Semtech UDP packet-forwarder network server: PUSH_DATA/PUSH_ACK and PULL_DATA/PULL_ACK / PULL_RESP on UDP 1700; DevEUI point mapping. |
| `ls-xgt` | `ispf-driver-ls-xgt` | LAB-TESTED | PRODUCTION | Apache-2.0 | XGT dedicated read over TCP (not a certified FEnet stack) |
| `lwm2m` | `ispf-driver-lwm2m` | LAB-TESTED | PRODUCTION | Apache-2.0 | OMA LwM2M resource read via CoAP GET (RFC 7252); not a full bootstrap/observe stack |
| `matter` | `ispf-driver-matter` | BETA | BETA | Apache-2.0 | Matter TCP gateway lab (newline JSON attr/cmd on 5540); not CSA Matter operational messages / CHIP SDK / Thread-BLE commissioning |
| `mbus` | `ispf-driver-mbus` | LAB-TESTED | PRODUCTION | Apache-2.0 | M-Bus meter protocol (read-only v0.1) |
| `message-stream` | `ispf-driver-message-stream` | LAB-TESTED | PRODUCTION | Apache-2.0 | Generic TCP/UDP message stream framing |
| `mitsubishi-melsec` | `ispf-driver-mitsubishi-melsec` | LAB-TESTED | PRODUCTION | Apache-2.0 | Reads/writes MELSEC D registers via MC Protocol 3E binary (SLMP-compatible) over TCP |
| `mitsubishi-slmp` | `ispf-driver-mitsubishi-slmp` | LAB-TESTED | PRODUCTION | Apache-2.0 | Reads/writes Mitsubishi PLC D registers via SLMP 3E binary over TCP |
| `modbus-rtu` | `ispf-driver-modbus-rtu` | PRODUCTION | PRODUCTION | Apache-2.0 | Modbus RTU master over serial |
| `modbus-tcp` | `ispf-driver-modbus` | PRODUCTION | PRODUCTION | Apache-2.0 | Modbus TCP master (FC read/write holding/input/coils) |
| `modbus-udp` | `ispf-driver-modbus-udp` | PRODUCTION | PRODUCTION | Apache-2.0 | Modbus UDP master |
| `modem-at` | `ispf-driver-modem-at` | LAB-TESTED | PRODUCTION | Apache-2.0 | GSM/cellular modem AT commands over TCP/serial |
| `mqtt` | `ispf-driver-mqtt` | PRODUCTION | PRODUCTION | Apache-2.0 | MQTT 3.1.1 client (Paho mqttv3): subscribe topics and optional publish/write |
| `mqtt-sn` | `ispf-driver-mqtt-sn` | LAB-TESTED | PRODUCTION | Apache-2.0 | MQTT-SN 1.2 UDP client: CONNECT, REGISTER/SUBSCRIBE, PUBLISH QoS1 |
| `mtconnect` | `ispf-driver-mtconnect` | LAB-TESTED | PRODUCTION | Apache-2.0 | HTTP/1.1 GET of MTConnect Agent /current or /sample XML; extracts data-item values |
| `nats` | `ispf-driver-nats` | LAB-TESTED | PRODUCTION | Apache-2.0 | NATS text protocol client: INFO/CONNECT, SUB for reads, PUB for writes |
| `nmea` | `ispf-driver-nmea` | LAB-TESTED | PRODUCTION | Apache-2.0 | NMEA 0183 GNSS/sensor sentence parse |
| `ocpp` | `ispf-driver-ocpp` | LAB-TESTED | PRODUCTION | Apache-2.0 | OCPP 1.6 JSON Charge Point subset (BootNotification/Heartbeat/StatusNotification) over WebSocket |
| `odata` | `ispf-driver-odata` | LAB-TESTED | PRODUCTION | Apache-2.0 | Polls OData JSON v4 subset endpoints (value array / property) over HTTP GET |
| `odbc` | `ispf-driver-odbc` | LAB-TESTED | PRODUCTION | Apache-2.0 | ODBC via external JDBC bridge JAR (SQL read) |
| `omron-fins` | `ispf-driver-omron-fins` | LAB-TESTED | PRODUCTION | Apache-2.0 | Omron FINS PLC (read-only v0.1) |
| `onvif` | `ispf-driver-onvif` | LAB-TESTED | PRODUCTION | Apache-2.0 | ONVIF Device SOAP subset: GetDeviceInformation, GetCapabilities, Get/SetHostname |
| `opc-ae` | `ispf-driver-opc-ae` | BETA | BETA | Apache-2.0 | HTTP/JSON A&E gateway lab — not OPC Classic DCOM A&E; newline JSON alarm poll / ack / enable over TCP |
| `opc-bridge` | `ispf-driver-opc-bridge` | BETA | BETA | Apache-2.0 | OPC/LON TCP bridge connectivity shell |
| `opc-da` | `ispf-driver-opc-da` | BETA | BETA | Apache-2.0 | OPC Classic DA connectivity shell (needs Windows DCOM/bridge) |
| `opc-hda` | `ispf-driver-opc-hda` | BETA | BETA | Apache-2.0 | HDA gateway lab — not OPC Classic DCOM HDA; HTTP/JSON last-value / raw sample poll and lab insert over TCP |
| `opcua` | `ispf-driver-opcua` | PRODUCTION | PRODUCTION | Apache-2.0 | OPC UA client (Eclipse Milo): poll/subscribe/write/browse |
| `opcua-pubsub` | `ispf-driver-opcua-pubsub` | BETA | BETA | Apache-2.0 | lab UADP version/publisher header; not a full OPC UA PubSub DataSetMessage or security stack |
| `opcua-server` | `ispf-driver-opcua-server` | PRODUCTION | PRODUCTION | Apache-2.0 | OPC UA server (Eclipse Milo) exposing ISPF variables |
| `openadr` | `ispf-driver-openadr` | LAB-TESTED | PRODUCTION | Apache-2.0 | OpenADR 2.0b oadrPoll VEN over HTTP/1.1 POST (not a full VTN or XML signature stack) |
| `panasonic-mewto` | `ispf-driver-panasonic-mewto` | LAB-TESTED | PRODUCTION | Apache-2.0 | Reads/writes Panasonic MEWTOCOL-COM ASCII D/R registers over TCP |
| `plcnext` | `ispf-driver-plcnext` | BETA | BETA | Apache-2.0 | PLCnext RSC-lab HTTP/JSON symbol read/write on port 41100 — not PLCnext RSC binary/gRPC |
| `pop3` | `ispf-driver-pop3` | LAB-TESTED | PRODUCTION | Apache-2.0 | POP3 mailbox poll |
| `profibus` | `ispf-driver-profibus` | BETA | BETA | Apache-2.0 | PROFIBUS DP FDL over TCP (serial-server): SD1 station probe, SD2 slave/byte R/W; not RS-485 DP PHY / FDL ASIC |
| `profibus-pa` | `ispf-driver-profibus-pa` | BETA | BETA | Apache-2.0 | PROFIBUS PA FDL over TCP (serial-server): SD1/SD2 for slot/addr/pa points; not native PA PHY / DP-PA coupler |
| `profinet` | `ispf-driver-profinet` | BETA | BETA | Apache-2.0 | PROFINET DCP Identify over TCP gateway; not PROFINET RT/IRT |
| `pulsar` | `ispf-driver-pulsar` | BETA | BETA | Apache-2.0 | lab binary header plus BaseCommand CONNECT; not a protobuf broker |
| `radius` | `ispf-driver-radius` | LAB-TESTED | PRODUCTION | Apache-2.0 | RADIUS authentication check |
| `redis` | `ispf-driver-redis` | LAB-TESTED | PRODUCTION | Apache-2.0 | Polls Redis keys via RESP GET and writes via SET |
| `rockwell-csp` | `ispf-driver-rockwell-csp` | BETA | BETA | Apache-2.0 | CSP (PCCC-over-Ethernet) lab typed read/write (N/F/B) on TCP 2222 — not EtherNet/IP |
| `rockwell-df1` | `ispf-driver-rockwell-df1` | LAB-TESTED | PRODUCTION | Apache-2.0 | DF1 full-duplex protected-mode typed read/write (N/F/B) over TCP serial bridge (not native serial exclusive-owner; not EtherNet/IP CIP) |
| `rtsp` | `ispf-driver-rtsp` | LAB-TESTED | PRODUCTION | Apache-2.0 | RTSP/1.0 TCP DESCRIBE client with Session/Content-Base parsing (not RTP media, not full session stack) |
| `s7` | `ispf-driver-s7` | PRODUCTION | PRODUCTION | Apache-2.0 | Siemens S7 ISO-on-TCP PLC read/write |
| `schneider-umac` | `ispf-driver-schneider-umac` | LAB-TESTED | PRODUCTION | Apache-2.0 | Modbus TCP FC3/FC6 for Modicon/Unity holding registers (not UMAS/Unity Pro proprietary) |
| `scpi` | `ispf-driver-scpi` | LAB-TESTED | PRODUCTION | Apache-2.0 | Polls IEEE 488.2-style SCPI queries over TCP and writes ASCII set commands |
| `secs-gem` | `ispf-driver-secs-gem` | LAB-TESTED | PRODUCTION | Apache-2.0 | SEMI E37 HSMS over TCP: Select.req/rsp, S1F1/S1F2, S1F13/S1F14, S2F13/S2F14 VID, S6F1 status, S2F41 RCMD; not SECS-I serial |
| `sigfox` | `ispf-driver-sigfox` | LAB-TESTED | PRODUCTION | Apache-2.0 | Sigfox backend callback over plain HTTP/1.1 GET /uplink (no TLS; not Backend SDK) |
| `sip` | `ispf-driver-sip` | LAB-TESTED | PRODUCTION | LicenseRef-NIST-PublicDomain | SIP OPTIONS/REGISTER reachability probe |
| `smb` | `ispf-driver-smb` | BETA | BETA | Apache-2.0 | SMB/CIFS file share access |
| `smi-s` | `ispf-driver-smis` | LAB-TESTED | PRODUCTION | Apache-2.0 | SMI-S storage CIM-XML poll |
| `smpp` | `ispf-driver-smpp` | LAB-TESTED | PRODUCTION | Apache-2.0 | SMPP SMSC client |
| `sms` | `ispf-driver-sms` | LAB-TESTED | PRODUCTION | Apache-2.0 | Outbound SMS via HTTP relay gateway |
| `snmp` | `ispf-driver-snmp` | PRODUCTION | PRODUCTION | Apache-2.0 | SNMP v1/v2c/v3 GET/SET poll client |
| `soap` | `ispf-driver-soap` | LAB-TESTED | PRODUCTION | Apache-2.0 | SOAP HTTP client |
| `someip` | `ispf-driver-someip` | LAB-TESTED | PRODUCTION | Apache-2.0 | AUTOSAR SOME/IP over TCP: 16-byte big-endian header, REQUEST/RESPONSE (messageType 0x00/0x80); service:method point mapping on port 30490. |
| `sparkplug-b` | `ispf-driver-sparkplug-b` | LAB-TESTED | PRODUCTION | Apache-2.0 | Sparkplug B host: MQTT 3.1.1 subscribe NBIRTH/DBIRTH/DDATA, DCMD write, metric name mapping |
| `ssh` | `ispf-driver-ssh` | LAB-TESTED | PRODUCTION | Apache-2.0 | SSH remote command execution (JSch) |
| `stomp` | `ispf-driver-stomp` | LAB-TESTED | PRODUCTION | Apache-2.0 | STOMP 1.2 over TCP or WebSocket. A point is destination or destination\|JSON path |
| `telnet` | `ispf-driver-telnet` | LAB-TESTED | PRODUCTION | Apache-2.0 | Telnet remote command session |
| `thread` | `ispf-driver-thread` | LAB-TESTED | PRODUCTION | Apache-2.0 | OpenThread Spinel HDLC over TCP (CMD_RESET 7E 80 01 02 92 7E); not 802.15.4 Thread radio / RCP silicon |
| `toshiba-t-series` | `ispf-driver-toshiba-t-series` | BETA | BETA | Apache-2.0 | Toshiba T-series computer-link ASCII lab (D/X/Y) over TCP — not verified Toshiba computer-link |
| `uds` | `ispf-driver-uds` | LAB-TESTED | PRODUCTION | Apache-2.0 | DoIP/UDS subset over TCP (0x10/0x22/0x2E) — not full ISO-TP / ISO 13400 stack |
| `unitronics` | `ispf-driver-unitronics` | LAB-TESTED | PRODUCTION | Apache-2.0 | Unitronics PCOM ASCII (MI/MB read-write) over TCP |
| `virtual` | `ispf-driver-virtual` | PRODUCTION | PRODUCTION | Apache-2.0 | Simulator / virtual device profiles for demos and tests |
| `visa` | `ispf-driver-visa` | LAB-TESTED | PRODUCTION | Apache-2.0 | SOCKET-only VISA-style resource strings (TCPIP::host::port::SOCKET) for SCPI-over-TCP — not NI-VISA |
| `vmware` | `ispf-driver-vmware` | LAB-TESTED | PRODUCTION | Apache-2.0 | VMware vSphere SOAP (Login + RetrieveProperties) |
| `wago` | `ispf-driver-wago` | LAB-TESTED | PRODUCTION | Apache-2.0 | Modbus TCP FC3/FC6 for WAGO PFC holding registers (not CODESYS proprietary) |
| `weather-station` | `ispf-driver-weather-station` | LAB-TESTED | PRODUCTION | Apache-2.0 | Davis Vantage LOOP command over TCP (LOOP\\n + ACK); not the full 99-byte Vantage packet; not a Vaisala sensor |
| `web-transaction` | `ispf-driver-web-transaction` | LAB-TESTED | PRODUCTION | Apache-2.0 | Multi-step HTTP transaction script |
| `webhook` | `ispf-driver-webhook` | LAB-TESTED | PRODUCTION | Apache-2.0 | Outbound webhook POST JSON notifications |
| `websocket` | `ispf-driver-websocket` | LAB-TESTED | PRODUCTION | Apache-2.0 | RFC6455 client. useTls encrypts the socket. Retries connect unless configuration is wrong |
| `weighbridge` | `ispf-driver-weighbridge` | LAB-TESTED | PRODUCTION | Apache-2.0 | TCP MT-SICS level 0 (S/Z/T); not every truck-scale dialect |
| `wirelesshart` | `ispf-driver-wirelesshart` | BETA | BETA | Apache-2.0 | WirelessHART gateway via HART-IP TCP (8-byte header, pass-through); not 802.15.4 WirelessHART radio / HCF stack |
| `wisun` | `ispf-driver-wisun` | LAB-TESTED | PRODUCTION | Apache-2.0 | CoAP RFC 7252 CON GET over UDP (port 5683); not Wi-SUN FAN PHY / FAN stack |
| `wmbus` | `ispf-driver-wmbus` | LAB-TESTED | PRODUCTION | Apache-2.0 | Wireless M-Bus EN 13757-4 Format-A over TCP serial-server: CRC-16/EN-13757, CI 0x7A; not RF PHY |
| `wmi` | `ispf-driver-wmi` | BETA | BETA | Apache-2.0 | Windows WMI via PowerShell (Windows only) |
| `xmpp` | `ispf-driver-xmpp` | LAB-TESTED | PRODUCTION | Apache-2.0 | XMPP messaging client (Smack) |
| `yaskawa-memobus` | `ispf-driver-yaskawa-memobus` | LAB-TESTED | PRODUCTION | Apache-2.0 | Reads/writes Yaskawa Memobus holding registers via Modbus TCP FC3/FC6 |
| `zigbee` | `ispf-driver-zigbee` | BETA | BETA | Apache-2.0 | ASH (EZSP UART) over TCP; not 802.15.4 and not a ZCL stack |
| `zwave` | `ispf-driver-zwave` | LAB-TESTED | PRODUCTION | Apache-2.0 | Z-Wave Serial API over TCP (SOF 0x01, ACK 0x06, XOR checksum); not Z-Wave RF / chipmaker SDK |

Detailed configs for base drivers — in the sections below. Others follow the same pattern: `driverConfigJson` + `driverPointMappingsJson`, see `DriverMetadata` in the module.
