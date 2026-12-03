package com.ispf.server.plugin.blueprint;

import tools.jackson.databind.ObjectMapper;
import com.ispf.plugin.blueprint.BlueprintDefinition;
import com.ispf.plugin.blueprint.BlueprintEngine;
import com.ispf.plugin.blueprint.BlueprintRegistry;
import com.ispf.server.plugin.blueprint.dto.BlueprintDto;
import com.ispf.server.security.AuthorPrincipalResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Service
public class BlueprintPersistenceService {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final BlueprintRegistry blueprintRegistry;
    private final BlueprintEngine blueprintEngine;
    private final ObjectProvider<AuthorPrincipalResolver> authorPrincipalResolver;

    public BlueprintPersistenceService(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            BlueprintRegistry blueprintRegistry,
            BlueprintEngine blueprintEngine,
            ObjectProvider<AuthorPrincipalResolver> authorPrincipalResolver
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.blueprintRegistry = blueprintRegistry;
        this.blueprintEngine = blueprintEngine;
        this.authorPrincipalResolver = authorPrincipalResolver;
    }

    /** Stable id for an existing row (e.g. former builtin after mes-catalog disabled). */
    public Optional<String> findIdByName(String name) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        List<String> ids = jdbcTemplate.query(
                "SELECT id FROM blueprint_definitions WHERE name = ?",
                (rs, rowNum) -> rs.getString(1),
                name
        );
        return ids.stream().findFirst();
    }

    /** True when {@code id} is a user-saved or bundle-deployed blueprint (stored with {@code builtin = false}). */
    public boolean isCustomBlueprint(String id) {
        if (id == null || id.isBlank()) {
            return true;
        }
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM blueprint_definitions WHERE id = ? AND builtin = ?",
                Integer.class,
                id,
                false
        );
        return count != null && count > 0;
    }

    /**
     * Author the server recorded when the custom blueprint {@code id} was last saved; binding rules materialized
     * from it with no caller (startup sync, platform deploys) run as this principal. Empty for built-in
     * blueprints, unknown ids, and rows saved before V104.
     */
    public Optional<String> findRulesAuthor(String id) {
        if (id == null || id.isBlank()) {
            return Optional.empty();
        }
        List<String> rows = jdbcTemplate.query(
                "SELECT rules_author FROM blueprint_definitions WHERE id = ? AND builtin = ?",
                (rs, rowNum) -> rs.getString(1),
                id,
                false
        );
        return rows.stream().filter(author -> author != null && !author.isBlank()).findFirst();
    }

    private Optional<String> storedRulesAuthorById(String id) {
        List<String> rows = jdbcTemplate.query(
                "SELECT rules_author FROM blueprint_definitions WHERE id = ?",
                (rs, rowNum) -> rs.getString(1),
                id
        );
        return rows.stream().filter(author -> author != null && !author.isBlank()).findFirst();
    }

    private Optional<String> storedRulesAuthorByName(String name) {
        List<String> rows = jdbcTemplate.query(
                "SELECT rules_author FROM blueprint_definitions WHERE name = ?",
                (rs, rowNum) -> rs.getString(1),
                name
        );
        return rows.stream().filter(author -> author != null && !author.isBlank()).findFirst();
    }

    /** Never read from the payload: the saving caller, else the stored value, else the platform owner. */
    private String rulesAuthorForWrite(boolean builtin, Optional<String> stored) {
        if (builtin) {
            return null;
        }
        AuthorPrincipalResolver resolver = authorPrincipalResolver.getIfAvailable();
        if (resolver == null) {
            return stored.orElse(null);
        }
        return resolver.ownerForWrite(stored.orElse(null));
    }

    /** Tenant a stored blueprint is restricted to, read from the database even when it is not in the registry. */
    public Optional<String> findOwnerTenantByName(String name) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        List<String> rows = jdbcTemplate.queryForList(
                "SELECT definition_json FROM blueprint_definitions WHERE name = ?", String.class, name);
        for (String json : rows) {
            try {
                BlueprintDto dto = objectMapper.readValue(json, BlueprintDto.class);
                String owner = dto.parameters() == null ? null : dto.parameters().get(BlueprintEngine.OWNER_TENANT_PARAM);
                if (owner != null && !owner.isBlank()) {
                    return Optional.of(owner.trim());
                }
            } catch (Exception ex) {
                throw new IllegalStateException("Failed to read stored blueprint " + name, ex);
            }
        }
        return Optional.empty();
    }

    public void persist(BlueprintDefinition model, boolean builtin) {
        try {
            String json = objectMapper.writeValueAsString(BlueprintDto.from(model));
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM blueprint_definitions WHERE id = ?",
                    Integer.class,
                    model.id()
            );
            if (count != null && count > 0) {
                jdbcTemplate.update("""
                        UPDATE blueprint_definitions
                        SET name = ?, definition_json = ?, builtin = ?, rules_author = ?, updated_at = ?
                        WHERE id = ?
                        """,
                        model.name(),
                        json,
                        builtin,
                        rulesAuthorForWrite(builtin, storedRulesAuthorById(model.id())),
                        Timestamp.from(Instant.now()),
                        model.id()
                );
                return;
            }
            // Name is UNIQUE — adopt an orphaned row (same name, different id) instead of failing INSERT.
            Optional<String> existingId = findIdByName(model.name());
            if (existingId.isPresent()) {
                BlueprintDefinition aligned = new BlueprintDefinition(
                        existingId.get(),
                        model.name(),
                        model.description(),
                        model.type(),
                        model.targetObjectType(),
                        model.suitabilityExpression(),
                        model.variables(),
                        model.events(),
                        model.functions(),
                        model.bindingRules(),
                        model.sqlBindings(),
                        model.alertRules(),
                        model.parameters(),
                        model.createdAt(),
                        model.updatedAt()
                );
                String alignedJson = objectMapper.writeValueAsString(BlueprintDto.from(aligned));
                jdbcTemplate.update("""
                        UPDATE blueprint_definitions
                        SET definition_json = ?, builtin = ?, rules_author = ?, updated_at = ?
                        WHERE name = ?
                        """,
                        alignedJson,
                        builtin,
                        rulesAuthorForWrite(builtin, storedRulesAuthorByName(model.name())),
                        Timestamp.from(Instant.now()),
                        model.name()
                );
                return;
            }
            jdbcTemplate.update("""
                    INSERT INTO blueprint_definitions (id, name, definition_json, builtin, rules_author, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """,
                    model.id(),
                    model.name(),
                    json,
                    builtin,
                    rulesAuthorForWrite(builtin, Optional.empty()),
                    Timestamp.from(Instant.now())
            );
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to persist model " + model.name() + ": " + ex.getMessage(), ex);
        }
    }

    public void delete(String modelId) {
        jdbcTemplate.update(
                "DELETE FROM blueprint_definitions WHERE id = ? AND builtin = ?",
                modelId,
                false
        );
    }

    public void restoreCustomBlueprints() {
        List<String> jsonRows = jdbcTemplate.queryForList(
                "SELECT definition_json FROM blueprint_definitions WHERE builtin = ?",
                String.class,
                false
        );
        for (String json : jsonRows) {
            try {
                BlueprintDto dto = objectMapper.readValue(json, BlueprintDto.class);
                if (blueprintRegistry.findByName(dto.name()).isPresent()) {
                    continue;
                }
                BlueprintDefinition model = new BlueprintDefinition(
                        dto.id(),
                        dto.name(),
                        dto.description(),
                        dto.type(),
                        dto.targetObjectType(),
                        dto.suitabilityExpression(),
                        dto.variables(),
                        dto.events(),
                        dto.functions(),
                        dto.bindings(),
                        dto.sqlBindings(),
                        dto.alertRules(),
                        dto.parameters(),
                        dto.createdAt(),
                        dto.updatedAt()
                );
                blueprintRegistry.register(model);
            } catch (Exception ex) {
                throw new IllegalStateException("Failed to restore model from persistence", ex);
            }
        }
    }
}
