package com.ispf.server.license;

import com.ispf.server.config.CommercialLicenseProperties;

public record PlatformLicenseInfo(
        String installationId,
        boolean enforce,
        String mode,
        String tier,
        String expiresAt,
        boolean valid,
        String message,
        boolean requireSignedBundles,
        boolean publicKeyConfigured
) {
    public static PlatformLicenseInfo from(
            InstallationIdService installationIdService,
            CommercialLicenseProperties properties,
            PlatformLicenseStatus status
    ) {
        String publicKeyPem = properties.getPublicKeyPem();
        return new PlatformLicenseInfo(
                installationIdService.ensureInstallationId(),
                properties.isEnforce(),
                status.mode(),
                status.tier(),
                status.expiresAt(),
                status.valid(),
                status.message(),
                properties.isRequireSignedBundles(),
                publicKeyPem != null && !publicKeyPem.isBlank()
        );
    }
}
