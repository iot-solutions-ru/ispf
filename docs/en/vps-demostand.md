> **Language:** Canonical English. Russian edition: [ru/vps-demostand.md](../ru/vps-demostand.md).

# VPS demostand (example host)

> **General guide:** [demostands](demostands.md) — production, throughput, demo-idle, edge.  
> **Customer show:** [customer-demo-playbook](customer-demo-playbook.md) — 30–60 min agenda on this host type.

This page is **operational notes** for one prod example: single-node Docker behind nginx. Use as a template; replace container names and hosts with your own.

## Profile

**Demo / idle** from [demostands.md § Demo / idle](demostands.md). Use the named overlay; assembling per-tier worker env by hand is a deprecated escape hatch.

- `ISPF_CLUSTER_ENABLED=false`, unified role `all`
- `ISPF_DEPLOY_PROFILE=demo-idle`
- Overlay [`deploy/ispf-server.prod-idle.env`](../../deploy/ispf-server.prod-idle.env)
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
| Apply idle env + recreate | [`deploy/vps-apply-prod-idle-env.sh`](../../deploy/vps-apply-prod-idle-env.sh) |
| Tune drivers via API | [`deploy/vps-demostand-tune-drivers.sh`](../../deploy/vps-demostand-tune-drivers.sh) |
| Full jar+UI rollout | [`deploy/vps-single-rollout.sh`](../../deploy/vps-single-rollout.sh) |
| Thread diagnostics | [`deploy/vps-idle-thread-sample.py`](../../deploy/vps-idle-thread-sample.py) |
| Build + SCP staging | [`deploy/vps-deploy-direct.ps1`](../../deploy/vps-deploy-direct.ps1) |

**Important:** on Docker stand do not use [`apply-platform-update.sh`](../../deploy/apply-platform-update.sh) — it is for systemd. After env change — recreate container, not `docker restart`. `vps-single-rollout.sh` fixes the data-directory owner (uid `10001`, the whole tree) before it replaces the jar or removes containers, unless `ISPF_SKIP_CHOWN=1`. If Redis is already listening and `ISPF_REDIS_ENABLED` is unset, the rollout writes `true`.

Migration from multi-replica: `vps-single-rollout.sh`. Back to cluster: [cluster](cluster.md).

## Versions with hot-path fixes

| Version | Fix |
|--------|-------------|
| ≥ 0.9.100 | `AlarmShelfService` — read-only hot path |
| ≥ 0.9.101 | `ScheduleObjectService.listEnabled()` — no write in read-only tx |

See [0033-prod-idle-demostand-tuning](decisions/0033-prod-idle-demostand-tuning.md).
