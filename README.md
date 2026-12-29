# ISPF — IoT, SCADA, MES, and the shop-floor side of ERP

**One self-hosted system for a plant.** Devices on the network, operator screens, alarms, history, production accounting, and the workflows between them. Same object tree, same API, same console — on your server or in your cloud.

Website: [ispf.ai](https://ispf.ai) · Demo: [demo.iot-solutions.ru](https://demo.iot-solutions.ru/) · Wiki: [github.com/iot-solutions-ru/ispf/wiki](https://github.com/iot-solutions-ru/ispf/wiki) · Repo: [github.com/iot-solutions-ru/ispf](https://github.com/iot-solutions-ru/ispf)

> **По-русски:** **[Как устроен ISPF](docs/ru/learn.md)** · **[Быстрый старт за 15 мин](docs/ru/getting-started.md#попробовать-ispf-15-минут)** · **[Полное оглавление документации](docs/ru/readme.md)** · **[Краткое руководство в Wiki](https://github.com/iot-solutions-ru/ispf/wiki)**

[![License: AGPL v3](https://img.shields.io/badge/License-AGPL%20v3-blue.svg)](LICENSE)
[![Docs](https://img.shields.io/badge/docs-English%20%7C%20Русский-0A7EA4)](docs/README.md)
[![Learn](https://img.shields.io/badge/learn-Path%20A%20%2B%20B-0A7EA4)](docs/en/learn.md)
[![Changelog](https://img.shields.io/badge/changelog-Keep%20a%20Changelog-orange)](CHANGELOG.md)
[![Stack](https://img.shields.io/badge/stack-Spring%20Boot%204%20%2B%20React%2019-informational)](docs/en/architecture.md)

On a typical site those jobs are five products and a year of integration. Here a device, a dashboard, an alert rule, a correlator, and a BPMN workflow are nodes of one tree, and you talk to all of them the same way. Orchestration and twin logic sit on **SINGLETON** or **INSTANCE** hubs. A `DEVICE` node is the driver and the telemetry, nothing else.

<!-- Hero: when ready, drop docs/assets/ispf-hero.gif and change src below (script: docs/assets/README.md). -->

<p align="center">
  <img src="docs/assets/ispf-operator-hmi.png" alt="ISPF operator HMI — Mini-CHP station overview with AI assistant" width="450" />
  &nbsp;
  <img src="docs/assets/ispf-scada-snmp.png" alt="ISPF SCADA mimic editor — main oil pipeline P&ID with symbol library" width="450" />
</p>

<p align="center">
  <img src="docs/assets/ispf-dashboard-builder.png" alt="ISPF dashboard builder — charts, network graph, and spreadsheet widgets" width="450" />
  &nbsp;
  <img src="docs/assets/ispf-bpmn-workflow.png" alt="ISPF BPMN workflow — MES work-order dispatch editor" width="450" />
</p>


> **Business logic lives on the platform** — models, variables, events, functions, and workflows. The core ships generic engines; solutions are declarative configuration (bundle deploy), not core forks. See [architecture](docs/en/architecture.md).

<p align="center">
  <img src="docs/assets/ispf-architecture-flow.svg" alt="ISPF flow: OT drivers to object tree to HMI, alerts, BPMN, and operators" width="920" />
</p>

### Hosted solution UIs (ui-packs)

Industry apps ship as React SPAs at `/apps/<appId>/` — not pages inside the admin console. Live gallery: [demo.iot-solutions.ru](https://demo.iot-solutions.ru/) (`admin` / `admin`).

<p align="center">
  <img src="docs/assets/ispf-readme-farmtwin-ui.png" alt="FarmTwin — digital twin of a pig farm" width="450" />
  &nbsp;
  <img src="docs/assets/ispf-readme-warehousetwin-ui.png" alt="WarehouseTwin — warehouse digital twin floor plan" width="450" />
</p>

<p align="center">
  <img src="docs/assets/ispf-readme-storetwin-ui.png" alt="StoreTwin — retail floor digital twin and planograms" width="450" />
  &nbsp;
  <img src="docs/assets/ispf-readme-oil-control-ui.png" alt="Oil Control — fuel balance and imbalance monitoring" width="450" />
</p>

<p align="center">
  <img src="docs/assets/ispf-readme-coffegate-ui.png" alt="CoffeeGate — coffee machine fleet overview" width="450" />
  &nbsp;
  <img src="docs/assets/ispf-readme-laminate-flow-ui.png" alt="Laminate-flow MES — weekly production board" width="450" />
</p>

<p align="center">
  <img src="docs/assets/ispf-readme-claims-control-ui.png" alt="Claims Control — claims command center" width="450" />
  &nbsp;
  <img src="docs/assets/ispf-readme-predictive-ui.png" alt="Predictive analytics — 3D equipment monitor" width="450" />
</p>

<p align="center">
  <img src="docs/assets/ispf-readme-monitoring-ui.png" alt="Engineering systems monitoring — summary dashboard" width="450" />
  &nbsp;
  <img src="docs/assets/ispf-readme-m11-monitor-ui.png" alt="IT infrastructure monitoring — NMS overview" width="450" />
</p>

<p align="center">
  <img src="docs/assets/ispf-readme-lims-ui.png" alt="LIMS — laboratory dashboard" width="450" />
</p>

## What actually runs

**Field and IoT.** 162 driver packs: Modbus, OPC UA, S7, MQTT, SNMP, BACnet, IEC-104, DNP3, JDBC, ONVIF, RTSP, and a long tail. 114 are marked PRODUCTION in the lab matrix (codec and tests). What each pack speaks: [drivers](docs/en/drivers.md). A check of a protocol on a customer site is arranged with the [field playbook](docs/en/field-pilot-playbook.md).

**SCADA.** Mimic editor in the browser, 218 P&ID symbols (valves, pumps, tanks, pipes, electrical), a symbol bound to a variable, and a command back to the device from the same screen. A camera on that screen is the camera or gateway page or stream (MJPEG, HLS, or WebRTC) in an `html-snippet` iframe or a ui-pack. The `onvif`, `rtsp`, and `camera-ai` drivers describe and control the camera; they do not draw the picture. Dashboards for trends, tables, maps, and spreadsheets. Operator mode is the same screens without the admin tree. Symbol library: [scada](docs/en/scada.md).

**Alarms and shift processes.** A CEL condition on a variable fires an event. A correlator can start a BPMN workflow from that event. The workflow waits on an operator in the work queue, calls a function, or branches. A trip, a work order, and an escalation are the same mechanism. [automation](docs/en/automation.md) · [workflows](docs/en/workflows.md).

**History.** The screen reads the last value. Trends and shift reports read the historian. Local profile is a file H2 database. In production the hot tier is PostgreSQL/Timescale (about a week of operator trends), the warm tier is ClickHouse, and cold export is Parquet. Cassandra stays experimental. [historian tiers](docs/en/historian-tiers.md).

**MES.** Lines, shifts, OEE, batches, SPC, and dispatch are configuration on the tree. The catalog bundle `mes-platform` carries dispatch, OEE, batch, and quality; `mes-oee-reference` is the separate OEE reference. The model follows ISA-95. The operator opens them as dashboards of one app (`?mode=operator&app=mes-platform`). [MES](docs/en/mes.md) · [platform reference](docs/en/reference-mes-platform.md).

**The shop floor’s side of ERP.** Orders, batches, yield, and what the shop has to tell the office. Catalog bundles cover ISA-95 contours for a core plant, pharma, printing, APS, and CMMS. Where a demo exchanges data with an accounting system, the bundle says the exchange is simulated. A live 1C or SAP connector is project work for a named site.

**Twins and ready sites.** An INSTANCE hub is a twin with its own logic: a farm, a warehouse, a store, a tank farm, a CHP. The operator UI for those is a React app at `/apps/<appId>/`, built outside this repo and installed as a ui-pack. The pictures above are that gallery. Live catalog: [marketplace.ispf.ai](https://marketplace.ispf.ai).

**People, tenants, other sites.** TOTP, rights down to a variable, separate tenants, an audit log. The cluster (hot standby 1+1 and multi-replica active-active) is Stable and confirmed on the lab stand; artifacts are on the [cluster](docs/en/cluster.md) page. Federation when a second site has to see the first. Helm, and an ARM image for a Raspberry Pi 4 (4 GB) when the box is in the field. **4 vCPU and 8 GB RAM** is a recommended server, not a floor. FSTEC certification is arranged on the customer's request. [security](docs/en/security.md) · [deployment](docs/en/deployment.md).

**Assistant.** You write the task in the console. The agent lays out devices, screens, and rules, shows each step, and waits for an OK before it writes. 67 regression scenarios cover that path. [ai-development](docs/en/ai-development.md).

**How a solution leaves the laptop.** `ispf pack` or a bundle deploy. Or Application Git: pull a release, push a branch, open a PR ([ADR-0063](docs/en/decisions/0063-application-git-lifecycle.md)). Logic stays in hub functions and binding rules. Widgets only display variables.

A code-verified read against Ignition, PI, Opcenter, and the rest is the [competitive scorecard](docs/en/competitive-scorecard.md) (about 8.0 / 10 as of the September 2026 audit). First hour on the product: [learn](docs/en/learn.md) · [по-русски](docs/ru/learn.md).

## Why people install it

| Job | Where it lives |
| --- | --- |
| One address space for tags, screens, and processes | Object tree, CEL bindings |
| Operator screens, not only a protocol gateway | Explorer, operator mode, SCADA mimics |
| An alarm that starts real work | Alert rule → correlator → BPMN |
| A plant solution without a fork of the server | Bundle + ui-pack |
| The tree in git | `ispf pack`, or Application Git |
| A stack you can patch yourself | Java 25, Spring Boot 4, React 19, PostgreSQL |
| Hot standby and active-active | Cluster, confirmed on the lab stand — [cluster](docs/en/cluster.md) |
| A camera on the screen | Camera or gateway page/stream in an iframe or ui-pack; drivers do not draw it |
| A small box or a normal server | Raspberry Pi 4, 4 GB; 4 vCPU / 8 GB recommended |
| FSTEC | Arranged on the customer's request |

## Quick start

### All-in-one release (Windows / Linux / macOS)

**Portable zip** (JDK **25**): download `ispf-*-portable.zip` from [GitHub Releases](https://github.com/iot-solutions-ru/ispf/releases), unzip, then `start.bat` (Windows) or `./start.sh` (Linux/macOS).

Uses an **embedded H2** file DB (no PostgreSQL to install). After first start: `data/ispf-local.mv.db` next to the JAR.

The zip includes an **evaluation driver set** in `drivers/` (`virtual`, `modbus`, `mqtt`, `http`, `jdbc`, and the same small set a source `bootRun` uses). `start.bat` / `start.sh` point `ISPF_DRIVER_PACKS_DIR` at that folder when you have not set it. That is enough to start `demo-sensor-01`. Delete `data/` to reset the database; leave `drivers/` in place. OPC UA, SNMP, and the rest of the 160+ packs are not in the zip — build them with `./gradlew syncAllDriverPacks` or ship an air-gap bundle.

**Container** ([GitHub Packages](https://github.com/iot-solutions-ru/ispf/pkgs/container/ispf-server)):

```bash
docker pull ghcr.io/iot-solutions-ru/ispf-server:latest
docker run --rm -p 8080:8080 -v ispf-data:/opt/ispf/data ghcr.io/iot-solutions-ru/ispf-server:latest
```

Open http://localhost:8080 — login `admin` / `admin`. Operator HMI: http://localhost:8080?mode=operator

The image ships the same evaluation drivers at `/opt/ispf/drivers`. The volume above is H2 data only and does not replace them.

ISPF plus a broker and a Modbus TCP slave (no PostgreSQL, no Keycloak):

```bash
docker compose -f deploy/docker-compose.evaluate.yml up -d
```

Console http://127.0.0.1:8080, `admin` / `admin` on the `local` profile. From a container on that network the slave is `modbus:502` and an `mqtt` device uses `brokerUrl` `tcp://mosquitto:1883` (anonymous, no TLS, not a plant network). From the laptop: `127.0.0.1:1883` and `127.0.0.1:5502`. The root `docker compose up` does not start ISPF.

### From source (dev)

**Requirements:** `JAVA_HOME` or `PATH` must point at JDK 17 through 27 so the wrapper can start. The server compiles and runs on JDK **25**; the Foojay plugin downloads 25 when it is not already installed. Python 3 on `PATH` (the server build writes a fresh AI context pack under `build/generated/` and does not modify the committed pack). Node.js 22.22.2+ on 22.x, 24.15.0+ on 24.x or 26+ for the console. Docker is optional (Postgres/NATS/Keycloak for fuller stacks). The portable zip is different: that JAR needs JDK 25.

Windows PowerShell, from the repository root:

```
.\gradlew.bat :packages:ispf-server:bootRun --args="--spring.profiles.active=local"
```

```bash
# Linux / macOS — local profile (H2, no OAuth; syncs a small set of dev driver packs)
./gradlew :packages:ispf-server:bootRun --args="--spring.profiles.active=local"
```

The API is up when http://localhost:8080/api/v1/info includes `version`. This `bootRun` does not serve the console on port 8080. In a second terminal: `cd apps/web-console`, then `npm install`, then `npm run dev`, and open http://localhost:5173 (`admin` / `admin`). Agents follow the same steps in [AGENTS.md](AGENTS.md).

| URL | Purpose |
| --- | ------- |
| http://localhost:8080 | Admin console (all-in-one JAR) |
| http://localhost:5173 | Admin console (Vite dev) |
| http://localhost:8080?mode=operator | Operator HMI (all-in-one JAR) |
| http://localhost:5173?mode=operator | Operator HMI (Vite dev) |
| http://localhost:8080/api/v1/info | Version / capabilities |
| http://localhost:8080/actuator/health | Health |

Full guide: [Getting started](docs/en/getting-started.md) · [Начать работу](docs/ru/getting-started.md)

> Avoid a cold `./gradlew test` on first day — it builds the full driver matrix and can take a long time. Prefer `bootRun` + the console, or `./tools/ci/pr-fast.sh` / `.\tools\ci\pr-fast.ps1` before a PR.

### Demo objects (local profile)

| Path | Purpose |
| ---- | ------- |
| `root.platform.devices.demo-sensor-01` | Virtual sensor + alarm |
| `root.platform.dashboards.demo-sensor` | HMI dashboard |
| `root.platform.alert-rules.temperature-threshold-exceeded` | CEL alert rule |
| `root.platform.correlators.alarm-handler-on-threshold-event` | Correlator → workflow |
| `root.platform.workflows.demo-alarm-handler` | BPMN demo |
| `root.platform.devices.snmp-localhost` | SNMP agent |

## Documentation

**Start here:** [Learn ISPF](docs/en/learn.md) · [Try ISPF (≈15 min)](docs/en/getting-started.md#try-ispf-15-minutes) · [Docs hub by role](docs/en/readme.md)

| | English (canonical) | Русский |
| --- | ------------------- | ------- |
| Learn | [learn.md](docs/en/learn.md) | [learn.md](docs/ru/learn.md) |
| Hub | [docs/en/readme.md](docs/en/readme.md) | [docs/ru/readme.md](docs/ru/readme.md) |
| Product | [product.md](docs/en/product.md) | [product.md](docs/ru/product.md) |
| Getting started | [getting-started.md](docs/en/getting-started.md) | [getting-started.md](docs/ru/getting-started.md) |
| Architecture | [architecture.md](docs/en/architecture.md) | [architecture.md](docs/ru/architecture.md) |
| Drivers | [drivers.md](docs/en/drivers.md) | [drivers.md](docs/ru/drivers.md) |
| Applications / Git | [applications.md](docs/en/applications.md#application-git-adr-0063) | [applications.md](docs/ru/applications.md#application-git-adr-0063) |
| Solution developer | [solution-developer-guide.md](docs/en/solution-developer-guide.md) | [solution-developer-guide.md](docs/ru/solution-developer-guide.md) |
| API | [api.md](docs/en/api.md) | [api.md](docs/ru/api.md) |
| License | [license.md](docs/en/license.md) | [license.md](docs/ru/license.md) |
| Roadmap | [roadmap.md](docs/en/roadmap.md) | [roadmap.md](docs/ru/roadmap.md) |

More: [operator guide](docs/en/operator-guide.md) · [common design mistakes](docs/en/anti-patterns.md) · [glossary](docs/en/glossary.md) · [ADRs](docs/en/decisions/readme.md) · [doc hub](docs/README.md)

## Repository layout

```text
iot-solutions-platform-framework/
├── packages/           # Core, CEL, drivers, server (Spring Boot)
├── apps/web-console/   # React admin + operator UI
├── examples/           # demo-app, MES/HVAC references, labs
├── docs/en · docs/ru   # Canonical EN + Russian docs
├── site/               # Project GitHub Pages (EN + RU)
├── deploy/             # Compose, VPS, Grafana, edge
└── docker-compose.yml
```

## License

**[GNU Affero General Public License v3.0](LICENSE)** — platform (`ispf-server`, `web-console`, core packages).

Optional **Enterprise** dual-license: [LICENSE-COMMERCIAL.md](LICENSE-COMMERCIAL.md) · [commercial licensing](docs/en/commercial-licensing.md).

Driver packs and application bundles may use separate terms. Details: [license](docs/en/license.md) · [NOTICE](NOTICE).

Output the AI agent produces in a customer's installation belongs to the customer; no warranty of originality, and model provider terms may apply: [AI output rights](docs/en/ai-output-rights.md) · [ru](docs/ru/ai-output-rights.md) (informational notice, separate from the license).

## Contributing & feedback

Issues and PRs welcome — especially driver/HMI bugs, docs fixes, and real-plant pilot feedback.

Notable product changes go in a fragment under **[changelog.d/](changelog.d/)** and **[docs/ru/changelog.d/](docs/ru/changelog.d/)**. The release step assembles them into **[CHANGELOG.md](CHANGELOG.md)**. See [CONTRIBUTING.md](CONTRIBUTING.md).

If ISPF helps your project, a GitHub ★ helps others discover it. For OT / integrator discussions, open an issue with your stack (protocols, historian size, HMI constraints).
