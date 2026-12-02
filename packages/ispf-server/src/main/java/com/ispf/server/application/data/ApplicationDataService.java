package com.ispf.server.application.data;

import com.ispf.server.application.budget.ApplicationExecutionBudgets;
import com.ispf.server.application.tree.ApplicationObjectTreeService;
import com.ispf.server.datasource.DataSourceObjectService;
import com.ispf.server.migration.MigrationLedger;
import com.ispf.server.tenant.TenantLocalDataAccessGuard;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
public class ApplicationDataService {

    private final ApplicationDataStore store;
    private final ApplicationSqlSandbox sqlSandbox;
    private final ApplicationObjectTreeService objectTreeService;
    private final DataSourceObjectService dataSourceObjectService;
    private final TenantLocalDataAccessGuard tenantLocalDataAccessGuard;

    public ApplicationDataService(
            ApplicationDataStore store,
            ApplicationSqlSandbox sqlSandbox,
            ApplicationObjectTreeService objectTreeService,
            DataSourceObjectService dataSourceObjectService,
            TenantLocalDataAccessGuard tenantLocalDataAccessGuard
    ) {
        this.store = store;
        this.sqlSandbox = sqlSandbox;
        this.objectTreeService = objectTreeService;
        this.dataSourceObjectService = dataSourceObjectService;
        this.tenantLocalDataAccessGuard = tenantLocalDataAccessGuard;
    }

    public Map<String, Object> register(String appId, String displayName, String tablePrefix, String schemaName) {
        // Application schemas live on the platform database, which tenant callers may not use.
        requirePlatformCaller();
        ApplicationSchemaSupport.requireValidAppId(appId);
        if (schemaName != null && !schemaName.isBlank()) {
            String requested = schemaName.trim();
            sqlSandbox.requireUsableSchemaName(requested);
            boolean registeredName = store.findApp(appId)
                    .map(app -> requested.equalsIgnoreCase(String.valueOf(app.get("schema_name"))))
                    .orElse(false);
            if (!registeredName) {
                // A name that is about to be created must fit the PostgreSQL limit; one already in use stays.
                ApplicationSchemaSupport.requireSimpleIdentifier(requested);
            }
        }
        store.registerApp(appId, displayName, tablePrefix, schemaName);
        Map<String, Object> app = store.findApp(appId).orElseThrow();
        String resolvedSchema = String.valueOf(app.get("schema_name"));
        // ADR-0078: MSSQL has no session schema switch — register the app + DATA_SOURCE node,
        // but do not CREATE/USE an isolated SQL schema on ISPF_DB.
        sqlSandbox.prepareSchema(resolvedSchema);
        dataSourceObjectService.ensureDataSource(
                appId,
                displayName != null && !displayName.isBlank() ? displayName : appId,
                resolvedSchema,
                "Application schema " + resolvedSchema
        );
        objectTreeService.syncApplication(appId);
        return Map.of(
                "appId", appId,
                "displayName", displayName,
                "tablePrefix", app.get("table_prefix") != null ? app.get("table_prefix") : "",
                "schemaName", resolvedSchema,
                "dataSourcePath", dataSourceObjectService.pathForNodeName(appId)
        );
    }

    @Transactional
    public Map<String, Object> migrate(String appId, String version, List<MigrationScript> scripts) {
        requirePlatformCaller();
        Map<String, Object> app = ensureApp(appId);
        String schemaName = String.valueOf(app.get("schema_name"));
        String tablePrefix = app.get("table_prefix") != null ? String.valueOf(app.get("table_prefix")) : "";
        sqlSandbox.prepareSchema(schemaName);

        List<String> applied = new ArrayList<>();
        List<String> skipped = new ArrayList<>();

        for (MigrationScript script : scripts) {
            String stored = store.appliedMigrationChecksum(appId, script.id());
            MigrationLedger.requireUnchanged(script.id(), stored, script.sql());
            if (stored != null) {
                skipped.add(script.id());
                continue;
            }
            ApplicationSchemaSupport.validateMigrationSql(script.sql(), tablePrefix);
            executeStatements(schemaName, script.sql());
            store.recordMigration(appId, version, script.id(), script.sql());
            applied.add(script.id());
        }

        objectTreeService.syncApplication(appId);

        return Map.of(
                "appId", appId,
                "version", version,
                "applied", applied,
                "skipped", skipped
        );
    }

    @Transactional
    public Map<String, Object> seed(String appId, String profile) {
        requirePlatformCaller();
        Map<String, Object> app = ensureApp(appId);
        String schemaName = String.valueOf(app.get("schema_name"));
        sqlSandbox.prepareSchema(schemaName);

        List<SeedScript> seeds = ApplicationSeedProfiles.scripts(profile);
        List<String> applied = new ArrayList<>();
        List<String> skipped = new ArrayList<>();

        for (SeedScript seed : seeds) {
            if (store.isSeedApplied(appId, profile, seed.id())) {
                skipped.add(seed.id());
                continue;
            }
            executeStatements(schemaName, seed.sql());
            store.recordSeed(appId, profile, seed.id());
            applied.add(seed.id());
        }

        return Map.of(
                "appId", appId,
                "profile", profile,
                "applied", applied,
                "skipped", skipped
        );
    }

    @Transactional
    public void applyManifestSeeds(String appId, String profile, List<SeedScript> scripts) {
        requirePlatformCaller();
        Map<String, Object> app = ensureApp(appId);
        String schemaName = String.valueOf(app.get("schema_name"));
        sqlSandbox.prepareSchema(schemaName);
        for (SeedScript seed : scripts) {
            if (store.isSeedApplied(appId, profile, seed.id())) {
                continue;
            }
            executeStatements(schemaName, seed.sql());
            store.recordSeed(appId, profile, seed.id());
        }
    }

    public Map<String, Object> status(String appId) {
        Map<String, Object> app = ensureApp(appId);
        List<Map<String, Object>> migrations = store.listMigrations(appId);
        String currentVersion = migrations.isEmpty()
                ? ""
                : String.valueOf(migrations.get(migrations.size() - 1).get("version"));
        return Map.of(
                "appId", appId,
                "schemaName", app.get("schema_name"),
                "currentVersion", currentVersion,
                "applied", migrations
        );
    }

    public void requireApp(String appId) {
        ensureApp(appId);
    }

    private void executeStatements(String schemaName, String sql) {
        ApplicationExecutionBudgets.exempt(() -> sqlSandbox.run(schemaName, jdbc -> {
            for (String statement : splitStatements(sql)) {
                if (!statement.isBlank()) {
                    jdbc.execute(statement);
                }
            }
        }));
    }

    /** Applications are platform-managed: a tenant caller gets 403 before anything is read or written. */
    public void requirePlatformAccount() {
        if (tenantLocalDataAccessGuard != null && tenantLocalDataAccessGuard.isTenantCaller()) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Applications are managed by platform accounts; tenant accounts cannot deploy them"
            );
        }
    }

    private void requirePlatformCaller() {
        if (tenantLocalDataAccessGuard != null) {
            tenantLocalDataAccessGuard.requireExternalDataAccess();
        }
    }

    private Map<String, Object> ensureApp(String appId) {
        return store.requireApp(appId);
    }

    private static List<String> splitStatements(String sql) {
        return com.ispf.server.migration.SqlStatementSplitter.split(sql);
    }

    public record MigrationScript(String id, String sql) {
    }

    public record SeedScript(String id, String sql) {
    }
}
