# Portable zip with bundled JRE 25

> **Status:** Packaging path for single-PC / air-gapped laptops. Companion to the host-JDK [portable zip](../getting-started.md#option-a--portable-release-archive-fastest-no-database-install).

## Artifacts

| Zip | Requires host JDK? | Auth defaults |
|-----|--------------------|---------------|
| `ispf-*-portable.zip` | **Yes** — JDK 25 on `PATH` | `admin` / `admin` (local demo) |
| `ispf-*-portable-jre.zip` | **No** — jlink JRE 25 inside the zip | **No** default password — first-run setup |

The classic portable zip is unchanged. The JRE variant is a **separate** artifact built by `scripts/package-portable-jre.sh`.

## Build

Prerequisites: an `ispf-server.jar` built with `-PembedWebConsole=true`, evaluation `drivers/` (or `build/driver-packs`), and a **JDK 25** with `jlink` (`ISPF_JLINK_JAVA_HOME`, or Foojay cache under `~/.gradle/jdks`).

```bash
./scripts/package-portable-jre.sh --version 0.0.0 --jar path/to/ispf-server.jar --out-dir .
```

Output: `ispf-<version>-portable-jre.zip` containing `jre/`, `ispf-server.jar`, `start-jre.sh` / `start-jre.bat`, and the evaluation `drivers/` set when present.

**Honesty — downloads:** if this environment cannot fetch a JDK 25 tarball, set `ISPF_JLINK_JAVA_HOME` to an already-provisioned Temurin 25 (Gradle Foojay often leaves one under `~/.gradle/jdks`). jlink trees are **OS-specific** — build on Linux for Linux hosts, on Windows for Windows hosts.

## First run (hardened H2)

`start-jre.*` starts with `--spring.profiles.active=local,portable-hardened`:

1. Embedded H2 file DB under `./data` (same as classic portable).
2. `ispf.security.seed-default-users=false` — **no** `admin`/`admin`.
3. `GET /api/v1/auth/config` → `setupRequired: true` while `platform_users` is empty.
4. `POST /api/v1/auth/setup` with `{"username":"admin","password":"<at least 8 characters>"}`.
5. Sign in with that password at `http://localhost:8080`.

Deleting `data/` resets the DB and requires setup again. Do not delete `drivers/` or `jre/`.

## Verify `sim_run` (PlatformJobExecutor)

Under `local` / `portable-hardened`, `PlatformJobWorkerScheduler` discovers Spring `PlatformJobExecutor` beans. `SimRunJobExecutor` advertises job type `sim_run`.

How to verify on a single PC:

1. Complete first-run setup and obtain a Bearer token via `POST /api/v1/auth/login`.
2. Ensure a `SIM_MODEL` exists (e.g. paste `examples/nmtp-sim/sim-model.json` or deploy the NMTP bundle).
3. `POST /api/v1/sim/experiments` with `{ "modelPath": "root.platform.sim-models.<id>", "async": true, "seed": 1 }`.
4. Confirm a `platform_jobs` row with `job_type = sim_run` progresses, and `GET /api/v1/sim/runs/{runId}` leaves `QUEUED`/`RUNNING` for a terminal status.

Sync `async=false` is rejected on REST; async + job worker is the supported path.

## RED OS (РЕД ОС)

RED OS is a **stated target** for this single-PC distribution (Linux + bundled JRE, no host JDK install). **This packaging path was not tested on RED OS** in the agent/CI environment that authored these scripts. Before relying on it, run `start-jre.sh` on a RED OS host and confirm:

- the jlink binary matches the host arch/glibc expectations,
- port 8080 binds and `/api/v1/info` returns `version`,
- first-run setup and a sample `sim_run` complete.

## Related

- Getting started (classic portable): [getting-started.md](../getting-started.md)
- Sim jobs SPI: `com.ispf.server.spi.PlatformJobExecutor`
- NMTP population twins: `examples/nmtp-sim/object-tree-fleet/`
