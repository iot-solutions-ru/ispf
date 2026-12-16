package com.ispf.plugin.sim.experiment;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Specification for Monte Carlo, variation, or paired CRN comparison. */
public final class ExperimentSpec {

    private final Map<String, Double> baseParams;
    private final long baseSeed;
    private final SeedPolicy seedPolicy;
    private final StopRule stopRule;
    private final String primaryKpi;
    private final double ciHalfWidthTarget;
    private final int minReplications;
    private final int maxReplications;
    private final List<String> kpiNames;
    private final List<ExperimentFactor> factors;
    /** When true, Monte Carlo / CRN paired replications fan out on {@link java.util.concurrent.ForkJoinPool#commonPool()}. */
    private final boolean useParallel;

    private ExperimentSpec(Builder b) {
        this.baseParams = Map.copyOf(b.baseParams);
        this.baseSeed = b.baseSeed;
        this.seedPolicy = b.seedPolicy;
        this.stopRule = b.stopRule;
        this.primaryKpi = b.primaryKpi;
        this.ciHalfWidthTarget = b.ciHalfWidthTarget;
        this.minReplications = b.minReplications;
        this.maxReplications = b.maxReplications;
        this.kpiNames = b.kpiNames == null ? List.of() : List.copyOf(b.kpiNames);
        this.factors = b.factors == null ? List.of() : List.copyOf(b.factors);
        this.useParallel = b.useParallel;
        if (minReplications < 1) {
            throw new IllegalArgumentException("minReplications must be >= 1");
        }
        if (maxReplications < minReplications) {
            throw new IllegalArgumentException("maxReplications must be >= minReplications");
        }
        if (stopRule == StopRule.CI_HALFWIDTH && (primaryKpi == null || primaryKpi.isBlank())) {
            throw new IllegalArgumentException("primaryKpi is required for CI_HALFWIDTH");
        }
        if (stopRule == StopRule.CI_HALFWIDTH && !kpiNames.isEmpty() && !kpiNames.contains(primaryKpi)) {
            throw new IllegalArgumentException("primaryKpi must be included in kpiNames when kpiNames is specified");
        }
    }

    public Map<String, Double> baseParams() {
        return baseParams;
    }

    public long baseSeed() {
        return baseSeed;
    }

    public SeedPolicy seedPolicy() {
        return seedPolicy;
    }

    public StopRule stopRule() {
        return stopRule;
    }

    public String primaryKpi() {
        return primaryKpi;
    }

    public double ciHalfWidthTarget() {
        return ciHalfWidthTarget;
    }

    public int minReplications() {
        return minReplications;
    }

    public int maxReplications() {
        return maxReplications;
    }

    public List<String> kpiNames() {
        return kpiNames;
    }

    public List<ExperimentFactor> factors() {
        return factors;
    }

    public boolean useParallel() {
        return useParallel;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Fixed-replication Monte Carlo defaults. */
    public static ExperimentSpec fixedMonteCarlo(int replications, long baseSeed) {
        return builder()
                .baseSeed(baseSeed)
                .stopRule(StopRule.FIXED)
                .minReplications(replications)
                .maxReplications(replications)
                .build();
    }

    public static final class Builder {
        private Map<String, Double> baseParams = Map.of();
        private long baseSeed = 1L;
        private SeedPolicy seedPolicy = SeedPolicy.INDEPENDENT;
        private StopRule stopRule = StopRule.FIXED;
        private String primaryKpi = "sojourn.mean";
        private double ciHalfWidthTarget = 0.05;
        private int minReplications = 10;
        private int maxReplications = 10;
        private List<String> kpiNames;
        private List<ExperimentFactor> factors;
        private boolean useParallel;

        public Builder baseParams(Map<String, Double> baseParams) {
            this.baseParams = baseParams != null ? new LinkedHashMap<>(baseParams) : Map.of();
            return this;
        }

        public Builder baseSeed(long baseSeed) {
            this.baseSeed = baseSeed;
            return this;
        }

        public Builder seedPolicy(SeedPolicy seedPolicy) {
            this.seedPolicy = seedPolicy != null ? seedPolicy : SeedPolicy.INDEPENDENT;
            return this;
        }

        public Builder stopRule(StopRule stopRule) {
            this.stopRule = stopRule != null ? stopRule : StopRule.FIXED;
            return this;
        }

        public Builder primaryKpi(String primaryKpi) {
            if (primaryKpi == null) {
                // Omitted: keep default (sojourn.mean).
                return this;
            }
            if (primaryKpi.isBlank()) {
                throw new IllegalArgumentException("primaryKpi must not be blank");
            }
            this.primaryKpi = primaryKpi;
            return this;
        }

        public Builder ciHalfWidthTarget(double ciHalfWidthTarget) {
            this.ciHalfWidthTarget = ciHalfWidthTarget;
            return this;
        }

        public Builder minReplications(int minReplications) {
            this.minReplications = minReplications;
            return this;
        }

        public Builder maxReplications(int maxReplications) {
            this.maxReplications = maxReplications;
            return this;
        }

        public Builder kpiNames(List<String> kpiNames) {
            this.kpiNames = kpiNames;
            return this;
        }

        public Builder factors(List<ExperimentFactor> factors) {
            this.factors = factors;
            return this;
        }

        public Builder useParallel(boolean useParallel) {
            this.useParallel = useParallel;
            return this;
        }

        public ExperimentSpec build() {
            return new ExperimentSpec(this);
        }
    }
}