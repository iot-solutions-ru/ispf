package com.ispf.server.security;

import tools.jackson.databind.ObjectMapper;
import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.server.config.IspfRoles;
import com.ispf.server.config.IspfSecurityProperties;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.platform.time.PlatformTimeZones;
import com.ispf.server.security.mfa.MfaService;
import com.ispf.server.tenant.TenantPaths;
import com.ispf.server.tenant.TenantScopeService;
import com.ispf.server.tenant.TenantStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import java.util.Locale;
@Service
public class PlatformUserService {

    private static final Logger log = LoggerFactory.getLogger(PlatformUserService.class);

    public static final String SECURITY_ROOT = "root.platform.security";
    public static final String USERS_FOLDER = SECURITY_ROOT + ".users";
    public static final String ROLES_FOLDER = SECURITY_ROOT + ".roles";
    public static final String USERS_PATH_PREFIX = USERS_FOLDER + ".";
    public static final String ROLES_PATH_PREFIX = ROLES_FOLDER + ".";
    /** Pre-security-folder layout: {@code root.users.<username>}. */
    public static final String LEGACY_USERS_PATH_PREFIX = "root.users.";

    private final PlatformUserStore userStore;
    private final PlatformRoleService roleService;
    private final PlatformAuthSessionStore sessionStore;
    private final PlatformUserObjectTreeService objectTreeService;
    private final ObjectManager objectManager;
    private final PasswordEncoder passwordEncoder;
    private final ObjectMapper objectMapper;
    private final TenantStore tenantStore;
    private final TenantScopeService tenantScopeService;
    private final IspfSecurityProperties securityProperties;
    private final MfaService mfaService;
    private final SignatureKeyDirectory signatureKeys;

    public PlatformUserService(
            PlatformUserStore userStore,
            PlatformRoleService roleService,
            PlatformAuthSessionStore sessionStore,
            PlatformUserObjectTreeService objectTreeService,
            ObjectManager objectManager,
            PasswordEncoder passwordEncoder,
            ObjectMapper objectMapper,
            TenantStore tenantStore,
            TenantScopeService tenantScopeService,
            IspfSecurityProperties securityProperties,
            MfaService mfaService,
            SignatureKeyDirectory signatureKeys
    ) {
        this.userStore = userStore;
        this.roleService = roleService;
        this.sessionStore = sessionStore;
        this.objectTreeService = objectTreeService;
        this.objectManager = objectManager;
        this.passwordEncoder = passwordEncoder;
        this.objectMapper = objectMapper;
        this.tenantStore = tenantStore;
        this.tenantScopeService = tenantScopeService;
        this.securityProperties = securityProperties;
        this.mfaService = mfaService;
        this.signatureKeys = signatureKeys;
    }

    @Transactional
    public void ensureDefaultUsers() {
        // Always ensure the three local defaults (idempotent). Do not skip admin/operator
        // when the table already has other rows — that left portable installs unable to log in.
        ensureUser("admin", "Administrator", "admin", List.of(IspfRoles.ADMIN));
        ensureUser("developer", "Developer", "developer", List.of(IspfRoles.DEVELOPER));
        ensureUser("operator", "Operator", "operator", List.of(IspfRoles.OPERATOR));
        objectTreeService.syncAll();
    }

    /** True when at least one row exists in {@code platform_users}. */
    public boolean hasAnyUsers() {
        return userStore.exists();
    }

    /** Sync user/role tree nodes without seeding default passwords. */
    @Transactional
    public void syncUserTree() {
        objectTreeService.syncAll();
    }

    /**
     * First-run bootstrap for hardened portable installs: create the initial admin when
     * {@code platform_users} is empty. Refuses if any user already exists.
     */
    @Transactional
    public Map<String, Object> completeFirstRunSetup(String username, String displayName, String password) {
        if (userStore.exists()) {
            throw new IllegalStateException("Setup already completed");
        }
        if (password == null || password.length() < 8) {
            throw new IllegalArgumentException("Password must be at least 8 characters");
        }
        String name = username == null || username.isBlank() ? "admin" : username.trim();
        String display = displayName == null || displayName.isBlank() ? "Administrator" : displayName.trim();
        Map<String, Object> created = createUser(name, display, password, List.of(IspfRoles.ADMIN));
        objectTreeService.syncAll();
        Map<String, Object> out = new LinkedHashMap<>(created);
        out.put("setupCompleted", true);
        return out;
    }

