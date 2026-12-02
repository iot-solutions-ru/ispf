package com.ispf.server.platform.analytics.engine;

import com.ispf.analytics.engine.AnalyticsDagBuilder;
import com.ispf.analytics.engine.AnalyticsTagDefinition;
import com.ispf.analytics.engine.HistorianTagPaths;
import com.ispf.core.binding.BindingRulesConstants;
import com.ispf.core.object.ObjectNotFoundException;
import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.config.AnalyticsProperties;
import com.ispf.server.object.BindingRulesService;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.platform.analytics.catalog.AnalyticsTagCatalogEntry;
import com.ispf.server.platform.analytics.catalog.AnalyticsTagLineageService;
import com.ispf.server.platform.analytics.catalog.AnalyticsTagMetadataService;
import com.ispf.server.platform.analytics.catalog.HistorianRuleMetaService;
import com.ispf.server.platform.analytics.pack.AnalyticsExtensionRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Loads analytics tag definitions from historian binding rules (ADR-0041).
 */
@Service
public class AnalyticsTagCatalogService {

    private static final Logger log = LoggerFactory.getLogger(AnalyticsTagCatalogService.class);

    private final ObjectManager objectManager;
    private final BindingRulesService bindingRulesService;
    private final AnalyticsProperties analyticsProperties;
    private final AnalyticsTagLineageService lineageService;
    private final AnalyticsScheduleRegistry scheduleRegistry;
    private final HistorianRuleMetaService historianRuleMetaService;
    private final AnalyticsExtensionRegistry extensionRegistry;
    private final JdbcTemplate jdbcTemplate;

    private final Object catalogLock = new Object();
    private volatile List<AnalyticsTagDefinition> cachedAllTags = List.of();
    private volatile List<CatalogSkip> lastCatalogSkips = List.of();
    private volatile boolean catalogCacheLoaded;

    /** Object whose historian rules were not compiled into the catalog. */
    public record CatalogSkip(String objectPath, String error) {
    }

    public AnalyticsTagCatalogService(
            ObjectManager objectManager,
            BindingRulesService bindingRulesService,
            AnalyticsProperties analyticsProperties,
            AnalyticsTagLineageService lineageService,
            AnalyticsScheduleRegistry scheduleRegistry,
            HistorianRuleMetaService historianRuleMetaService,
            AnalyticsExtensionRegistry extensionRegistry,
            JdbcTemplate jdbcTemplate
    ) {
        this.objectManager = objectManager;
        this.bindingRulesService = bindingRulesService;
        this.analyticsProperties = analyticsProperties;
        this.lineageService = lineageService;
        this.scheduleRegistry = scheduleRegistry;
        this.historianRuleMetaService = historianRuleMetaService;
        this.extensionRegistry = extensionRegistry;
        this.jdbcTemplate = jdbcTemplate;
    }

    /** Drops compiled catalog snapshot after binding-rule or historian config changes. */
    public void invalidateCatalog() {
        synchronized (catalogLock) {
            catalogCacheLoaded = false;
            cachedAllTags = List.of();
            lastCatalogSkips = List.of();
        }
    }

    public List<CatalogSkip> lastCatalogSkips() {
        return lastCatalogSkips;
    }

    @Transactional(readOnly = true)
    public List<AnalyticsTagDefinition> listEnabledTags() {
        return listAllTagDefinitions().stream().filter(AnalyticsTagDefinition::enabled).toList();
    }

    @Transactional(readOnly = true)
    public List<AnalyticsTagDefinition> listAllTagDefinitions() {
        // ObjectManager tree is loaded asynchronously relative to JDBC; scanning @bindingRules
        // before markInitialized() floods WARN with ObjectNotFound for paths that exist in DB.
        if (!objectManager.isInitialized()) {
            return List.of();
        }
        List<AnalyticsTagDefinition> all;
        if (catalogCacheLoaded && !cachedAllTags.isEmpty()) {
            all = cachedAllTags;
        } else {
            synchronized (catalogLock) {
                if (catalogCacheLoaded && !cachedAllTags.isEmpty()) {
                    all = cachedAllTags;
                } else if (!objectManager.isInitialized()) {
                    return List.of();
                } else {
                    List<AnalyticsTagDefinition> built = List.copyOf(
                            ObjectTreeTenantContext.callUnscoped(this::buildAllTagDefinitions));
                    // Never permanently cache an empty catalog — boot/deploy races can see no @bindingRules yet.
                    if (!built.isEmpty()) {
                        cachedAllTags = built;
                        catalogCacheLoaded = true;
                    } else {
                        cachedAllTags = List.of();
                        catalogCacheLoaded = false;
                    }
                    all = built;
                }
            }
        }
        ObjectTreeTenantContext.Scope scope = ObjectTreeTenantContext.current();
        if (scope.isUnscoped()) {
            return all;
        }
        return all.stream()
                .filter(tag -> ObjectTreeTenantContext.isCanonicalVisible(tag.objectPath(), scope))
                .toList();
    }

