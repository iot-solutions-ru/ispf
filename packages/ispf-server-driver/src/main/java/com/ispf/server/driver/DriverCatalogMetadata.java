package com.ispf.server.driver;

import com.ispf.driver.DriverMaturity;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Public read-only view of compiled driver maturity, capability, and evidence registries.
 */
public final class DriverCatalogMetadata {

    private DriverCatalogMetadata() {
    }

    public static Set<String> matrixDriverIds() {
        return DriverProductionMatrix.entries().keySet();
    }

    public static Set<String> protocolStubIds() {
        return DriverProductionMatrix.protocolStubIds();
    }

    public static DriverMaturity resolveMaturity(String driverId) {
        return DriverMaturityRegistry.resolve(driverId);
    }

    public static Set<String> resolveCapabilities(String driverId) {
        return DriverCapabilityRegistry.resolve(driverId);
    }

    public static DriverEvidence resolveEvidence(String driverId) {
        return DriverEvidenceRegistry.resolve(driverId);
    }

    /** Gradle module of the interop-lab fixture declared for the driver in the matrix, if any. */
    public static Optional<String> interopGradleModule(String driverId) {
        return DriverProductionMatrix.resolveInteropGradleModule(driverId);
    }

    public static List<String> top10Industrial() {
        return DriverProductionMatrix.TOP_10_INDUSTRIAL;
    }

    public static List<String> top20Industrial() {
        return DriverProductionMatrix.TOP_20_INDUSTRIAL;
    }
}
