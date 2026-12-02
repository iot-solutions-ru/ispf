package com.ispf.server.ref;

import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.core.ref.PlatformRef;

/**
 * Resolves {@code @} in {@link PlatformRef} to the rule-owner object path and canonicalizes
 * virtual {@code root.platform.*} references within the active tenant scope.
 */
public final class PlatformRefResolver {

    private PlatformRefResolver() {
    }

    public static PlatformRef resolve(PlatformRef ref, String ruleObjectPath) {
        if (ref == null) {
            throw new IllegalArgumentException("ref is required");
        }
        PlatformRef resolved = ref.resolveObject(ruleObjectPath);
        String canonical = ObjectTreeTenantContext.canonicalizeInputPath(resolved.object());
        if (canonical != null && !canonical.equals(resolved.object())) {
            return new PlatformRef(canonical, resolved.kind(), resolved.name(), resolved.field());
        }
        return resolved;
    }

    public static String resolveObjectPath(PlatformRef ref, String ruleObjectPath) {
        return resolve(ref, ruleObjectPath).object();
    }
}
