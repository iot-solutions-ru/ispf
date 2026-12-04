package com.ispf.server.config;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StartupSecurityGuardTest {

    @Test
    void relaxedLocalProfileDoesNotThrow() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("local");
        assertThatCode(newGuard(environment, false, true, false, "*")::warnOnUnsafeDefaults)
                .doesNotThrowAnyException();
    }

    @Test
    void nonLocalProfileWithLooseDefaultsDoesNotThrowWhenStrictOff() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("dev");
        assertThatCode(newGuard(environment, false, true, false, "*")::warnOnUnsafeDefaults)
                .doesNotThrowAnyException();
    }

    @Test
    void prodStrictWithWildcardOriginsThrows() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");
        assertThatThrownBy(newGuard(environment, true, true, false, "*")::warnOnUnsafeDefaults)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("allowed-origin-patterns");
    }

    @Test
    void prodStrictWithWildcardMixedInListThrows() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");
        assertThatThrownBy(
                        newGuard(environment, true, true, false, "https://console.example.com, *")
                                ::warnOnUnsafeDefaults
                )
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("allowed-origin-patterns");
    }

    @Test
    void prodStrictWithRbacOffThrows() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");
        assertThatThrownBy(newGuard(environment, true, false, false, "https://localhost")::warnOnUnsafeDefaults)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("rbac-enabled=false");
    }

    @Test
    void prodStrictWithRoleHeaderThrows() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");
        assertThatThrownBy(newGuard(environment, true, true, true, "https://localhost")::warnOnUnsafeDefaults)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("local-role-header-enabled");
    }

    @Test
    void prodStrictWithHardenedConfigPasses() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");
        assertThatCode(newGuard(environment, true, true, false, "https://localhost")::warnOnUnsafeDefaults)
                .doesNotThrowAnyException();
    }

    @Test
    void localProfileWarnsWhenSignedBundlesHaveNoKey() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("local");
        ListAppender<ILoggingEvent> appender = attach();
        try {
            assertThatCode(newGuard(environment, true, false, true, "*", true, " \n ")::warnOnUnsafeDefaults)
                    .doesNotThrowAnyException();
            assertThat(appender.list).anyMatch(event ->
                    event.getLevel() == Level.WARN
                            && event.getFormattedMessage().contains(StartupSecurityGuard.SIGNED_BUNDLES_WITHOUT_KEY));
            assertThat(appender.list).noneMatch(event -> event.getFormattedMessage().contains("rbac-enabled"));
        } finally {
            detach(appender);
        }
    }

    @Test
    void localProfileDoesNotWarnWhenThePublicKeyIsSet() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("local");
        ListAppender<ILoggingEvent> appender = attach();
        try {
            assertThatCode(newGuard(
                    environment,
                    true,
                    false,
                    true,
                    "*",
                    true,
                    "-----BEGIN PUBLIC KEY----- MIIB -----END PUBLIC KEY-----"
            )::warnOnUnsafeDefaults).doesNotThrowAnyException();
            assertThat(appender.list).noneMatch(event ->
                    event.getFormattedMessage().contains("public-key-pem is blank"));
        } finally {
            detach(appender);
        }
    }

    @Test
    void prodStrictRefusesSignedBundlesWithoutAKey() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");
        assertThatThrownBy(newGuard(environment, true, true, false, "https://localhost", true, "")::warnOnUnsafeDefaults)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("public-key-pem is blank");
    }

    @Test
    void prodWithoutStrictStartupOnlyWarnsAboutAMissingKey() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");
        ListAppender<ILoggingEvent> appender = attach();
        try {
            assertThatCode(newGuard(environment, false, true, false, "https://localhost", true, null)::warnOnUnsafeDefaults)
                    .doesNotThrowAnyException();
            assertThat(appender.list).anyMatch(event ->
                    event.getFormattedMessage().contains("public-key-pem is blank"));
        } finally {
            detach(appender);
        }
    }

    @Test
    void localIgnoresStrictFlag() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("local");
        assertThatCode(newGuard(environment, true, false, true, "*")::warnOnUnsafeDefaults)
                .doesNotThrowAnyException();
    }

    private static ListAppender<ILoggingEvent> attach() {
        Logger logger = (Logger) LoggerFactory.getLogger(StartupSecurityGuard.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        return appender;
    }

    private static void detach(ListAppender<ILoggingEvent> appender) {
        Logger logger = (Logger) LoggerFactory.getLogger(StartupSecurityGuard.class);
        logger.detachAppender(appender);
    }

    private static StartupSecurityGuard newGuard(
            MockEnvironment environment,
            boolean strictStartup,
            boolean rbacEnabled,
            boolean localRoleHeader,
            String origins
    ) {
        return newGuard(environment, strictStartup, rbacEnabled, localRoleHeader, origins, false, "");
    }

    private static StartupSecurityGuard newGuard(
            MockEnvironment environment,
            boolean strictStartup,
            boolean rbacEnabled,
            boolean localRoleHeader,
            String origins,
            boolean requireSignedBundles,
            String publicKeyPem
    ) {
        CommercialLicenseProperties license = new CommercialLicenseProperties();
        license.setEnforce(false);
        license.setRequireSignedBundles(requireSignedBundles);
        license.setPublicKeyPem(publicKeyPem);
        WebSocketProperties websocket = new WebSocketProperties();
        websocket.setAllowedOriginPatterns(origins);
        IspfSecurityProperties security = new IspfSecurityProperties();
        security.setStrictStartup(strictStartup);
        security.setLocalRoleHeaderEnabled(localRoleHeader);
        security.setRbacEnabled(rbacEnabled);
        return new StartupSecurityGuard(environment, license, websocket, security);
    }
}
