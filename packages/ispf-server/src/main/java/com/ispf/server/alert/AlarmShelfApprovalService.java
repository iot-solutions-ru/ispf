package com.ispf.server.alert;

import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.persistence.AlarmShelfRequestRepository;
import com.ispf.server.persistence.entity.AlarmShelfRequestEntity;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Persisted shelving approval queue — BL-158.
 */
@Service
public class AlarmShelfApprovalService {

    private final AlarmShelfRequestRepository repository;
    private final ObjectManager objectManager;

    public AlarmShelfApprovalService(AlarmShelfRequestRepository repository) {
        this(repository, null);
    }

    @Autowired
    public AlarmShelfApprovalService(
            AlarmShelfRequestRepository repository,
            ObjectManager objectManager
    ) {
        this.repository = repository;
        this.objectManager = objectManager;
    }

    @Transactional
    public PendingShelfRequest submit(AlarmShelfService.ShelveAlarmRequest request, String requestedBy) {
        String objectPath = request.objectPath();
        String alertRulePath = blankToNull(request.alertRulePath());
        if (objectManager != null) {
            if (objectPath == null || objectPath.isBlank()) {
                throw new IllegalArgumentException("objectPath is required");
            }
            PlatformObject target = objectManager.require(objectPath.trim());
            objectPath = target.path() != null ? target.path() : objectPath.trim();
            if (alertRulePath != null) {
                String requestedRulePath = alertRulePath;
                PlatformObject rule = objectManager.tree().findByPath(requestedRulePath)
                        .filter(node -> node.type() == ObjectType.ALERT)
                        .orElseThrow(() -> new IllegalArgumentException("Unknown alert rule: " + requestedRulePath));
                alertRulePath = rule.path() != null ? rule.path() : requestedRulePath;
            }
        } else if (objectPath != null) {
            objectPath = ObjectTreeTenantContext.canonicalizeInputPath(objectPath.trim());
        }
        AlarmShelfRequestEntity entity = new AlarmShelfRequestEntity();
        entity.setId(UUID.randomUUID().toString());
        entity.setObjectPath(objectPath);
        entity.setEventName(request.eventName());
        entity.setAlertRulePath(alertRulePath);
        entity.setDurationMinutes(request.durationMinutes());
        entity.setComment(blankToNull(request.comment()));
        entity.setRequestedBy(requestedBy == null || requestedBy.isBlank() ? "system" : requestedBy.trim());
        entity.setRequestedAt(Instant.now());
        return toRecord(repository.save(entity));
    }

    @Transactional(readOnly = true)
    public List<PendingShelfRequest> listPending() {
        ObjectTreeTenantContext.Scope scope = ObjectTreeTenantContext.current();
        return repository.findAllByOrderByRequestedAtDesc().stream()
                .filter(entity -> isVisible(entity, scope))
                .map(this::toRecord)
                .toList();
    }

    @Transactional(readOnly = true)
    public Optional<PendingShelfRequest> findPending(String id) {
        ObjectTreeTenantContext.Scope scope = ObjectTreeTenantContext.current();
        return repository.findById(id)
                .filter(entity -> isVisible(entity, scope))
                .map(this::toRecord);
    }

    @Transactional
    public Optional<PendingShelfRequest> removePending(String id) {
        ObjectTreeTenantContext.Scope scope = ObjectTreeTenantContext.current();
        Optional<AlarmShelfRequestEntity> existing = repository.findById(id)
                .filter(entity -> isVisible(entity, scope));
        existing.ifPresent(repository::delete);
        return existing.map(this::toRecord);
    }

    private static boolean isVisible(AlarmShelfRequestEntity entity, ObjectTreeTenantContext.Scope scope) {
        return scope.isUnscoped()
                || ObjectTreeTenantContext.isCanonicalVisible(entity.getObjectPath(), scope);
    }

    @Transactional
    public void reject(String id) {
        if (removePending(id).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown shelf request: " + id);
        }
    }

    private PendingShelfRequest toRecord(AlarmShelfRequestEntity entity) {
        return new PendingShelfRequest(
                entity.getId(),
                entity.getObjectPath(),
                entity.getEventName(),
                entity.getAlertRulePath(),
                entity.getDurationMinutes(),
                entity.getComment(),
                entity.getRequestedBy(),
                entity.getRequestedAt()
        );
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    public record PendingShelfRequest(
            String id,
            String objectPath,
            String eventName,
            String alertRulePath,
            Integer durationMinutes,
            String comment,
            String requestedBy,
            Instant requestedAt
    ) {
        public AlarmShelfService.ShelveAlarmRequest toShelveRequest() {
            return new AlarmShelfService.ShelveAlarmRequest(
                    objectPath,
                    eventName,
                    alertRulePath,
                    durationMinutes,
                    comment
            );
        }
    }
}
