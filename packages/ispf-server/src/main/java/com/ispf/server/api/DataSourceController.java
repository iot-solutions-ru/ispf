package com.ispf.server.api;

import com.ispf.server.datasource.ConnectionTestResult;
import com.ispf.server.datasource.DataSourceConnectionResolver;
import com.ispf.server.datasource.DataSourceMetadataService;
import com.ispf.server.datasource.DataSourceObjectService;
import com.ispf.server.datasource.DataSourcePathResolver;
import com.ispf.server.datasource.DataSourceQueryResult;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.tenant.TenantLocalDataAccessGuard;
import com.ispf.server.tenant.TenantScopeService;
import com.ispf.server.tenant.TenantVirtualRootService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@RestController
@RequestMapping("/api/v1/data-sources")
public class DataSourceController {

    private final DataSourceObjectService dataSourceObjectService;
    private final DataSourceMetadataService dataSourceMetadataService;
    private final TenantScopeService tenantScopeService;
    private final TenantLocalDataAccessGuard tenantLocalDataAccessGuard;
    private final TenantVirtualRootService tenantVirtualRootService;
    private final ObjectAccessService objectAccessService;

    public DataSourceController(
            DataSourceObjectService dataSourceObjectService,
            DataSourceMetadataService dataSourceMetadataService,
            TenantScopeService tenantScopeService,
            TenantLocalDataAccessGuard tenantLocalDataAccessGuard,
            TenantVirtualRootService tenantVirtualRootService,
            ObjectAccessService objectAccessService
    ) {
        this.dataSourceObjectService = dataSourceObjectService;
        this.dataSourceMetadataService = dataSourceMetadataService;
        this.tenantScopeService = tenantScopeService;
        this.tenantLocalDataAccessGuard = tenantLocalDataAccessGuard;
        this.tenantVirtualRootService = tenantVirtualRootService;
        this.objectAccessService = objectAccessService;
    }

    @GetMapping("/by-path")
    public DataSourceObjectService.DataSourceView get(@RequestParam String path, Authentication authentication) {
        String canonical = requirePathRead(path, authentication);
        return dataSourceObjectService.getByPath(canonical);
    }

    @PostMapping
    public DataSourceObjectService.DataSourceView create(
            @RequestBody CreateDataSourceRequest request,
            Authentication authentication
    ) {
        String parent = tenantVirtualRootService.dataSourcesRoot(authentication);
        objectAccessService.requireWrite(parent, authentication);
        String path = parent + "." + DataSourcePathResolver.sanitizeNodeName(request.name());
        requirePathAccess(path, authentication);
        String mode = DataSourceObjectService.canonicalConnectionMode(request.connectionMode());
        if (mode == null) {
            mode = DataSourceConnectionResolver.MODE_INTERNAL;
        }
        tenantLocalDataAccessGuard.requireExternalConnectionMode(mode, authentication);
        if (DataSourceConnectionResolver.MODE_EXTERNAL.equals(mode)) {
            tenantLocalDataAccessGuard.requireAllowedJdbcUrl(request.jdbcUrl(), authentication);
        }
        return dataSourceObjectService.create(request.toWriteRequest());
    }

    @PutMapping("/by-path")
    public DataSourceObjectService.DataSourceView update(
            @RequestParam String path,
            @RequestBody UpdateDataSourceRequest request,
            Authentication authentication
    ) {
        String canonical = requirePathWrite(path, authentication);
        String mode = DataSourceObjectService.canonicalConnectionMode(request.connectionMode());
        if (mode != null) {
            tenantLocalDataAccessGuard.requireExternalConnectionMode(mode, authentication);
        }
        if (request.jdbcUrl() != null && !request.jdbcUrl().isBlank()) {
            tenantLocalDataAccessGuard.requireAllowedJdbcUrl(request.jdbcUrl(), authentication);
        }
        return dataSourceObjectService.update(canonical, request.toWriteRequest());
    }

    @PostMapping("/by-path/test-connection")
    public Map<String, Object> testConnection(
            @RequestParam String path,
            @RequestBody(required = false) TestConnectionRequest request,
            Authentication authentication
    ) {
        String canonical = requirePathRead(path, authentication);
        tenantLocalDataAccessGuard.requireAllowedDataSourcePath(canonical, authentication);
        if (request != null && request.jdbcUrl() != null && !request.jdbcUrl().isBlank()) {
            tenantLocalDataAccessGuard.requireAllowedJdbcUrl(request.jdbcUrl(), authentication);
        }
        DataSourceConnectionResolver.ExternalConfigProbe probe = request != null
                ? request.toProbe()
                : null;
        ConnectionTestResult result = dataSourceObjectService.testConnection(canonical, probe);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("path", Objects.requireNonNullElse(
                tenantVirtualRootService.toVirtual(canonical, authentication),
                path
        ));
        body.put("connected", result.connected());
        if (result.message() != null) {
            body.put("message", result.message());
        }
        return body;
    }