    private List<AnalyticsTagDefinition> buildAllTagDefinitions() {
        List<AnalyticsTagDefinition> tags = new ArrayList<>();
        List<CatalogSkip> skips = new ArrayList<>();
        Set<String> extensionIds = extensionHelperIds();
        for (String objectPath : objectPathsWithBindingRules()) {
            try {
                tags.addAll(listTagDefinitionsForObject(objectPath, extensionIds));
            } catch (RuntimeException ex) {
                // Orphan @bindingRules rows or mid-deploy tree gaps must not wipe the whole catalog.
                String error = ex.getMessage();
                if (error == null || error.isBlank()) {
                    error = ex.getClass().getSimpleName();
                }
                skips.add(new CatalogSkip(objectPath, error));
                log.error("Historian catalog failed for {}: {}", objectPath, error);
            }
        }
        lastCatalogSkips = List.copyOf(skips);
        return tags;
    }

    private List<String> objectPathsWithBindingRules() {
        return jdbcTemplate.queryForList(
                """
                        SELECT DISTINCT v.object_path
                        FROM object_variables v
                        INNER JOIN object_nodes n ON n.path = v.object_path
                        WHERE v.name = ?
                        """,
                String.class,
                BindingRulesConstants.RULES_VARIABLE
        );
    }

    @Transactional(readOnly = true)
    public List<AnalyticsTagDefinition> listTagDefinitionsForObject(String objectPath) {
        String effectivePath = objectPath;
        if (!ObjectTreeTenantContext.current().isUnscoped()) {
            effectivePath = objectManager.tree().requireVisiblePath(objectPath);
        }
        return listTagDefinitionsForObject(effectivePath, extensionHelperIds());
    }

    private List<AnalyticsTagDefinition> listTagDefinitionsForObject(
            String objectPath,
            Set<String> extensionIds
    ) {
        return HistorianBindingRuleCompiler.compileAll(
                objectPath,
                bindingRulesService.listRules(objectPath),
                analyticsProperties,
                extensionIds
        );
    }

