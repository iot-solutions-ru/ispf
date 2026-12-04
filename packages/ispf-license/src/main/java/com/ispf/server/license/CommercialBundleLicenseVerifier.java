package com.ispf.server.license;

import com.ispf.server.config.CommercialLicenseProperties;
import com.ispf.server.platform.update.PlatformVersionSupport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.info.BuildProperties;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

@Service
public class CommercialBundleLicenseVerifier {

    private static final Logger log = LoggerFactory.getLogger(CommercialBundleLicenseVerifier.class);
    private static final String NO_PUBLIC_KEY_HINT =
            "; this server has no ispf.license.public-key-pem, so no bundle can be verified. "
                    + "Set ISPF_LICENSE_PUBLIC_KEY_PEM (single-line PEM) "
                    + "or set ISPF_LICENSE_REQUIRE_SIGNED_BUNDLES=false.";

    private final CommercialLicenseProperties properties;
    private final InstallationIdService installationIdService;
    private final ObjectMapper objectMapper;
    private final Optional<BuildProperties> buildProperties;

    public CommercialBundleLicenseVerifier(
            CommercialLicenseProperties properties,
            InstallationIdService installationIdService,
            ObjectMapper objectMapper,
            Optional<BuildProperties> buildProperties
    ) {
        this.properties = properties;
        this.installationIdService = installationIdService;
        this.objectMapper = objectMapper;
        this.buildProperties = buildProperties;
    }

    public void verifyOrWarn(String appId, Object manifest) {
        verifyOrWarn(appId, manifest, false);
    }

    public void verifyOrWarn(String appId, Object manifest, boolean trustedMarketplaceFreeInstall) {
        Map<String, Object> root = objectMapper.convertValue(manifest, Map.class);
        Object licenseRaw = root.get("license");
        if (licenseRaw == null) {
            if (properties.isRequireSignedBundles() && !trustedMarketplaceFreeInstall) {
                throw new CommercialLicenseException(signedBundleRequiredMessage());
            }
            return;
        }
        @SuppressWarnings("unchecked")
        BundleLicenseClaims claims = BundleLicenseClaims.fromMap((Map<String, Object>) licenseRaw);
        if (claims == null) {
            if (properties.isRequireSignedBundles()) {
                throw new CommercialLicenseException(incompleteLicenseMessage());
            }
            return;
        }
        try {
            verify(appId, manifest, claims);
        } catch (CommercialLicenseException ex) {
            if (properties.isEnforce() || properties.isRequireSignedBundles()) {
                throw ex;
            }
            log.warn("Commercial bundle license check failed (enforce=false): {}", ex.getMessage());
        }
    }

    public void verifyForValidation(String appId, Object manifest) {
        Map<String, Object> root = objectMapper.convertValue(manifest, Map.class);
        Object licenseRaw = root.get("license");
        if (licenseRaw == null) {
            if (properties.isRequireSignedBundles()) {
                throw new CommercialLicenseException(signedBundleRequiredMessage());
            }
            return;
        }
        @SuppressWarnings("unchecked")
        BundleLicenseClaims claims = BundleLicenseClaims.fromMap((Map<String, Object>) licenseRaw);
        if (claims == null) {
            if (properties.isRequireSignedBundles()) {
                throw new CommercialLicenseException(incompleteLicenseMessage());
            }
            return;
        }
        verify(appId, manifest, claims);
    }

    void verify(String appId, Object manifest, BundleLicenseClaims claims) {
        requireField(claims.bundleId(), "bundleId");
        requireField(claims.minPlatformVersion(), "minPlatformVersion");
        requireField(claims.installationId(), "installationId");
        requireField(claims.contentSha256(), "contentSha256");
        requireField(claims.expiresAt(), "expiresAt");
        requireField(claims.signature(), "signature");

        if (!claims.bundleId().equals(appId)) {
            throw new CommercialLicenseException("License bundleId mismatch: expected " + appId);
        }

        String computedHash = BundleManifestCanonicalizer.contentSha256(manifest, objectMapper);
        if (!computedHash.equalsIgnoreCase(claims.contentSha256())) {
            throw new CommercialLicenseException("License contentSha256 mismatch");
        }

        String currentInstallation = installationIdService.currentInstallationId();
        if (!claims.installationId().equalsIgnoreCase(currentInstallation)) {
            throw new CommercialLicenseException("License installationId mismatch");
        }

        Instant expiry = Instant.parse(claims.expiresAt());
        if (Instant.now().isAfter(expiry)) {
            throw new CommercialLicenseException("License expired at " + claims.expiresAt());
        }

        String platformVersion = PlatformVersionSupport.currentVersion(buildProperties);
        if (PlatformVersionSupport.compare(platformVersion, claims.minPlatformVersion()) < 0) {
            throw new CommercialLicenseException(
                    "Platform version " + platformVersion + " below minPlatformVersion "
                            + claims.minPlatformVersion()
            );
        }

        String publicKeyPem = properties.getPublicKeyPem();
        if (publicKeyPem == null || publicKeyPem.isBlank()) {
            String message = "ispf.license.public-key-pem is not configured";
            if (properties.isRequireSignedBundles()) {
                message += NO_PUBLIC_KEY_HINT;
            }
            throw new CommercialLicenseException(message);
        }

        String payload = BundleManifestCanonicalizer.canonicalJson(
                Map.of(
                        "bundleId", claims.bundleId(),
                        "minPlatformVersion", claims.minPlatformVersion(),
                        "installationId", claims.installationId(),
                        "contentSha256", claims.contentSha256(),
                        "expiresAt", claims.expiresAt()
                )
        );
        LicensePublicKeySupport.verifyRsaSha256(payload, claims.signature(), publicKeyPem);
    }

    private String signedBundleRequiredMessage() {
        return "Bundle manifest must include a signed license block (ispf.license.require-signed-bundles=true)"
                + missingPublicKeyHint();
    }

    private String incompleteLicenseMessage() {
        return "Bundle license block is invalid or incomplete" + missingPublicKeyHint();
    }

    private String missingPublicKeyHint() {
        String pem = properties.getPublicKeyPem();
        return pem == null || pem.isBlank() ? NO_PUBLIC_KEY_HINT : "";
    }

    private static void requireField(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new CommercialLicenseException("License field missing: " + name);
        }
    }
}
