package com.ispf.server.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Logs production-hardening warnings when unsafe defaults are active outside local/test.
 * With {@code ispf.security.strict-startup=true}, hard violations refuse startup.
 * Default users (admin/admin) in local/dev are intentional and are not flagged
 * (unless {@code ispf.security.seed-default-users=false} / {@code portable-hardened}).
 * <p>
 * {@code require-signed-bundles} with an empty public key is checked on every profile,
 * including {@code local} and {@code test}. That case only refuses startup outside those
 * profiles, and only when strict startup is on.
 */
@Component
public class StartupSecurityGuard {

    private static final Logger log = LoggerFactory.getLogger(StartupSecurityGuard.class);
    private static final Set<String> RELAXED_PROFILES = Set.of("local", "test");
    static final String SIGNED_BUNDLES_WITHOUT_KEY =
            "ispf.license.require-signed-bundles=true but ispf.license.public-key-pem is blank: "
                    + "no bundle can be verified. Set ISPF_LICENSE_PUBLIC_KEY_PEM (single-line PEM) "
                    + "or set ISPF_LICENSE_REQUIRE_SIGNED_BUNDLES=false";

    private final Environment environment;
    private final CommercialLicenseProperties licenseProperties;
    private final WebSocketProperties webSocketProperties;
    private final IspfSecurityProperties securityProperties;

    public StartupSecurityGuard(
            Environment environment,
            CommercialLicenseProperties licenseProperties,
            WebSocketProperties webSocketProperties,
            IspfSecurityProperties securityProperties
    ) {
        this.environment = environment;
        this.licenseProperties = licenseProperties;
        this.webSocketProperties = webSocketProperties;
        this.securityProperties = securityProperties;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void warnOnUnsafeDefaults() {
        String signedWithoutKey = signedBundlesWithoutKey();
        if (isRelaxedProfile()) {
            if (signedWithoutKey != null) {
                log.warn(
                        "Startup security guard (profiles={}): {}",
                        Arrays.toString(environment.getActiveProfiles()),
                        signedWithoutKey
                );
            }
            return;
        }
        List<String> hard = new ArrayList<>();
        List<String> soft = new ArrayList<>();
        if (signedWithoutKey != null) {
            hard.add(signedWithoutKey);
        }
        if (!licenseProperties.isEnforce()) {
            soft.add("ispf.license.enforce=false (unsigned/open analytics & driver packs may load)");
        }
        if (!licenseProperties.isRequireSignedBundles()) {
            soft.add("ispf.license.require-signed-bundles=false (unsigned bundles can deploy)");
        }
        String origins = webSocketProperties.getAllowedOriginPatterns();
        boolean wildcardOrigin = origins == null
                || origins.isBlank()
                || java.util.Arrays.stream(webSocketProperties.resolvedAllowedOriginPatterns())
                        .anyMatch("*"::equals);
        if (wildcardOrigin) {
            hard.add("ispf.websocket.allowed-origin-patterns=* (set ISPF_WEBSOCKET_ALLOWED_ORIGIN_PATTERNS in prod)");
        }
        if (securityProperties.isLocalRoleHeaderEnabled()) {
            hard.add("ispf.security.local-role-header-enabled=true (must stay false outside local/test)");
        }
        if (!securityProperties.isRbacEnabled()) {
            hard.add("ispf.security.rbac-enabled=false (API open)");
        }
        if (securityProperties.isStrictStartup() && !hard.isEmpty()) {
            throw new IllegalStateException(
                    "Startup security guard refused boot (profiles="
                            + Arrays.toString(environment.getActiveProfiles())
                            + ", ispf.security.strict-startup=true): "
                            + String.join("; ", hard)
            );
        }
        List<String> warnings = new ArrayList<>(hard.size() + soft.size());
        warnings.addAll(hard);
        warnings.addAll(soft);
        if (warnings.isEmpty()) {
            log.info("Startup security guard: license enforce, signed bundles, and WS origins look hardened");
            return;
        }
        log.warn(
                "Startup security guard (profiles={}): {}",
                Arrays.toString(environment.getActiveProfiles()),
                String.join("; ", warnings)
        );
    }

    private String signedBundlesWithoutKey() {
        if (!licenseProperties.isRequireSignedBundles()) {
            return null;
        }
        String pem = licenseProperties.getPublicKeyPem();
        if (pem != null && !pem.isBlank()) {
            return null;
        }
        return SIGNED_BUNDLES_WITHOUT_KEY;
    }

    private boolean isRelaxedProfile() {
        return Arrays.stream(environment.getActiveProfiles())
                .map(profile -> profile == null ? "" : profile.toLowerCase(Locale.ROOT))
                .anyMatch(RELAXED_PROFILES::contains);
    }
}
