> **Language:** Canonical English. Russian edition: [ru/vps-demostand.md](../ru/vps-demostand.md).

# VPS demostand (example host)

> **General guide:** [demostands](demostands.md) — production, throughput, demo-idle, edge.  
> **Customer show:** [customer-demo-playbook](customer-demo-playbook.md) — 30–60 min agenda on this host type.

This page is **operational notes** for one prod example: single-node Docker behind nginx. Use as a template; replace container names and hosts with your own.

## Profile

**Demo / idle** from [demostands.md § Demo / idle](demostands.md). Use the named overlay; assembling per-tier worker env by hand is a deprecated escape hatch.

- `ISPF_CLUSTER_ENABLED=false`, unified role `all`
- `ISPF_DEPLOY_PROFILE=demo-idle`
- Site environment file `/opt/ispf/ispf-server.env` using the [demo-idle profile](decisions/0033-prod-idle-demostand-tuning.md).
- 2 RUNNING drivers (others STOPPED): SNMP `TELEMETRY_ONLY`, one virtual `FULL` for demo automation
- Confirm: operator `GET /api/v1/platform/effective-config` → `profile.deployProfile` and `resolvedPools`

## Typical topology (single-node Docker)

```text
Internet → nginx :8080
              └→ ISPF JVM :8081 (host network, uid 10001)
              PostgreSQL (+ Redis only for a cluster and a shared ACL cache)
```

Compose: [`deploy/docker-compose.vps-single.yml`](../../deploy/docker-compose.vps-single.yml). The data directory must be writable by uid `10001` (`sudo chown -R 10001:10001 /opt/ispf/data`, including `ui-packs` and `drivers`). A restart loop with `AccessDeniedException` or `Permission denied` on `/opt/ispf/data` means that directory is not writable by uid `10001`. See [Release upgrade](release-upgrade.md#container-uid-10001).

## Operations

| Action | Script |
|----------|--------|
| Apply the profile | Recreate the service using the [Compose file](../../deploy/docker-compose.vps-single.yml) |
| Tune polling | [Driver configuration](drivers.md) |
| Full jar+UI rollout | [`deploy/vps-single-rollout.sh`](../../deploy/vps-single-rollout.sh) |
| Diagnose thread load | [Platform metrics](observability.md) |
| Prepare the release | [Build and deployment](deployment.md) |

**Important:** on Docker stand do not use [`apply-platform-update.sh`](../../deploy/apply-platform-update.sh) — it is for systemd. After env change — recreate container, not `docker restart`. `vps-single-rollout.sh` fixes the data-directory owner (uid `10001`, the whole tree) before it replaces the jar or removes containers, unless `ISPF_SKIP_CHOWN=1`. If Redis is already listening and `ISPF_REDIS_ENABLED` is unset, the rollout writes `true`.

Migration from multi-replica: `vps-single-rollout.sh`. Back to cluster: [cluster](cluster.md).

## Versions with hot-path fixes

| Version | Fix |
|--------|-------------|
| ≥ 0.9.100 | `AlarmShelfService` — read-only hot path |
| ≥ 0.9.101 | `ScheduleObjectService.listEnabled()` — no write in read-only tx |

See [0033-prod-idle-demostand-tuning](decisions/0033-prod-idle-demostand-tuning.md).