    private Set<String> extensionHelperIds() {
        return extensionRegistry.registeredFunctions().stream()
                .map(AnalyticsExtensionRegistry.RegisteredAnalyticsFunction::helperId)
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Count history-enabled object variables under {@code pathPrefix} (exact path or descendants).
     * Used by Enterprise L catalog gate — distinct from analytics binding-rule tags
     * ({@link #listCatalogEntries}).
     */
    @Transactional(readOnly = true)
    public long countHistoryEnabledVariables(String pathPrefix) {
        ObjectTreeTenantContext.Scope scope = ObjectTreeTenantContext.current();
        if (pathPrefix == null || pathPrefix.isBlank()) {
            if (scope.isTenant()) {
                String tenantPrefix = ObjectTreeTenantContext.TENANT_NAMESPACE_PREFIX + scope.tenantId() + ".";
                Long count = jdbcTemplate.queryForObject(
                        """
                                SELECT COUNT(*) FROM object_variables
                                WHERE history_enabled = true
                                  AND object_path LIKE ? ESCAPE '!'
                                """,
                        Long.class,
                        escapeLike(tenantPrefix) + "%"
                );
                return count == null ? 0L : count;
            }
            if (scope.isGlobalPlatform()) {
                Long count = jdbcTemplate.queryForObject(
                        """
                                SELECT COUNT(*) FROM object_variables
                                WHERE history_enabled = true
                                  AND object_path NOT LIKE 'root.tenant.%'
                                """,
                        Long.class
                );
                return count == null ? 0L : count;
            }
            Long all = jdbcTemplate.queryForObject(
                    """
                            SELECT COUNT(*) FROM object_variables
                            WHERE history_enabled = true
                            """,
                    Long.class
            );
            return all == null ? 0L : all;
        }
        String effectivePrefix = pathPrefix;
        if (!scope.isUnscoped()) {
            if (!ObjectTreeTenantContext.isValidPrefix(pathPrefix)) {
                return 0L;
            }
            effectivePrefix = ObjectTreeTenantContext.canonicalizePrefix(pathPrefix, scope);
            if (!ObjectTreeTenantContext.isCanonicalVisible(effectivePrefix, scope)) {
                return 0L;
            }
        }
        Long count = jdbcTemplate.queryForObject(
                """
                        SELECT COUNT(*) FROM object_variables
                        WHERE history_enabled = true
                          AND (object_path = ? OR object_path LIKE ? ESCAPE '!')
                        """,
                Long.class,
                effectivePrefix,
                escapeLike(effectivePrefix) + ".%"
        );
        return count == null ? 0L : count;
    }

    private static String escapeLike(String value) {
        return value.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    @Transactional(readOnly = true)
    public List<AnalyticsTagCatalogEntry> listCatalogEntries(String pathPrefix) {
        List<AnalyticsTagDefinition> definitions = listAllTagDefinitions();
        String effectivePrefix = pathPrefix;
        if (pathPrefix != null && !pathPrefix.isBlank() && !ObjectTreeTenantContext.current().isUnscoped()) {
            if (!ObjectTreeTenantContext.isValidPrefix(pathPrefix)) {
                return List.of();
            }
            effectivePrefix = ObjectTreeTenantContext.canonicalizePrefix(pathPrefix);
        }
        String prefixFilter = effectivePrefix;
        return definitions.stream()
                .filter(definition -> prefixFilter == null || prefixFilter.isBlank()
                        || definition.objectPath().startsWith(prefixFilter))
                .map(definition -> {
                    try {
                        return toCatalogEntry(definition, definitions);
                    } catch (ObjectNotFoundException ex) {
                        return null;
                    }
                })
                .filter(entry -> entry != null)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<AnalyticsTagCatalogEntry> listCatalogEntriesForObject(String objectPath) {
        List<AnalyticsTagDefinition> definitions = listAllTagDefinitions();
        return listTagDefinitionsForObject(objectPath).stream()
                .map(definition -> toCatalogEntry(definition, definitions))
                .toList();
    }

    @Transactional(readOnly = true)
    public Optional<AnalyticsTagCatalogEntry> findCatalogEntry(String tagPath) {
        if (tagPath == null || tagPath.isBlank()) {
            return Optional.empty();
        }
        if (HistorianTagPaths.isComposite(tagPath)) {
            return findCatalogEntryByTagPath(tagPath);
        }
        return listCatalogEntriesForObject(tagPath).stream().findFirst();
    }

    @Transactional(readOnly = true)
    public Optional<AnalyticsTagCatalogEntry> findCatalogEntryByTagPath(String tagPath) {
        String objectPath = HistorianTagPaths.objectPath(tagPath);
        String ruleId = HistorianTagPaths.ruleId(tagPath);
        String resolvedObjectPath = ObjectTreeTenantContext.current().isUnscoped()
                ? objectPath
                : objectManager.tree().requireVisiblePath(objectPath);
        String expectedTagPath = resolvedObjectPath.equals(objectPath)
                ? tagPath
                : HistorianTagPaths.encode(resolvedObjectPath, ruleId);
        return listTagDefinitionsForObject(resolvedObjectPath).stream()
                .filter(definition -> definition.tagPath().equals(expectedTagPath)
                        || definition.ruleId().equals(ruleId))
                .findFirst()
                .map(definition -> toCatalogEntry(definition, listAllTagDefinitions()));
    }

    @Transactional(readOnly = true)
    public AnalyticsTagCatalogEntry getCatalogEntry(String tagPath) {
        return findCatalogEntry(tagPath).orElseThrow(() ->
                new IllegalArgumentException("Historian computation not found: " + tagPath));
    }

    @Transactional(readOnly = true)
    public Optional<AnalyticsTagDefinition> findTagDefinition(String tagPath) {
        if (tagPath == null || tagPath.isBlank()) {
            return Optional.empty();
        }
        if (HistorianTagPaths.isComposite(tagPath)) {
            String objectPath = HistorianTagPaths.objectPath(tagPath);
            String ruleId = HistorianTagPaths.ruleId(tagPath);
            Optional<String> visible = ObjectTreeTenantContext.current().isUnscoped()
                    ? Optional.of(objectPath)
                    : objectManager.tree().resolveVisiblePath(objectPath);
            if (visible.isEmpty()) {
                return Optional.empty();
            }
            String resolvedObjectPath = visible.get();
            String expectedTagPath = resolvedObjectPath.equals(objectPath)
                    ? tagPath
                    : HistorianTagPaths.encode(resolvedObjectPath, ruleId);
            return listTagDefinitionsForObject(resolvedObjectPath, extensionHelperIds()).stream()
                    .filter(definition -> definition.tagPath().equals(expectedTagPath)
                            || definition.ruleId().equals(ruleId))
                    .findFirst();
        }
        Optional<String> visible = ObjectTreeTenantContext.current().isUnscoped()
                ? Optional.of(tagPath)
                : objectManager.tree().resolveVisiblePath(tagPath);
        return visible.flatMap(path -> listTagDefinitionsForObject(path, extensionHelperIds()).stream().findFirst());
    }

    @Transactional(readOnly = true)
    public List<AnalyticsTagDefinition> tagsAffectedBySource(String objectPath, String variableName) {
        String canonicalSourcePath = ObjectTreeTenantContext.canonicalizeInputPath(objectPath);
        return listEnabledTags().stream()
                .filter(AnalyticsTagDefinition::onChangeEnabled)
                .filter(tag -> tag.sources().stream().anyMatch(source ->
                        source.path().equals(canonicalSourcePath) && source.variable().equals(variableName)))
                .toList();
    }

    private AnalyticsTagCatalogEntry toCatalogEntry(
            AnalyticsTagDefinition definition,
            List<AnalyticsTagDefinition> definitions
    ) {
        PlatformObject node = objectManager.require(definition.objectPath());
        String expression = definition.expressionOrEmpty();
        if (expression.isBlank() && !definition.isCelHelper()) {
            expression = AnalyticsTagMetadataService.buildExpression(
                    definition.helper(),
                    definition.sources(),
                    definition.windowBucket()
            );
        }
        HistorianRuleMetaService.RuleMeta meta = historianRuleMetaService.readRuleMeta(node, definition.ruleId());
        String quality = resolveCatalogQuality(definition, definitions, meta.quality());
        String displayName = node.displayName();
        if (!definition.ruleId().isBlank()) {
            displayName = displayName + " / " + definition.ruleId();
        }
        return new AnalyticsTagCatalogEntry(
                definition.tagPath(),
                displayName,
                definition.helper(),
                expression,
                definition.outputVariable(),
                definition.sources(),
                AnalyticsTagMetadataService.upstreamTagPathsFromSources(definitions, definition.sources()),
                lineageService.downstreamTagPaths(definitions, definition.tagPath()),
                definition.windowBucket(),
                definition.rollupBuckets(),
                definition.periodicMs(),
                definition.enabled(),
                quality,
                meta.lastEvalStatus(),
                meta.lastEvalAt(),
                scheduleRegistry.lastTickAt(definition.tagPath()),
                lineageService.lineageForTag(definitions, definition.tagPath())
        );
    }

    private static String resolveCatalogQuality(
            AnalyticsTagDefinition definition,
            List<AnalyticsTagDefinition> definitions,
            String storedQuality
    ) {
        if (!definition.enabled()) {
            return HistorianRuleMetaService.QUALITY_DISABLED;
        }
        String quality = storedQuality != null && !storedQuality.isBlank()
                ? storedQuality
                : HistorianRuleMetaService.QUALITY_OK;
        if (definitions.isEmpty()) {
            return quality;
        }
        AnalyticsDagBuilder.AnalyticsTagAdjacency adjacency = AnalyticsDagBuilder.adjacency(definitions);
        if (hasBadUpstream(definition.tagPath(), definitions, adjacency, new HashSet<>())) {
            return HistorianRuleMetaService.QUALITY_UNCERTAIN;
        }
        return quality;
    }

    /** Transitively treat disabled / error ancestors as uncertain for catalog display. */
    private static boolean hasBadUpstream(
            String tagPath,
            List<AnalyticsTagDefinition> definitions,
            AnalyticsDagBuilder.AnalyticsTagAdjacency adjacency,
            Set<String> visiting
    ) {
        if (!visiting.add(tagPath)) {
            return false;
        }
        for (String upstream : adjacency.upstreamByTag().getOrDefault(tagPath, Set.of())) {
            Optional<AnalyticsTagDefinition> upstreamTag = definitions.stream()
                    .filter(tag -> tag.tagPath().equals(upstream))
                    .findFirst();
            if (upstreamTag.isEmpty()) {
                continue;
            }
            if (!upstreamTag.get().enabled()) {
                return true;
            }
            if (hasBadUpstream(upstream, definitions, adjacency, visiting)) {
                return true;
            }
        }
        return false;
    }
}