    @Transactional
    public void ensureUser(String username, String displayName, String password, List<String> roles) {
        String normalized = normalizeUsername(username);
        if (userStore.findByUsername(normalized).isPresent()) {
            return;
        }
        createUser(username, displayName, password, roles);
    }

    @Transactional
    public Map<String, Object> login(String username, String password, String totpCode) {
        PlatformUserStore.PlatformUser user = userStore.findByUsername(username.trim().toLowerCase(Locale.ROOT))
                .orElseThrow(() -> new IllegalArgumentException("Invalid username or password"));
        if (!user.enabled()) {
            throw new IllegalArgumentException("User is disabled");
        }
        if (!passwordEncoder.matches(password, user.passwordHash())) {
            throw new IllegalArgumentException("Invalid username or password");
        }
        List<String> roles = deserializeRoles(user.rolesJson());
        mfaService.requireAdminLoginCode(user.username(), roles, totpCode);
        sessionStore.deleteExpired(Instant.now());
        String token = UUID.randomUUID().toString().replace("-", "");
        Instant expiresAt = Instant.now().plusSeconds(12 * 3600);
        sessionStore.save(token, user.username(), expiresAt);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("token", token);
        response.put("expiresAt", expiresAt.toString());
        response.put("username", user.username());
        response.put("displayName", user.displayName());
        response.put("roles", roles);
        response.put("autoStartEnabled", user.autoStartEnabled());
        if (user.autoStartApp() != null && !user.autoStartApp().isBlank()) {
            response.put("autoStartApp", user.autoStartApp());
        }
        tenantStore.findTenantIdForUser(user.username()).ifPresent(tenantId -> response.put("tenantId", tenantId));
        response.put("timeZone", PlatformTimeZones.normalizeOrDefault(user.timeZone()));
        return response;
    }

    @Transactional
    public void logout(String token) {
        if (token != null && !token.isBlank()) {
            sessionStore.delete(token.trim());
        }
    }

    @Transactional
    public Map<String, Object> issueFederationToken(String username, Integer ttlHours) {
        return issueFederationToken(username, ttlHours, null);
    }