    @PostMapping("/by-path/execute-query")
    public DataSourceQueryResult executeQuery(
            @RequestParam String path,
            @RequestBody ExecuteQueryRequest request,
            Authentication authentication
    ) {
        String canonical = requirePathWrite(path, authentication);
        tenantLocalDataAccessGuard.requireAllowedDataSourcePath(canonical, authentication);
        return dataSourceObjectService.executeQuery(
                canonical,
                request.query(),
                request.params(),
                request.maxRows()
        );
    }

    @GetMapping("/by-path/metadata")
    public DataSourceMetadataService.DataSourceCatalog metadata(
            @RequestParam String path,
            Authentication authentication
    ) {
        String canonical = requirePathRead(path, authentication);
        tenantLocalDataAccessGuard.requireAllowedDataSourcePath(canonical, authentication);
        return dataSourceMetadataService.catalog(canonical);
    }

    @GetMapping("/by-path/metadata/columns")
    public List<DataSourceMetadataService.ColumnView> columns(
            @RequestParam String path,
            @RequestParam(required = false) String catalog,
            @RequestParam(required = false) String schema,
            @RequestParam String table,
            Authentication authentication
    ) {
        String canonical = requirePathRead(path, authentication);
        tenantLocalDataAccessGuard.requireAllowedDataSourcePath(canonical, authentication);
        return dataSourceMetadataService.columns(canonical, catalog, schema, table);
    }

    @PostMapping("/by-path/ddl/create-table")
    public DataSourceMetadataService.CreatedTable createTable(
            @RequestParam String path,
            @Valid @RequestBody CreateTableRequest request,
            Authentication authentication
    ) {
        String canonical = requirePathWrite(path, authentication);
        tenantLocalDataAccessGuard.requireAllowedDataSourcePath(canonical, authentication);
        return dataSourceMetadataService.createTable(canonical, request.table(), request.columns());
    }

    private String requirePathRead(String path, Authentication authentication) {
        String canonical = requirePathAccess(path, authentication);
        objectAccessService.requireRead(canonical, authentication);
        return canonical;
    }

    private String requirePathWrite(String path, Authentication authentication) {
        String canonical = requirePathAccess(path, authentication);
        objectAccessService.requireWrite(canonical, authentication);
        return canonical;
    }

    private String requirePathAccess(String path, Authentication authentication) {
        String canonical = tenantVirtualRootService.toCanonical(path, authentication);
        tenantScopeService.requirePathInScope(canonical, authentication);
        return canonical;
    }

    public record CreateTableRequest(
            @NotBlank String table,
            @NotEmpty List<DataSourceMetadataService.ColumnSpec> columns
    ) {
    }

    public record ExecuteQueryRequest(
            @NotBlank String query,
            List<Object> params,
            Integer maxRows
    ) {
    }

    public record TestConnectionRequest(
            String jdbcUrl,
            String jdbcDriverClass,
            String jdbcUsername,
            String jdbcPassword,
            Integer poolSize
    ) {
        DataSourceConnectionResolver.ExternalConfigProbe toProbe() {
            return new DataSourceConnectionResolver.ExternalConfigProbe(
                    jdbcUrl, jdbcDriverClass, jdbcUsername, jdbcPassword, poolSize
            );
        }
    }

    public record CreateDataSourceRequest(
            @NotBlank String name,
            String displayName,
            String connectionMode,
            String schemaName,
            String jdbcUrl,
            String jdbcDriverClass,
            String jdbcUsername,
            String jdbcPassword,
            Integer poolSize,
            String description
    ) {
        DataSourceObjectService.DataSourceWriteRequest toWriteRequest() {
            return new DataSourceObjectService.DataSourceWriteRequest(
                    name, displayName, connectionMode, schemaName,
                    jdbcUrl, jdbcDriverClass, jdbcUsername, jdbcPassword, poolSize, description
            );
        }
    }

    public record UpdateDataSourceRequest(
            String displayName,
            String connectionMode,
            String schemaName,
            String jdbcUrl,
            String jdbcDriverClass,
            String jdbcUsername,
            String jdbcPassword,
            Integer poolSize,
            String description
    ) {
        DataSourceObjectService.DataSourceWriteRequest toWriteRequest() {
            return new DataSourceObjectService.DataSourceWriteRequest(
                    null, displayName, connectionMode, schemaName,
                    jdbcUrl, jdbcDriverClass, jdbcUsername, jdbcPassword, poolSize, description
            );
        }
    }
}
