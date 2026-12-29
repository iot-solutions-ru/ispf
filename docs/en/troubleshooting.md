> **Language:** Canonical English. Russian edition: [ru/troubleshooting.md](../ru/troubleshooting.md).

# Troubleshooting the first session

> **Status:** Stable — first-hour failures. Tags: [doc-status.md](doc-status.md).

Use this when a laptop install does not reach the demo sensor. Each section is a symptom, the check, and what the result means. Design rules for a project you are building are in [Common design mistakes](anti-patterns.md). Things the platform does not claim are in [Known limitations](known-limitations.md).

The checks below assume the server is on port `8080`. If you set `ISPF_SERVER_PORT`, use that port instead.

---

## The browser cannot open the console

**Which URL.** The portable zip and the container serve the console at `http://localhost:8080`. A source run (Option C) serves it at `http://localhost:5173`, and only while both the API and `npm run dev` in `apps/web-console` are running. Why a source run has two ports: [Getting started](getting-started.md#why-two-processes-and-two-ports).

**Check.** From the same machine:

```bash
curl -sS http://localhost:8080/api/v1/info
curl -sS http://localhost:8080/actuator/health
```

`/api/v1/info` answers without a token and includes `version`. `/actuator/health` answers without a token. `{"status":"UP"}` means the process is serving.

**Connection refused or a timeout.** No ISPF process is listening. The portable zip is `start.bat` / `start.sh`. The image is the `docker run` line in [Getting started](getting-started.md). From source, the local profile is:

```bash
./gradlew :packages:ispf-server:bootRun --args="--spring.profiles.active=local"
```

**`/api/v1/info` answers, but `http://localhost:8080` returns 404.** This is a source `bootRun`, which serves only the API on port 8080. Spring's Whitelabel page is that 404. Start the console in a second terminal (`cd apps/web-console && npm install && npm run dev`) and open `http://localhost:5173`. The portable zip and the container serve the console on port 8080 themselves.

**`bootRun` says the port is already in use.** Something is already listening. Ask it who it is:

```bash
curl -sS http://localhost:8080/api/v1/info
curl -sS http://localhost:8080/api/v1/auth/config
```

`shortName` `ISPF` means this platform. `version` and `javaVersion` identify the build. `environment` is `ispf.environment` (default `dev`). It is not the Spring profile and not the directory that launched the process. `mode` `local` in auth config means `admin` / `admin` applies. `mode` `oidc` means those passwords are not this server's login. With a token, `GET /api/v1/platform/effective-config` includes `profile.activeProfiles` when at least one Spring profile is active (for example `local`). A process started with no profile omits that field. The API does not name the checkout folder or the person who started the process.

**Something else answers, and it is not ISPF.** Another program owns port 8080, or an older ISPF is still running. Stop that process, or start this one with a different `ISPF_SERVER_PORT`.

---

## The process exits before the port opens

**Default profile is not the laptop profile.** Without `local`, the server expects PostgreSQL at `localhost:5432/ispf` (user `ispf`, password `ispf`, unless `ISPF_DB_URL` / `ISPF_DB_USER` / `ISPF_DB_PASSWORD` say otherwise) and an OIDC issuer at `http://localhost:8180/realms/ispf`. The portable zip and the container already start the local profile: embedded H2 in `data/ispf-local` (`/opt/ispf/data/ispf-local` in the container), no PostgreSQL. A source checkout does not. Use the `bootRun` line above, or start PostgreSQL and Keycloak with `docker compose up -d` and the `dev` profile. Profile table: [Getting started](getting-started.md#summary-of-spring-profiles).

**The log says `Startup security guard refused boot`.** `ispf.security.strict-startup=true` (the `prod` profile) stopped the start. The same line names the cause: WebSocket origins `*`, the debug role header left on, or RBAC turned off. Fix that setting. Do not turn the guard off to get a demo going. Details: [Security](security.md).

---

## Sign-in rejects `admin` / `admin`

**Check.**

```bash
curl -sS http://localhost:8080/api/v1/auth/config
```

| `mode` | What to do |
|--------|------------|
| `local` | A new local database has `admin` / `admin`, `developer` / `developer`, and `operator` / `operator`. `operator` opens the operator screen and does not edit the object tree. That is the role, not a failed install. If this laptop already changed the password, stop ISPF and delete `data/` (leave `drivers/` in place) to recreate those accounts. |
| `oidc` | The built-in passwords are not this server's login. `localLoginEnabled` is false. Sign in with the issuer and client id in the same response. |

A wrong password is HTTP 401, `Invalid username or password`. After 5 failures for the same account and client address, the next attempt is HTTP 429, `Too many failed login attempts`, for 15 minutes.

`admin` / `admin` is for a local evaluation. Change it before the machine is reachable on a network. [Security](security.md).

The header `X-ISPF-Role` does not sign you in. It is off unless `ISPF_LOCAL_ROLE_HEADER_ENABLED=true`.

---

## `demo-sensor-01` never moves

A 404 for this device on a clean database usually means the demo fixtures are disabled. See [the sensor walkthrough](getting-started.md#4-walk-through-the-built-in-demo-in-the-browser) for the environment setting and use a separate test instance.

The demo device needs the `virtual` driver and a started poll.

**Check** (token from `POST /api/v1/auth/login` on a `local` server):

```bash
curl -sS -H "Authorization: Bearer $TOKEN" http://localhost:8080/api/v1/drivers
```

HTTP 401 means the token is missing or was issued for another server. A JSON list with no `"id":"virtual"` means the evaluation packs are not loaded.

| How you started | Where the packs are |
|-----------------|---------------------|
| Portable zip | `drivers/` next to the JAR. `start.bat` / `start.sh` set `ISPF_DRIVER_PACKS_DIR` when you have not set it. |
| Container | `/opt/ispf/drivers` in the image. A volume on `/opt/ispf/data` does not replace them. |
| `bootRun` | `build/driver-packs`, filled by `syncDevDriverPacks`. |

Deleting `data/` resets the H2 database and does not remove `drivers/`. Deleting `drivers/`, or pointing `ISPF_DRIVER_PACKS_DIR` at an empty folder, removes the protocols.

The evaluation set is the small one (`virtual`, `modbus`, `mqtt`, `http`, `jdbc`, and the rest of that set). OPC UA, SNMP, and the rest of the catalog are not in the zip or the image. Build them with `./gradlew syncAllDriverPacks` or bring an air-gap bundle. [Getting started](getting-started.md#how-driver-packs-are-loaded).

When `virtual` is in the list, start the demo poll:

```bash
curl -X POST "http://localhost:8080/api/v1/drivers/runtime/start?devicePath=root.platform.devices.demo-sensor-01" \
  -H "Authorization: Bearer $TOKEN"
```

`temperature` then follows a sine wave. It crosses `threshold`, `alarmActive` becomes true, and the sample alert writes a journal event.

---

## An MQTT device stays down on the local profile

The `local` profile does not start a broker, and the platform's own MQTT client is off (`ispf.mqtt.enabled=false`). A `DEVICE` that uses the `mqtt` driver still needs a broker you start yourself. The `dev` profile expects Mosquitto from `docker compose` on port `1883`. A bundle whose broker host is a placeholder such as `mqtt-broker.example.invalid` will not connect until that host is a broker you run.

---

## `ispf validate --strict` fails

From a checkout, after `npm install` in `tools/ispf-cli`:

```bash
node tools/ispf-cli/bin/ispf.mjs validate <solution-dir> --local --strict
```

`LOGIC_HOST_DEVICE` means application logic sits on an object of type `DEVICE`. A `DEVICE` is the driver and its tags. The orchestrator is a `SINGLETON` (one hub) or an `INSTANCE` (one twin per unit). Without `--strict`, authoring reports that as a warning. `--strict` and the marketplace catalog make it an error. [Application principles](application-principles.md), [Common design mistakes](anti-patterns.md).

`HEAVY_WIDGET_EXPRESSION` means a widget `expression`, `condition`, or `script` is 400 characters or longer. Move that calculation to a hub binding or function. The widget only displays the variable.

---

## The trend is empty

History is written only when `historyEnabled` is on for that variable. On the local profile the store is the H2 file, not ClickHouse.

The disk spool in front of sole-store ClickHouse (`ispf.variable-history.spool`) is shipped and **off**. It does not apply to JDBC or to dual-write. It is not a second buffer on another ISPF node, and ISPF does not create a ClickHouse cluster. The metric `oldest_age_ms` on dual-write catch-up is the age of an open catch-up range, not how far ClickHouse lags PostgreSQL. [Variable history](variable-history.md), [Known limitations](known-limitations.md).

---

## Deploy or other API calls return 401

Obtain a token from the server you are calling:

```bash
curl -sS -X POST http://localhost:8080/api/v1/auth/login \
  -H "Content-Type: application/json" \
  -d '{"username":"admin","password":"admin"}'
```

Send it as `Authorization: Bearer <token>`. `ISPF_BASE_URL` must be that same origin (default `http://localhost:8080`). A token from another host is not accepted here. On an `oidc` server, use the identity provider's access token, not `admin` / `admin`.

---

## A schedule `actionType` write returns `Invalid schedule actionJson`

The stored `actionJson` is not valid JSON, so the type cannot be checked against it. Clear `actionJson` first with `PUT /api/v1/objects/by-path/variables` and the value `{}` or a blank string. Then write `actionType`, then the new payload. A `write_point` payload is accepted only after `actionType` is `write_point`. The object editor saves both fields with one `PUT /api/v1/platform-schedules/by-path/action`. A backup import checks the action format while it creates nodes and requires the invoke target only after the tree is complete. A schedule with no action does not record `lastError` on each tick. If the pair write fails, the schedule owner and revision stay as they were, in memory and in the database.

<a id="health-down-redis"></a>

## `/actuator/health` is DOWN because Redis is unreachable

**Symptom.** `GET /actuator/health` is `DOWN`, and the `redis` component is the one that failed. The console and `/api/v1/info` may still answer.

**Cause.** `ISPF_REDIS_ENABLED=true` while nothing answers on the Redis address. `management.health.redis.enabled` follows that flag. On a single node the platform default is `false`, and Redis is not required. `docker-compose.vps-single.yml` used to force `ISPF_REDIS_ENABLED=true` in `environment:`, which overrides `env_file`. That line is gone: the value comes from `ispf-server.env` or stays `false`. A cluster still sets the flag (`docker-compose.vps-cluster.yml`); path interest needs Redis to answer PING.

**Fix.** On one node, set `ISPF_REDIS_ENABLED=false` in `ispf-server.env` (or delete the key) and recreate the container (`docker compose up -d --force-recreate`). `docker restart` does not reload `environment` or `env_file`. On a cluster, start Redis and point `ISPF_REDIS_HOST` at it. When the key is absent, `vps-single-rollout.sh` writes `ISPF_REDIS_ENABLED=true` if something is already listening on `127.0.0.1:6379`, and `false` otherwise.

<a id="https-response-cut-off"></a>

## A large HTTPS response is cut off

**Symptom.** A response that is complete on the server arrives truncated on the client, often near 16–20 KiB. `POST /api/v1/ai/mcp` with `tools/list` is large enough to show it. The server does not truncate that body.

**Check, from the ISPF host and from the client, the same request:**

```bash
curl -sS -o /tmp/r.json -w '%{http_code} %{size_download}\n' --http1.1 \
  -H "Authorization: Bearer $T" -H 'Content-Type: application/json' \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}' \
  https://<host>/api/v1/ai/mcp
```

Repeat without `--http1.1`. If the host writes the full size and the client stops near 16–20 KiB on both HTTP/1.1 and HTTP/2, the cut is on the path (provider, filter, VPN), not in ISPF.

**nginx.** `grep -E "proxy_temp|upstream prematurely|Permission denied" /var/log/nginx/error.log`. A line `open() "/var/cache/nginx/proxy_temp/..." failed (13)` means the cache directory owner is wrong: `chown -R nginx: /var/cache/nginx/proxy_temp` (in `nginx:alpine`, a volume mounted as root has the same effect).

**MTU.** From the client, `ping -M do -s 1372 <host>`. Loss means the tunnel MTU/MSS is too high (`iptables -t mangle … --clamp-mss-to-pmtu`).

**What the templates do.** The public nginx files (`nginx-ispf.conf`, `nginx-vps-ssl.conf`, `nginx-vps-single.conf`, `nginx-vps-cluster.conf`) gzip JSON (`gzip_types application/json`, level 5, from 1024 bytes). gzip over TLS is acceptable on these routes: the body does not reflect request input next to a secret (BREACH). After editing a live server: `nginx -t && nginx -s reload`, then `curl --compressed -H 'Accept-Encoding: gzip' -I …` shows `Content-Encoding: gzip`. A host with no nginx can set `ISPF_SERVER_COMPRESSION_ENABLED=true` (`server.compression.enabled`). That property defaults to `false`; the split deploy compresses at nginx. An SSH tunnel (`ssh -N -L 18080:127.0.0.1:8080 user@host`, MCP at `http://127.0.0.1:18080/api/v1/ai/mcp`) keeps the body inside the tunnel.

## Related

- [Getting started](getting-started.md)
- [Security](security.md)
- [Device drivers](drivers.md)
- [Known limitations](known-limitations.md)
