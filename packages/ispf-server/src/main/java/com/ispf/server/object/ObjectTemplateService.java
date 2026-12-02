package com.ispf.server.object;

import com.ispf.plugin.blueprint.BlueprintDefinition;
import com.ispf.plugin.blueprint.BlueprintRegistry;
import com.ispf.plugin.blueprint.BlueprintType;
import com.ispf.plugin.blueprint.SystemIntrinsicBlueprints;
import com.ispf.server.bootstrap.LabBlueprintBootstrap;
import com.ispf.server.plugin.blueprint.BlueprintApplicationService;
import com.ispf.server.plugin.blueprint.BlueprintTenantOwnership;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Applies model templates ({@code templateId}) to objects after creation.
 */
@Service
public class ObjectTemplateService {

    private static final Map<String, List<String>> COMPANION_MODELS_BY_NAME = Map.of(
            LabBlueprintBootstrap.VIRTUAL_LAB_MODEL,
            List.of(LabBlueprintBootstrap.VIRTUAL_LAB_WAVES_SUM_MODEL),
            LabBlueprintBootstrap.VIRTUAL_UNIFIED_MODEL,
            List.of(LabBlueprintBootstrap.VIRTUAL_LAB_WAVES_SUM_MODEL)
    );

    private final BlueprintRegistry blueprintRegistry;
    private final BlueprintApplicationService blueprintApplicationService;
    private final BlueprintTenantOwnership ownership;

    public ObjectTemplateService(
            BlueprintRegistry blueprintRegistry,
            BlueprintApplicationService blueprintApplicationService,
            BlueprintTenantOwnership ownership
    ) {
        this.blueprintRegistry = blueprintRegistry;
        this.blueprintApplicationService = blueprintApplicationService;
        this.ownership = ownership != null ? ownership : BlueprintTenantOwnership.NONE;
    }

    /** Rejects a {@code templateId} the caller cannot use before anything is created. */
    public void requireUsableTemplate(String templateId) {
        if (templateId != null && !templateId.isBlank() && resolveTemplate(templateId, ownership::isVisible).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown templateId: " + templateId);
        }
    }

    /** False when {@code templateId} names no blueprint that the given tenant (null: platform) may use. */
    public boolean isTemplateVisibleTo(String templateId, String tenantId) {
        return templateId == null || templateId.isBlank()
                || resolveTemplate(templateId, model -> BlueprintTenantOwnership.isVisibleTo(model, tenantId))
                .isPresent();
    }

    @Transactional
    public void applyTemplate(String objectPath, String templateId) {
        applyTemplate(objectPath, templateId, Map.of());
    }

    @Transactional
    public void applyTemplate(String objectPath, String templateId, Map<String, String> parameters) {
        if (templateId == null || templateId.isBlank()) {
            return;
        }
        BlueprintDefinition model = resolveTemplate(templateId, ownership::isVisible)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Unknown templateId: " + templateId
                ));
        if (model.type() == BlueprintType.MIXIN
                && !SystemIntrinsicBlueprints.isIntrinsic(model)
                && !model.suitabilityExpression().isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "MIXIN blueprint '" + model.name()
                            + "' defines suitabilityExpression and is managed automatically; "
                            + "manual apply via templateId is only allowed when suitabilityExpression is blank"
            );
        }
        applyResolvedModel(objectPath, model, parameters);
        for (String companionName : COMPANION_MODELS_BY_NAME.getOrDefault(model.name(), List.of())) {
            blueprintRegistry.findByName(companionName).ifPresent(companion ->
                    applyResolvedModel(objectPath, companion, parameters)
            );
        }
    }

    private void applyResolvedModel(String objectPath, BlueprintDefinition model, Map<String, String> parameters) {
        try {
            blueprintApplicationService.applyBlueprintWithRules(
                    model,
                    objectPath,
                    parameters != null ? parameters : Map.of()
            );
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    private Optional<BlueprintDefinition> resolveTemplate(String templateId, Predicate<BlueprintDefinition> visible) {
        Optional<BlueprintDefinition> byId = blueprintRegistry.findById(templateId).filter(visible);
        if (byId.isPresent()) {
            return byId;
        }
        return blueprintRegistry.findByName(templateId).filter(visible);
    }
}
