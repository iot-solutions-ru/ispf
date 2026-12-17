package com.ispf.server.application.bundle;

import com.ispf.server.audit.AuditEventService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BundleChangeAuditTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private AuditEventService auditEventService;
    private ApplicationBundleSnapshotStore snapshotStore;
    private BundleChangeAudit audit;

    @BeforeEach
    void setUp() {
        auditEventService = mock(AuditEventService.class);
        snapshotStore = mock(ApplicationBundleSnapshotStore.class);
        audit = BundleChangeAuditFixtures.recording(auditEventService, snapshotStore);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void successfulDeployRecordsActorVersionsAndDiff() throws Exception {
        ApplicationBundleDeployService.BundleManifest previous = manifest("1.0.0", List.of(
                object("a"), object("b")
        ));
        when(snapshotStore.findActive("demo")).thenReturn(Optional.of(snapshot("1.0.0", previous)));
        ApplicationBundleDeployService.BundleManifest next = manifest("1.1.0", List.of(
                object("a"), objectWithDescription("b", "changed"), object("c")
        ));

        Map<String, Object> result = audit.record(
                BundleChangeAudit.Change.of(BundleChangeAudit.ACTION_DEPLOY, "demo", next).withSource("git")
                        .withExtra("gitSha", "abc123"),
                () -> Map.of("status", "OK", "applied", List.of("register", "object:a"), "errors", List.of())
        );

        assertThat(result).containsEntry("status", "OK");
        Map<String, Object> details = captureDetails(BundleChangeAudit.ACTION_DEPLOY, "system");
        assertThat(details)
                .containsEntry("outcome", "success")
                .containsEntry("actorKind", "system")
                .containsEntry("bundleVersion", "1.1.0")
                .containsEntry("previousVersion", "1.0.0")
                .containsEntry("source", "git")
                .containsEntry("gitSha", "abc123")
                .containsEntry("applied", 2)
                .containsKey("manifestSha256");
        @SuppressWarnings("unchecked")
        Map<String, Object> diff = (Map<String, Object>) details.get("diff");
        assertThat(diff).containsEntry("sections", Map.of("objects", Map.of("added", 1, "changed", 1)));
    }

    @Test
    void partialResultIsRecordedWithErrorSamples() {
        audit.record(
                BundleChangeAudit.Change.of(BundleChangeAudit.ACTION_IMPORT, "demo", manifest("2.0.0", List.of())),
                () -> Map.of(
                        "status", "PARTIAL",
                        "applied", List.of("register"),
                        "errors", List.of("e1", "e2", "e3", "e4", "x".repeat(400))
                )
        );

        Map<String, Object> details = captureDetails(BundleChangeAudit.ACTION_IMPORT, "system");
        assertThat(details).containsEntry("outcome", "partial").containsEntry("errorCount", 5);
        assertThat((List<?>) details.get("errors")).hasSize(BundleChangeAudit.MAX_ERROR_SAMPLES);
    }

    @Test
    void thrownFailureIsRecordedAndRethrown() {
        assertThatThrownBy(() -> audit.record(
                BundleChangeAudit.Change.of(BundleChangeAudit.ACTION_ROLLBACK, "demo", "0.9.0"),
                () -> {
                    throw new IllegalArgumentException("Bundle version not found: 0.9.0");
                }
        )).isInstanceOf(IllegalArgumentException.class);

        Map<String, Object> details = captureDetails(BundleChangeAudit.ACTION_ROLLBACK, "system");
        assertThat(details)
                .containsEntry("outcome", "failure")
                .containsEntry("status", "ERROR")
                .containsEntry("bundleVersion", "0.9.0")
                .containsEntry("error", "IllegalArgumentException: Bundle version not found: 0.9.0");
    }

    @Test
    void nestedOperationIsRecordedOnceUnderOuterAction() throws Exception {
        audit.record(
                BundleChangeAudit.Change.of(BundleChangeAudit.ACTION_ROLLBACK, "demo", "1.0.0"),
                () -> audit.record(
                        BundleChangeAudit.Change.of(BundleChangeAudit.ACTION_DEPLOY, "demo", manifest("1.0.0", List.of())),
                        () -> Map.of("status", "OK", "rolledBackTo", "1.0.0")
                )
        );

        verify(auditEventService, times(1)).logInNewTransaction(
                anyString(), anyString(), anyString(), anyString(), anyString(), anyMap());
        captureDetails(BundleChangeAudit.ACTION_ROLLBACK, "system");
    }

    @Test
    void auditWriteFailureDoesNotChangeOperationResult() {
        doThrow(new IllegalStateException("db down")).when(auditEventService)
                .logInNewTransaction(anyString(), anyString(), anyString(), anyString(), anyString(), anyMap());

        Map<String, Object> result = audit.record(
                BundleChangeAudit.Change.of(BundleChangeAudit.ACTION_DELETE, "demo", (String) null),
                () -> Map.of("status", "OK", "removed", List.of("p1"))
        );

        assertThat(result).containsEntry("status", "OK");
    }

    @Test
    void auditWriteErrorDoesNotChangeOperationResult() {
        doThrow(new NoClassDefFoundError("missing")).when(auditEventService)
                .logInNewTransaction(anyString(), anyString(), anyString(), anyString(), anyString(), anyMap());

        Map<String, Object> result = audit.record(
                BundleChangeAudit.Change.of(BundleChangeAudit.ACTION_DEPLOY, "demo", (String) null),
                () -> Map.of("status", "OK")
        );

        assertThat(result).containsEntry("status", "OK");
    }

    @Test
    void operationErrorIsRecordedAsFailureAndRethrown() {
        assertThatThrownBy(() -> audit.record(
                BundleChangeAudit.Change.of(BundleChangeAudit.ACTION_DEPLOY, "demo", "1.0.0"),
                () -> {
                    throw new LinkageError("broken driver jar");
                }
        )).isInstanceOf(LinkageError.class);

        assertThat(captureDetails(BundleChangeAudit.ACTION_DEPLOY, "system"))
                .containsEntry("outcome", "failure")
                .containsEntry("error", "LinkageError: broken driver jar");
        assertThat(audit.currentActor().kind().wireValue()).isEqualTo("system");
    }

    @Test
    void virtualMachineErrorIsRethrownWithoutAuditWrite() {
        assertThatThrownBy(() -> audit.record(
                BundleChangeAudit.Change.of(BundleChangeAudit.ACTION_DEPLOY, "demo", "1.0.0"),
                () -> {
                    throw new OutOfMemoryError("simulated");
                }
        )).isInstanceOf(OutOfMemoryError.class);

        verify(auditEventService, times(0)).logInNewTransaction(
                anyString(), anyString(), anyString(), anyString(), anyString(), anyMap());
    }

    @Test
    void validationRefusalErrorsAreSampledFromValidationBlock() {
        audit.record(
                BundleChangeAudit.Change.of(BundleChangeAudit.ACTION_DEPLOY, "demo", "1.0.0"),
                () -> Map.of("status", "ERROR", "validation", Map.of("errors", List.of("bad path")))
        );

        assertThat(captureDetails(BundleChangeAudit.ACTION_DEPLOY, "system"))
                .containsEntry("outcome", "failure")
                .containsEntry("errorCount", 1)
                .containsEntry("errors", List.of("bad path"));
    }

    @Test
    void currentActorIsSharedInsideOperationAndClearedAfter() {
        String inside = audit.record(
                BundleChangeAudit.Change.of(BundleChangeAudit.ACTION_DEPLOY, "demo", (String) null),
                () -> audit.currentActor().kind().wireValue()
        );

        assertThat(inside).isEqualTo("system");
        assertThat(audit.currentActor().kind().wireValue()).isEqualTo("system");
    }

    @Test
    @SuppressWarnings("unchecked")
    void diffSummaryReportsRemovedItemsAndChangedFields() {
        String before = json(manifest("1.0.0", List.of(object("a"), object("b"))));
        String after = json(new ApplicationBundleDeployService.BundleManifest(
                "1.1.0", "Renamed", null, null, List.of(object("a")),
                null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null,
                List.of(), null
        ));

        Map<String, Object> diff = audit.diffSummary(before, after);

        assertThat(diff).containsEntry("sections", Map.of("objects", Map.of("removed", 1)));
        assertThat((List<Object>) diff.get("changedFields")).containsExactly("displayName");
    }

    @Test
    void firstInstallDiffCountsEverythingAsAdded() {
        Map<String, Object> diff = audit.diffSummary(null, json(manifest("1.0.0", List.of(object("a")))));

        assertThat(diff).containsEntry("sections", Map.of("objects", Map.of("added", 1)));
    }

    private Map<String, Object> captureDetails(String action, String actorLabel) {
        @SuppressWarnings({"unchecked", "rawtypes"})
        ArgumentCaptor<Map<String, ?>> captor = ArgumentCaptor.forClass((Class) Map.class);
        verify(auditEventService).logInNewTransaction(
                eq(AuditEventService.CATEGORY_BUNDLE),
                eq(action),
                eq(actorLabel),
                eq("application"),
                eq("demo"),
                captor.capture()
        );
        @SuppressWarnings("unchecked")
        Map<String, Object> details = (Map<String, Object>) captor.getValue();
        return details;
    }

    private String json(Object value) {
        return objectMapper.writeValueAsString(value);
    }

    private ApplicationBundleSnapshotStore.BundleSnapshot snapshot(
            String version,
            ApplicationBundleDeployService.BundleManifest manifest
    ) {
        return new ApplicationBundleSnapshotStore.BundleSnapshot(
                UUID.randomUUID(), "demo", version, json(manifest), null, Instant.now(), true);
    }

    private static ApplicationBundleDeployService.BundleManifest manifest(
            String version,
            List<ApplicationBundleDeployService.BundleObject> objects
    ) {
        return new ApplicationBundleDeployService.BundleManifest(
                version, "Demo", null, null, objects,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null,
                List.of(), null
        );
    }

    private static ApplicationBundleDeployService.BundleObject object(String name) {
        return objectWithDescription(name, null);
    }

    private static ApplicationBundleDeployService.BundleObject objectWithDescription(String name, String description) {
        return new ApplicationBundleDeployService.BundleObject(
                "root.platform.devices", name, "DEVICE", name, description, null, Map.of());
    }
}
