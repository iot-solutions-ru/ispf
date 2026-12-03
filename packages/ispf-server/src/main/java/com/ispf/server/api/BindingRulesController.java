package com.ispf.server.api;

import com.ispf.core.binding.BindingRule;
import com.ispf.expression.BindingExpressionValidator;
import com.ispf.expression.ExpressionException;
import com.ispf.server.api.support.ObjectCollaborationSupport;
import com.ispf.server.expression.ExpressionFormalVerificationService;
import com.ispf.server.function.FunctionInvocationScope;
import com.ispf.server.object.BindingDependencyIndex;
import com.ispf.server.object.BindingRuleEngine;
import com.ispf.server.object.BindingRulesService;
import com.ispf.server.object.ObjectEditLeaseService;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.tenant.TenantScopeService;
import com.ispf.server.tenant.TenantVirtualRootService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
@RequestMapping("/api/v1/objects")
public class BindingRulesController {

    private final ObjectManager objectManager;
    private final ObjectAccessService objectAccessService;
    private final ObjectEditLeaseService editLeaseService;
    private final BindingRulesService bindingRulesService;
    private final BindingDependencyIndex dependencyIndex;
    private final BindingRuleEngine bindingRuleEngine;
    private final ExpressionFormalVerificationService formalVerificationService;
    private final TenantScopeService tenantScopeService;
    private final TenantVirtualRootService tenantVirtualRootService;

    public BindingRulesController(
            ObjectManager objectManager,
            ObjectAccessService objectAccessService,
            ObjectEditLeaseService editLeaseService,
            BindingRulesService bindingRulesService,
            BindingDependencyIndex dependencyIndex,
            BindingRuleEngine bindingRuleEngine,
            ExpressionFormalVerificationService formalVerificationService
    ) {
        this(
                objectManager,
                objectAccessService,
                editLeaseService,
                bindingRulesService,
                dependencyIndex,
                bindingRuleEngine,
                formalVerificationService,
                null,
                null
        );
    }

    @Autowired
    public BindingRulesController(
            ObjectManager objectManager,
            ObjectAccessService objectAccessService,
            ObjectEditLeaseService editLeaseService,
            BindingRulesService bindingRulesService,
            BindingDependencyIndex dependencyIndex,
            BindingRuleEngine bindingRuleEngine,
            ExpressionFormalVerificationService formalVerificationService,
            TenantScopeService tenantScopeService,
            TenantVirtualRootService tenantVirtualRootService
    ) {
        this.objectManager = objectManager;
        this.objectAccessService = objectAccessService;
        this.editLeaseService = editLeaseService;
        this.bindingRulesService = bindingRulesService;
        this.dependencyIndex = dependencyIndex;
        this.bindingRuleEngine = bindingRuleEngine;
        this.formalVerificationService = formalVerificationService;
        this.tenantScopeService = tenantScopeService;
        this.tenantVirtualRootService = tenantVirtualRootService;
    }

    @GetMapping("/by-path/binding-rules")
    public List<BindingRule> listRules(@RequestParam String path, Authentication authentication) {
        String canonical = canonicalPath(path, authentication);
        if (tenantScopeService != null) {
            tenantScopeService.requirePathInScope(canonical, authentication);
        }
        objectAccessService.requireRead(canonical, authentication);
        objectManager.require(canonical);
        return bindingRulesService.listRules(canonical);
    }

    @PutMapping("/by-path/binding-rules")
    public List<BindingRule> saveRules(
            @RequestParam String path,
            @Valid @RequestBody List<BindingRule> rules,
            Authentication authentication,
            @RequestHeader HttpHeaders headers
    ) {
        String canonical = canonicalPath(path, authentication);
        beginWrite(canonical, authentication, headers);
        try {
            for (BindingRule rule : rules) {
                if (!rule.isHistorian()) {
                    BindingExpressionValidator.validateOrThrow(rule.expression());
                }
                if (rule.condition() != null && !rule.condition().isBlank()) {
                    formalVerificationService.requireSafeConditionForApply(rule.condition());
                }
            }
            return FunctionInvocationScope.callWithPrincipal(authentication, canonical, null, () -> {
                List<BindingRule> saved = bindingRulesService.saveRules(canonical, rules);
                dependencyIndex.rebuild(canonical);
                bindingRuleEngine.runRulesForObject(canonical);
                return saved;
            });
        } catch (IllegalArgumentException | IllegalStateException | ExpressionException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        } finally {
            endWrite();
        }
    }

    @DeleteMapping("/by-path/binding-rules/{ruleId}")
    public List<BindingRule> deleteRule(
            @RequestParam String path,
            @PathVariable String ruleId,
            Authentication authentication,
            @RequestHeader HttpHeaders headers
    ) {
        String canonical = canonicalPath(path, authentication);
        beginWrite(canonical, authentication, headers);
        try {
            return FunctionInvocationScope.callWithPrincipal(authentication, canonical, null, () -> {
                bindingRulesService.deleteRule(canonical, ruleId);
                dependencyIndex.rebuild(canonical);
                return bindingRulesService.listRules(canonical);
            });
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        } finally {
            endWrite();
        }
    }

    private void beginWrite(String path, Authentication authentication, HttpHeaders headers) {
        if (tenantScopeService != null) {
            tenantScopeService.requirePathInScope(path, authentication);
        }
        objectAccessService.requireWrite(path, authentication);
        editLeaseService.assertWritable(path, authentication != null ? authentication.getName() : "system");
        ObjectCollaborationSupport.bindWriteContext(authentication, headers);
    }

    private String canonicalPath(String path, Authentication authentication) {
        return tenantVirtualRootService != null
                ? tenantVirtualRootService.toCanonical(path, authentication)
                : path;
    }

    private void endWrite() {
        ObjectCollaborationSupport.clearContext();
    }
}