    @Transactional
    public Map<String, Object> issueFederationToken(
            String username,
            Integer ttlHours,
            Authentication authentication
    ) {
        if (!securityProperties.isTokenAuthEnabled()) {
            throw new IllegalArgumentException(
                    "Platform token auth is disabled; federation tokens require profile local or ispf.security.token-auth-enabled"
            );
        }
        String normalized = normalizeUsername(username);
        requireSameTenantOrGlobalAdmin(normalized, authentication);
        PlatformUserStore.PlatformUser user = userStore.findByUsername(normalized)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + normalized));
        if (!user.enabled()) {
            throw new IllegalArgumentException("User is disabled");
        }
        sessionStore.deleteExpired(Instant.now());
        int hours = ttlHours != null && ttlHours > 0 ? ttlHours : 12;
        hours = Math.min(hours, 168);
        String token = UUID.randomUUID().toString().replace("-", "");
        Instant expiresAt = Instant.now().plusSeconds(hours * 3600L);
        sessionStore.save(token, user.username(), expiresAt);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("token", token);
        response.put("expiresAt", expiresAt.toString());
        response.put("username", user.username());
        response.put("displayName", user.displayName());
        response.put("roles", deserializeRoles(user.rolesJson()));
        response.put("purpose", "federation");
        response.put("ttlHours", hours);
        return response;
    }

    public Optional<AuthenticatedUser> authenticateToken(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        return sessionStore.findValid(token.trim(), Instant.now())
                .flatMap(session -> userStore.findByUsername(session.username())
                        .filter(PlatformUserStore.PlatformUser::enabled)
                        .map(user -> new AuthenticatedUser(
                                user.username(),
                                user.displayName(),
                                deserializeRoles(user.rolesJson()),
                                session.uiPackAppId()
                        )));
    }

    @Transactional
    public Map<String, Object> createUser(
            String username,
            String displayName,
            String password,
            List<String> roles
    ) {
        return createUser(username, displayName, password, roles, null, null);
    }

    @Transactional
    public Map<String, Object> createUser(
            String username,
            String displayName,
            String password,
            List<String> roles,
            Authentication authentication
    ) {
        String forcedTenant = null;
        if (authentication != null
                && IspfRoles.isTenantAdmin(authentication)
                && !IspfRoles.isGlobalAdmin(authentication)) {
            forcedTenant = requireCallerTenantId(authentication);
        }
        return createUser(username, displayName, password, roles, forcedTenant, authentication);
    }

    @Transactional
    public Map<String, Object> createUser(
            String username,
            String displayName,
            String password,
            List<String> roles,
            String tenantId,
            Authentication authentication
    ) {
        String normalized = normalizeUsername(username);
        List<String> resolvedRoles = roles != null ? roles : List.of(IspfRoles.OPERATOR);
        if (authentication != null) {
            roleService.validateAssignableRoles(resolvedRoles, authentication);
        } else {
            validateRoles(resolvedRoles);
        }
        forbidGlobalAdminWithTenant(resolvedRoles, tenantId);
        if (userStore.findByUsername(normalized).isPresent()) {
            throw new IllegalArgumentException("User already exists: " + normalized);
        }
        String objectPath = (tenantId != null && !tenantId.isBlank())
                ? TenantPaths.tenantUserPath(tenantId, normalized)
                : USERS_PATH_PREFIX + normalized;
        PlatformUserStore.PlatformUser user = new PlatformUserStore.PlatformUser(
                normalized,
                passwordEncoder.encode(password),
                displayName != null && !displayName.isBlank() ? displayName : normalized,
                serializeRoles(resolvedRoles),
                objectPath,
                true,
                false,
                null,
                PlatformTimeZones.DEFAULT,
                Instant.now(),
                Instant.now()
        );
        userStore.upsert(user);
        if (tenantId != null && !tenantId.isBlank()) {
            tenantStore.assignUserTenant(normalized, tenantId);
            tenantScopeService.invalidateUserCache(normalized);
        }
        objectTreeService.syncUser(userStore.findByUsername(normalized).orElse(user));
        return toSummary(userStore.findByUsername(normalized).orElse(user));
    }

    @Transactional
    public Map<String, Object> updateUser(
            String username,
            String displayName,
            List<String> roles,
            Boolean enabled,
            Boolean autoStartEnabled,
            String autoStartApp,
            String timeZone
    ) {
        return updateUser(
                username, displayName, roles, enabled, autoStartEnabled, autoStartApp, timeZone, null
        );
    }

    @Transactional
    public Map<String, Object> updateUser(
            String username,
            String displayName,
            List<String> roles,
            Boolean enabled,
            Boolean autoStartEnabled,
            String autoStartApp,
            String timeZone,
            Authentication authentication
    ) {
        PlatformUserStore.PlatformUser existing = userStore.findByUsername(username)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + username));
        requireSameTenantOrGlobalAdmin(existing.username(), authentication);
        List<String> resolvedRoles = roles != null ? roles : deserializeRoles(existing.rolesJson());
        if (authentication != null) {
            roleService.validateAssignableRoles(resolvedRoles, authentication);
        } else {
            validateRoles(resolvedRoles);
        }
        Optional<String> targetTenant = tenantStore.findTenantIdForUser(existing.username());
        forbidGlobalAdminWithTenant(resolvedRoles, targetTenant.orElse(null));
        boolean resolvedEnabled = enabled != null ? enabled : existing.enabled();
        String resolvedDisplayName = displayName != null && !displayName.isBlank()
                ? displayName
                : existing.displayName();
        boolean resolvedAutoStartEnabled = autoStartEnabled != null
                ? autoStartEnabled
                : existing.autoStartEnabled();
        String resolvedAutoStartApp = autoStartApp != null
                ? normalizeAutoStartApp(autoStartApp, resolvedAutoStartEnabled)
                : existing.autoStartApp();
        if (resolvedAutoStartEnabled && (resolvedAutoStartApp == null || resolvedAutoStartApp.isBlank())) {
            throw new IllegalArgumentException("autoStartApp is required when autoStartEnabled is true");
        }
        userStore.updateProfile(username, resolvedDisplayName, serializeRoles(resolvedRoles), resolvedEnabled);
        userStore.updateAutoStart(username, resolvedAutoStartEnabled, resolvedAutoStartApp);
        if (timeZone != null && !timeZone.isBlank()) {
            userStore.updateTimeZone(username, PlatformTimeZones.normalize(timeZone));
        }
        if (!resolvedEnabled) {
            signatureKeys.delete(username);
        }
        PlatformUserStore.PlatformUser updated = userStore.findByUsername(username).orElseThrow();
        objectTreeService.syncUser(updated);
        updated = userStore.findByUsername(username).orElse(updated);
        if (objectManager.tree().findByPath(updated.objectPath()).isPresent()) {
            objectManager.updateInfo(updated.objectPath(), resolvedDisplayName, "username=" + username);
        }
        String legacyPath = LEGACY_USERS_PATH_PREFIX + updated.username();
        if (!legacyPath.equals(updated.objectPath())
                && objectManager.tree().findByPath(legacyPath).isPresent()) {
            objectManager.delete(legacyPath);
        }
        return toSummary(updated);
    }

    @Transactional
    public Map<String, Object> updateTimeZone(String username, String timeZone) {
        String normalized = PlatformTimeZones.normalize(timeZone);
        PlatformUserStore.PlatformUser user = userStore.findByUsername(normalizeUsername(username))
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + username));
        userStore.updateTimeZone(user.username(), normalized);
        objectTreeService.syncUser(userStore.findByUsername(user.username()).orElseThrow());
        return Map.of("username", user.username(), "timeZone", normalized);
    }

    public Optional<String> findTimeZone(String username) {
        return userStore.findByUsername(normalizeUsername(username))
                .map(user -> PlatformTimeZones.normalizeOrDefault(user.timeZone()));
    }

    @Transactional
    public void setPassword(String username, String password) {
        setPassword(username, password, null);
    }

    @Transactional
    public void setPassword(String username, String password, Authentication authentication) {
        if (password == null || password.length() < 8) {
            throw new IllegalArgumentException("Password must be at least 8 characters");
        }
        if (userStore.findByUsername(username).isEmpty()) {
            throw new IllegalArgumentException("User not found: " + username);
        }
        requireSameTenantOrGlobalAdmin(username, authentication);
        userStore.updatePassword(username, passwordEncoder.encode(password));
    }

    @Transactional
    public void deleteUserIfPresent(String username) {
        String normalized = normalizeUsername(username);
        if (userStore.findByUsername(normalized).isPresent()) {
            deleteUser(normalized);
        }
    }

    @Transactional
    public void deleteUser(String username) {
        deleteUser(username, null);
    }

    @Transactional
    public void deleteUser(String username, Authentication authentication) {
        PlatformUserStore.PlatformUser user = userStore.findByUsername(username)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + username));
        requireSameTenantOrGlobalAdmin(user.username(), authentication);
        if (deserializeRoles(user.rolesJson()).contains(IspfRoles.ADMIN)
                && authentication != null
                && IspfRoles.isTenantAdmin(authentication)
                && !IspfRoles.isGlobalAdmin(authentication)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Cannot delete global admin users");
        }
        if (IspfRoles.ADMIN.equals(username)) {
            long adminCount = userStore.listAll().stream()
                    .filter(PlatformUserStore.PlatformUser::enabled)
                    .filter(u -> deserializeRoles(u.rolesJson()).contains(IspfRoles.ADMIN))
                    .count();
            if (adminCount <= 1) {
                throw new IllegalArgumentException("Cannot delete the last enabled admin user");
            }
        }
        userStore.delete(username);
        signatureKeys.delete(username);
        tenantScopeService.invalidateUserCache(username);
        if (objectManager.tree().findByPath(user.objectPath()).isPresent()) {
            objectManager.delete(user.objectPath());
        }
        String canonical = PlatformUserObjectTreeService.normalizeLegacyUserObjectPath(user.username(), user.objectPath());
        if (canonical != null && !canonical.equals(user.objectPath())
                && objectManager.tree().findByPath(canonical).isPresent()) {
            objectManager.delete(canonical);
        }
        String legacyPath = LEGACY_USERS_PATH_PREFIX + user.username();
        if (!legacyPath.equals(user.objectPath())
                && objectManager.tree().findByPath(legacyPath).isPresent()) {
            objectManager.delete(legacyPath);
        }
    }

    @Transactional
    public void syncVariableFromObject(String objectPath, String variableName, DataRecord value) {
        if (!objectPath.startsWith(USERS_PATH_PREFIX)) {
            return;
        }
        String username = objectPath.substring(USERS_PATH_PREFIX.length());
        PlatformUserStore.PlatformUser user = userStore.findByUsername(username)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + username));
        String fieldValue = readStringField(value);
        switch (variableName) {
            case "roles" -> {
                List<String> roles = parseRolesField(fieldValue);
                validateRoles(roles);
                userStore.updateProfile(user.username(), user.displayName(), serializeRoles(roles), user.enabled());
            }
            case "enabled" -> {
                boolean enabled = Boolean.parseBoolean(fieldValue);
                userStore.updateProfile(user.username(), user.displayName(), user.rolesJson(), enabled);
                if (!enabled) {
                    signatureKeys.delete(user.username());
                }
            }
            case "displayName" -> userStore.updateProfile(
                    user.username(),
                    fieldValue,
                    user.rolesJson(),
                    user.enabled()
            );
            case "autoStartEnabled" -> {
                boolean enabledAutoStart = Boolean.parseBoolean(fieldValue);
                String app = user.autoStartApp();
                if (enabledAutoStart && (app == null || app.isBlank())) {
                    throw new IllegalArgumentException("autoStartApp must be set before enabling auto start");
                }
                userStore.updateAutoStart(user.username(), enabledAutoStart, app);
            }
            case "autoStartApp" -> {
                String app = normalizeAutoStartApp(fieldValue, user.autoStartEnabled());
                userStore.updateAutoStart(user.username(), user.autoStartEnabled(), app);
            }
            case "timeZone" -> userStore.updateTimeZone(
                    user.username(),
                    PlatformTimeZones.normalize(fieldValue)
            );
            default -> {
                return;
            }
        }
        objectTreeService.syncUser(userStore.findByUsername(username).orElseThrow());
    }

    public List<Map<String, Object>> listUsers() {
        return listUsers(null);
    }

    public List<Map<String, Object>> listUsers(Authentication authentication) {
        if (authentication != null
                && IspfRoles.isTenantAdmin(authentication)
                && !IspfRoles.isGlobalAdmin(authentication)) {
            String tenantId = requireCallerTenantId(authentication);
            return userStore.listAll().stream()
                    .filter(user -> tenantId.equals(
                            tenantStore.findTenantIdForUser(user.username()).orElse(null)
                    ))
                    .map(this::toSummary)
                    .toList();
        }
        return userStore.listAll().stream().map(this::toSummary).toList();
    }

    public boolean isSecurityUserPath(String path) {
        return path != null && (
                path.startsWith(USERS_PATH_PREFIX)
                        || path.contains(".platform.security.users.")
        );
    }

    public String usernameFromPath(String path) {
        if (path.startsWith(USERS_PATH_PREFIX)) {
            return path.substring(USERS_PATH_PREFIX.length());
        }
        return path.substring(path.lastIndexOf('.') + 1);
    }

    private String requireCallerTenantId(Authentication authentication) {
        return tenantScopeService.resolveTenantId(authentication)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "Tenant admin requires tenant_id assignment"
                ));
    }

    private void requireSameTenantOrGlobalAdmin(String username, Authentication authentication) {
        if (authentication == null || IspfRoles.isGlobalAdmin(authentication)) {
            return;
        }
        if (!IspfRoles.isTenantAdmin(authentication)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "User admin access required");
        }
        String callerTenant = requireCallerTenantId(authentication);
        String targetTenant = tenantStore.findTenantIdForUser(username).orElse(null);
        if (!callerTenant.equals(targetTenant)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Cross-tenant user access denied");
        }
    }

    private static void forbidGlobalAdminWithTenant(List<String> roles, String tenantId) {
        if (tenantId != null && !tenantId.isBlank() && roles != null && roles.contains(IspfRoles.ADMIN)) {
            throw new IllegalArgumentException(
                    "admin role with non-null tenant_id is forbidden; global admin must have tenant_id NULL"
            );
        }
    }

    private Map<String, Object> toSummary(PlatformUserStore.PlatformUser user) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("username", user.username());
        summary.put("displayName", user.displayName());
        summary.put("roles", deserializeRoles(user.rolesJson()));
        summary.put("enabled", user.enabled());
        summary.put("timeZone", PlatformTimeZones.normalizeOrDefault(user.timeZone()));
        summary.put("autoStartEnabled", user.autoStartEnabled());
        if (user.autoStartApp() != null && !user.autoStartApp().isBlank()) {
            summary.put("autoStartApp", user.autoStartApp());
        }
        summary.put("objectPath", PlatformUserObjectTreeService.normalizeLegacyUserObjectPath(
                user.username(),
                user.objectPath()
        ));
        tenantStore.findTenantIdForUser(user.username()).ifPresent(tenantId -> summary.put("tenantId", tenantId));
        summary.put("createdAt", user.createdAt().toString());
        summary.put("updatedAt", user.updatedAt().toString());
        return summary;
    }

    private static String normalizeUsername(String username) {
        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException("Username is required");
        }
        String normalized = username.trim().toLowerCase(Locale.ROOT);
        if (!normalized.matches("[a-z0-9._-]{2,64}")) {
            throw new IllegalArgumentException("Invalid username format");
        }
        return normalized;
    }

    private void validateRoles(List<String> roles) {
        roleService.validateRoleNames(roles);
    }

    private String serializeRoles(List<String> roles) {
        try {
            return objectMapper.writeValueAsString(roles);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize roles", ex);
        }
    }

    private List<String> deserializeRoles(String json) {
        return StoredRolesJson.read(objectMapper, json);
    }

    private List<String> parseRolesField(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("roles cannot be empty");
        }
        List<String> roles = new ArrayList<>();
        for (String part : value.split(",")) {
            String role = part.trim().toLowerCase(Locale.ROOT);
            if (!role.isBlank()) {
                roles.add(role);
            }
        }
        validateRoles(roles);
        return roles;
    }

    private static String normalizeAutoStartApp(String autoStartApp, boolean autoStartEnabled) {
        if (autoStartApp == null) {
            return null;
        }
        String normalized = autoStartApp.trim();
        if (normalized.isEmpty()) {
            return null;
        }
        if (!normalized.matches("[a-z0-9._-]{1,64}")) {
            throw new IllegalArgumentException("Invalid autoStartApp format");
        }
        return normalized;
    }

    private static String readStringField(DataRecord value) {
        if (value == null || value.rows().isEmpty()) {
            return "";
        }
        Map<String, Object> row = value.rows().getFirst();
        if (row.containsKey("value")) {
            return String.valueOf(row.get("value"));
        }
        return row.values().stream().findFirst().map(String::valueOf).orElse("");
    }

    public record AuthenticatedUser(
            String username,
            String displayName,
            List<String> roles,
            String uiPackAppId
    ) {
        public AuthenticatedUser(String username, String displayName, List<String> roles) {
            this(username, displayName, roles, null);
        }
    }
}
