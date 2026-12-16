package com.ispf.server.api;

import com.ispf.server.application.uipack.UiPackPartnerLoginGuard;
import com.ispf.server.application.uipack.UiPackSupport;
import com.ispf.server.application.script.Ed25519FunctionSignatureVerifier;
import com.ispf.server.audit.AuditEventService;
import com.ispf.server.security.LoginAttemptLimiter;
import com.ispf.server.security.PlatformUserService;
import com.ispf.server.security.UiPackScopedAccessFilter;
import com.ispf.server.security.UiPackScopedAuthority;
import com.ispf.server.config.IspfSecurityProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import java.util.Locale;
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final PlatformUserService userService;
    private final IspfSecurityProperties securityProperties;
    private final Environment environment;
    private final String oauthIssuerUri;
    private final AuditEventService auditEventService;
    private final LoginAttemptLimiter loginAttemptLimiter;
    private final UiPackPartnerLoginGuard uiPackPartnerLoginGuard;
    private final Ed25519FunctionSignatureVerifier signatureVerifier;

    public AuthController(
            PlatformUserService userService,
            IspfSecurityProperties securityProperties,
            Environment environment,
            @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri:}") String oauthIssuerUri,
            AuditEventService auditEventService,
            LoginAttemptLimiter loginAttemptLimiter,
            UiPackPartnerLoginGuard uiPackPartnerLoginGuard,
            Ed25519FunctionSignatureVerifier signatureVerifier
    ) {
        this.userService = userService;
        this.securityProperties = securityProperties;
        this.environment = environment;
        this.oauthIssuerUri = oauthIssuerUri;
        this.auditEventService = auditEventService;
        this.loginAttemptLimiter = loginAttemptLimiter;
        this.uiPackPartnerLoginGuard = uiPackPartnerLoginGuard;
        this.signatureVerifier = signatureVerifier;
    }

    @GetMapping("/config")
    public Map<String, Object> config() {
        boolean localProfile = environment.acceptsProfiles(Profiles.of("local", "test"));
        Map<String, Object> response = new LinkedHashMap<>();
        if (localProfile) {
            response.put("mode", "local");
            response.put("localLoginEnabled", securityProperties.isTokenAuthEnabled());
        } else {
            response.put("mode", "oidc");
            response.put("localLoginEnabled", false);
            Map<String, Object> oidc = new LinkedHashMap<>();
            oidc.put("issuer", oauthIssuerUri);
            oidc.put("clientId", securityProperties.getOidcClientId());
            response.put("oidc", oidc);
        }
        response.put("mfaEnabled", securityProperties.getMfa().isEnabled());
        response.put("mfaRequiredForAdmin", securityProperties.getMfa().isRequiredForAdmin());
        boolean setupRequired = localProfile
                && !securityProperties.isSeedDefaultUsers()
                && !userService.hasAnyUsers();
        response.put("setupRequired", setupRequired);
        response.put("seedDefaultUsers", securityProperties.isSeedDefaultUsers());
        return response;
    }

    /**
     * First-run password setup for hardened portable / bundled-JRE installs.
     * Available only when default users are not seeded and {@code platform_users} is empty.
     */
    @PostMapping("/setup")
    public Map<String, Object> setup(@Valid @RequestBody SetupRequest request) {
        boolean localProfile = environment.acceptsProfiles(Profiles.of("local", "test"));
        if (!localProfile || securityProperties.isSeedDefaultUsers()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Setup endpoint not available");
        }
        try {
            Map<String, Object> created = userService.completeFirstRunSetup(
                    request.username(),
                    request.displayName(),
                    request.password()
            );
            auditEventService.log(
                    "security",
                    "first_run_setup",
                    String.valueOf(created.getOrDefault("username", "admin")),
                    "user",
                    String.valueOf(created.getOrDefault("username", "admin")),
                    Map.of()
            );
            return created;
        } catch (IllegalStateException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, ex.getMessage(), ex);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }

    @PostMapping("/login")
    public Map<String, Object> login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse
    ) {
        uiPackPartnerLoginGuard.rejectIfPartnerPack(httpRequest);
        String username = request.username().trim().toLowerCase(Locale.ROOT);
        String clientIp = clientIp(httpRequest);
        try {
            loginAttemptLimiter.checkAllowed(username, clientIp);
            Map<String, Object> response = userService.login(
                    request.username(),
                    request.password(),
                    request.totpCode()
            );
            loginAttemptLimiter.recordSuccess(username, clientIp);
            auditEventService.logLoginSuccess(username);
            // Drop partner pack context after a successful (non-partner) console login.
            clearUiPackContextCookie(httpResponse);
            return response;
        } catch (LoginAttemptLimiter.LoginLockedException ex) {
            auditEventService.logLoginFailure(username);
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, ex.getMessage(), ex);
        } catch (IllegalArgumentException ex) {
            loginAttemptLimiter.recordFailure(username, clientIp);
            auditEventService.logLoginFailure(username);
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, ex.getMessage(), ex);
        }
    }

    @PostMapping("/logout")
    public Map<String, Object> logout(HttpServletRequest request) {
        String token = extractBearerToken(request);
        userService.logout(token);
        return Map.of("status", "logged-out");
    }

    @GetMapping("/me")
    public Map<String, Object> me(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            return Map.of("authenticated", false, "roles", List.of());
        }
        List<String> roles = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .map(auth -> auth.startsWith("ROLE_") ? auth.substring(5) : auth)
                .toList();
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("authenticated", true);
        response.put("principal", authentication.getName());
        response.put("roles", roles);
        String uiPackAppId = UiPackScopedAccessFilter.uiPackAppId(authentication);
        if (uiPackAppId != null) {
            response.put(UiPackScopedAuthority.CLAIM, uiPackAppId);
        }
        userService.findTimeZone(authentication.getName())
                .ifPresent(timeZone -> response.put("timeZone", timeZone));
        return response;
    }

    @PutMapping("/me/timezone")
    public Map<String, Object> updateMyTimeZone(
            Authentication authentication,
            @Valid @RequestBody UpdateTimeZoneRequest request
    ) {
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Not authenticated");
        }
        try {
            return userService.updateTimeZone(authentication.getName(), request.timeZone());
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }

    private static String extractBearerToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            return header.substring("Bearer ".length()).trim();
        }
        return null;
    }

    private static void clearUiPackContextCookie(HttpServletResponse response) {
        response.addHeader(
                "Set-Cookie",
                UiPackSupport.CONTEXT_COOKIE + "=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax"
        );
    }

    /**
     * XFF is honored only when the direct peer is a configured trusted proxy; otherwise the
     * peer address is used so attackers cannot rotate XFF to evade {@link LoginAttemptLimiter}.
     */
    private String clientIp(HttpServletRequest request) {
        String remoteAddr = request.getRemoteAddr();
        if (remoteAddr == null || !isTrustedProxy(remoteAddr)) {
            return remoteAddr;
        }
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            int comma = forwarded.indexOf(',');
            return (comma >= 0 ? forwarded.substring(0, comma) : forwarded).trim();
        }
        return remoteAddr;
    }

    private boolean isTrustedProxy(String remoteAddr) {
        for (String trusted : securityProperties.getTrustedProxyIps()) {
            if (trusted != null && trusted.trim().equals(remoteAddr)) {
                return true;
            }
        }
        return false;
    }

    @PutMapping("/signature-key")
    public Map<String, Object> enrollSignatureKey(
            @Valid @RequestBody SignatureKeyRequest request,
            Authentication authentication
    ) {
        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication instanceof org.springframework.security.authentication.AnonymousAuthenticationToken
                || authentication.getName() == null
                || authentication.getName().isBlank()
                || "anonymousUser".equals(authentication.getName())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "authentication required");
        }
        try {
            signatureVerifier.enroll(authentication.getName(), request.publicKey());
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        }
        auditEventService.log(
                "security",
                "signature_key_enrolled",
                authentication.getName(),
                "user",
                authentication.getName(),
                java.util.Map.of()
        );
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("username", authentication.getName());
        response.put("enrolled", true);
        return response;
    }

    public record LoginRequest(@NotBlank String username, @NotBlank String password, String totpCode) {
    }

    public record SetupRequest(String username, String displayName, @NotBlank String password) {
    }

    public record UpdateTimeZoneRequest(@NotBlank String timeZone) {
    }

    public record SignatureKeyRequest(@NotBlank String publicKey) {
    }
}
