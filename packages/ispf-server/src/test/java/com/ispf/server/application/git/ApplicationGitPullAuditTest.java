package com.ispf.server.application.git;

import com.ispf.server.application.bundle.ApplicationBundleDeployService;
import com.ispf.server.application.bundle.ApplicationBundlePullFromTreeService;
import com.ispf.server.application.bundle.ApplicationBundleSnapshotStore;
import com.ispf.server.application.bundle.BundleChangeAudit;
import com.ispf.server.application.bundle.BundleChangeAuditFixtures;
import com.ispf.server.application.bundle.BundleManifestValidator;
import com.ispf.server.application.bundle.BundleValidationResult;
import com.ispf.server.application.data.ApplicationDataStore;
import com.ispf.server.audit.AuditEventService;
import com.ispf.server.license.CommercialBundleLicenseVerifier;
import com.ispf.server.license.CommercialLicenseException;
import com.ispf.server.security.PlatformCredentialService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Git pull failures before deploy (fetch, parse, license, validation) are audited, like {@code POST /deploy}. */
class ApplicationGitPullAuditTest {

    private static final String APP_ID = "git-audit";
    private static final String SHA = "0123456789abcdef0123456789abcdef01234567";
    private static final String VALID_BUNDLE = """
            {"version": "2.0.0", "displayName": "Git Audit", "migrations": []}
            """;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private AuditEventService auditEventService;
    private ApplicationGitRemoteClient remoteClient;
    private ApplicationBundleDeployService deployService;
    private BundleManifestValidator validator;
    private CommercialBundleLicenseVerifier licenseVerifier;
    private ApplicationGitBindingStore bindingStore;
    private PlatformCredentialService credentialService;
    private ApplicationGitService service;

    @BeforeEach
    void setUp() {
        auditEventService = mock(AuditEventService.class);
        remoteClient = mock(ApplicationGitRemoteClient.class);
        deployService = mock(ApplicationBundleDeployService.class);
        validator = mock(BundleManifestValidator.class);
        licenseVerifier = mock(CommercialBundleLicenseVerifier.class);
        bindingStore = mock(ApplicationGitBindingStore.class);
        ApplicationDataStore dataStore = mock(ApplicationDataStore.class);
        credentialService = mock(PlatformCredentialService.class);
        ApplicationBundleSnapshotStore snapshotStore = mock(ApplicationBundleSnapshotStore.class);

        when(dataStore.findApp(APP_ID)).thenReturn(Optional.of(Map.of("appId", APP_ID)));
        when(bindingStore.find(APP_ID)).thenReturn(Optional.of(Map.of(
                "provider", "github",
                "remoteUrl", "https://github.com/example/git-audit.git",
                "bundlePath", "bundle.json",
                "defaultBranch", "main",
                "credentialObjectPath", "root.platform.credentials.git-audit"
        )));
        when(credentialService.resolveSecret(anyString())).thenReturn(Optional.of("token"));
        when(snapshotStore.findActive(APP_ID)).thenReturn(Optional.empty());
        when(validator.validate(eq(APP_ID), any())).thenReturn(BundleValidationResult.ok(List.of(), List.of()));

        BundleChangeAudit changeAudit = BundleChangeAuditFixtures.recording(auditEventService, snapshotStore);
        service = new ApplicationGitService(
                bindingStore,
                dataStore,
                snapshotStore,
                credentialService,
                remoteClient,
                deployService,
                mock(ApplicationBundlePullFromTreeService.class),
                validator,
                licenseVerifier,
                objectMapper,
                changeAudit
        );
    }

