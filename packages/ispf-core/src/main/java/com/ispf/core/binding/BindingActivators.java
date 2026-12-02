package com.ispf.core.binding;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.core.ref.PlatformRef;
import com.ispf.core.ref.PlatformRefParser;

import java.util.List;

/**
 * When a binding rule is evaluated.
 */
public record BindingActivators(
        boolean onStartup,
        List<BindingVariableRef> onVariableChange,
        String onEvent,
        long periodicMs,
        @JsonProperty("async") Boolean asyncFlag,
        @JsonProperty("onContextChange") Boolean onContextChangeFlag,
        String onEventRef
) {
    public BindingActivators {
        onVariableChange = onVariableChange != null ? List.copyOf(onVariableChange) : List.of();
        if (onEventRef != null && onEventRef.isBlank()) {
            onEventRef = null;
        }
        // Fail fast at construction so matchesEvent never hides bad refs as "no match".
        // Blueprint templates may keep ${param} until BlueprintBindingRulesMerger resolves them.
        if (onEventRef != null && !onEventRef.contains("${")) {
            PlatformRefParser.parse(onEventRef);
        }
    }

    /** Whether this rule runs on a dedicated async executor (default false). */
    public boolean async() {
        return asyncFlag != null && asyncFlag;
    }

    /** Whether this rule runs when {@code @dashboardContext} changes. */
    public boolean onContextChange() {
        return onContextChangeFlag != null && onContextChangeFlag;
    }

    public BindingActivators(
            boolean onStartup,
            List<BindingVariableRef> onVariableChange,
            String onEvent,
            long periodicMs
    ) {
        this(onStartup, onVariableChange, onEvent, periodicMs, false, false, null);
    }

    public BindingActivators(
            boolean onStartup,
            List<BindingVariableRef> onVariableChange,
            String onEvent,
            long periodicMs,
            boolean async
    ) {
        this(onStartup, onVariableChange, onEvent, periodicMs, Boolean.valueOf(async), false, null);
    }

    public BindingActivators(
            boolean onStartup,
            List<BindingVariableRef> onVariableChange,
            String onEvent,
            long periodicMs,
            Boolean asyncFlag,
            Boolean onContextChangeFlag
    ) {
        this(onStartup, onVariableChange, onEvent, periodicMs, asyncFlag, onContextChangeFlag, null);
    }

    public static BindingActivators onLocalChange() {
        return new BindingActivators(false, List.of(BindingVariableRef.localAny()), null, 0);
    }

    public static BindingActivators onRemoteChange(String objectPath, String variableName) {
        return new BindingActivators(false, List.of(BindingVariableRef.remote(objectPath, variableName)), null, 0);
    }

    public boolean matchesVariableChange(String ruleObjectPath, String changedObjectPath, String changedVariable) {
        if (onVariableChange.isEmpty()) {
            return false;
        }
        return onVariableChange.stream()
                .anyMatch(ref -> ref.matches(ruleObjectPath, changedObjectPath, changedVariable));
    }

    public boolean matchesEvent(String ruleObjectPath, String firedObjectPath, String eventName) {
        if (onEventRef != null && !onEventRef.isBlank()) {
            try {
                PlatformRef ref = PlatformRefParser.parse(onEventRef).resolveObject(ruleObjectPath);
                String targetObject = ObjectTreeTenantContext.canonicalizeInputPath(ref.object());
                return ref.isEvent()
                        && targetObject.equals(firedObjectPath)
                        && ref.name().equals(eventName);
            } catch (RuntimeException ignored) {
                return false;
            }
        }
        if (onEvent != null && !onEvent.isBlank()) {
            return ruleObjectPath.equals(firedObjectPath) && onEvent.equals(eventName);
        }
        return false;
    }

    /** @deprecated use {@link #matchesEvent(String, String, String)} */
    @Deprecated
    public boolean matchesEvent(String eventName) {
        return onEvent != null && !onEvent.isBlank() && onEvent.equals(eventName);
    }

    public boolean hasPeriodicSchedule() {
        return periodicMs > 0;
    }

    public PlatformRef eventRef(String ruleObjectPath) {
        if (onEventRef != null && !onEventRef.isBlank()) {
            if (onEventRef.contains("${")) {
                return null;
            }
            return PlatformRefParser.parse(onEventRef).resolveObject(ruleObjectPath);
        }
        if (onEvent != null && !onEvent.isBlank()) {
            return PlatformRef.event(ruleObjectPath, onEvent);
        }
        return null;
    }
}