    @Test
    void missingGitBindingIsAuditedAsFetchFailure() {
        when(bindingStore.find(APP_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.pullRelease(APP_ID, null))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Git is not connected");

        assertThat(auditDetails())
                .containsEntry("outcome", "failure")
                .containsEntry("source", "git")
                .containsEntry("stage", "fetch");
    }

    @Test
    void missingTokenIsAuditedAsFetchFailure() {
        when(credentialService.resolveSecret(anyString())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.pullRelease(APP_ID, null))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("git credential is missing");

        assertThat(auditDetails()).containsEntry("outcome", "failure").containsEntry("stage", "fetch");
    }

    @Test
    void remoteFetchErrorIsAuditedAsFetchFailure() {
        when(remoteClient.fetchBundle(anyString(), anyString(), anyString(), eq("main"), anyString()))
                .thenThrow(new IllegalStateException("remote returned 404"));

        assertThatThrownBy(() -> service.pullRelease(APP_ID, null))
                .isInstanceOf(IllegalStateException.class);

        assertThat(auditDetails())
                .containsEntry("outcome", "failure")
                .containsEntry("stage", "fetch")
                .containsEntry("error", "IllegalStateException: remote returned 404");
        verify(deployService, never()).deploy(anyString(), any(), anyBoolean(), anyBoolean());
    }

    @Test
    void credentialsInRemoteErrorsAreRedactedBeforeAudit() {
        when(remoteClient.fetchBundle(anyString(), anyString(), anyString(), eq("main"), anyString()))
                .thenThrow(new IllegalStateException(
                        "GET https://x-access-token:ghs_SECRETvalue0123456789abcd@github.com/acme/app.git"
                                + "?access_token=qwerty123 failed; Authorization: Bearer eyJsecret.token.value"));

        assertThatThrownBy(() -> service.pullRelease(APP_ID, null)).isInstanceOf(IllegalStateException.class);

        String error = String.valueOf(auditDetails().get("error"));
        assertThat(error)
                .doesNotContain("ghs_SECRETvalue0123456789abcd")
                .doesNotContain("x-access-token")
                .doesNotContain("qwerty123")
                .doesNotContain("eyJsecret.token.value")
                .contains("https://[REDACTED]@github.com/acme/app.git")
                .contains("access_token=[REDACTED]")
                .contains("Authorization: Bearer [REDACTED]");
    }

    @Test
    void credentialsInValidationErrorsAreRedactedBeforeAudit() {
        remoteReturns(VALID_BUNDLE);
        when(validator.validate(eq(APP_ID), any())).thenReturn(BundleValidationResult.error(
                List.of("dataSources[0].url: https://svc:pa55word@db.internal/app?password=hunter2 unreachable"),
                List.of(), List.of()));

        service.pullRelease(APP_ID, null);

        assertThat(auditDetails().get("errors").toString())
                .doesNotContain("pa55word")
                .doesNotContain("hunter2")
                .contains("https://[REDACTED]@db.internal/app?password=[REDACTED]");
    }

    @Test
    void invalidJsonIsAuditedAsFailure() {
        remoteReturns("{not json");

        assertThatThrownBy(() -> service.pullRelease(APP_ID, null))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("not valid JSON");

        Map<String, Object> details = auditDetails();
        assertThat(details)
                .containsEntry("outcome", "failure")
                .containsEntry("source", "git")
                .containsEntry("gitSha", SHA)
                .containsEntry("gitRef", "main")
                .doesNotContainKey("bundleVersion");
        verify(deployService, never()).deploy(anyString(), any(), anyBoolean(), anyBoolean());
    }

    @Test
    void licenseRefusalIsAuditedAsFailure() {
        remoteReturns(VALID_BUNDLE);
        doThrow(new CommercialLicenseException("signature required"))
                .when(licenseVerifier).verifyOrWarn(eq(APP_ID), any(), eq(false));

        assertThatThrownBy(() -> service.pullRelease(APP_ID, null))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("signature required");

        assertThat(auditDetails())
                .containsEntry("outcome", "failure")
                .containsEntry("bundleVersion", "2.0.0")
                .containsEntry("source", "git");
        verify(deployService, never()).deploy(anyString(), any(), anyBoolean(), anyBoolean());
    }

    @Test
    void validationErrorIsAuditedAsFailureAndResponseIsUnchanged() {
        remoteReturns(VALID_BUNDLE);
        when(validator.validate(eq(APP_ID), any())).thenReturn(
                BundleValidationResult.error(List.of("objects[0]: parentPath is required"), List.of(), List.of()));

        Map<String, Object> response = service.pullRelease(APP_ID, null);

        assertThat(response)
                .containsEntry("status", "ERROR")
                .containsKeys("validation", "git")
                .doesNotContainKey("errors");
        assertThat(auditDetails())
                .containsEntry("outcome", "failure")
                .containsEntry("bundleVersion", "2.0.0")
                .containsEntry("errorCount", 1)
                .containsEntry("errors", List.of("objects[0]: parentPath is required"));
        verify(deployService, never()).deploy(anyString(), any(), anyBoolean(), anyBoolean());
    }

    @Test
    void successfulPullIsAuditedOnce() {
        remoteReturns(VALID_BUNDLE);
        when(deployService.deploy(eq(APP_ID), any(), eq(false), eq(false)))
                .thenReturn(Map.of("status", "OK", "version", "2.0.0", "snapshotActive", true));

        Map<String, Object> response = service.pullRelease(APP_ID, null);

        assertThat(response).containsEntry("status", "OK").containsKey("git");
        assertThat(auditDetails()).containsEntry("outcome", "success").containsEntry("gitSha", SHA);
    }

    private void remoteReturns(String json) {
        when(remoteClient.fetchBundle(anyString(), anyString(), anyString(), eq("main"), anyString()))
                .thenReturn(new ApplicationGitRemoteClient.FetchedBundle(json, SHA, "main"));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> auditDetails() {
        ArgumentCaptor<Map<String, Object>> details = ArgumentCaptor.forClass(Map.class);
        verify(auditEventService).logInNewTransaction(
                eq(AuditEventService.CATEGORY_BUNDLE),
                eq(BundleChangeAudit.ACTION_DEPLOY),
                anyString(),
                eq("application"),
                eq(APP_ID),
                details.capture()
        );
        return details.getValue();
    }
}
