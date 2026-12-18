package com.ispf.server.sim;

import java.util.*;

final class DecisionAnalysis {
    private DecisionAnalysis() {}

    record Goal(String key, String direction, double target) {
        boolean met(double value) {
            return "MIN".equals(direction) ? value >= target : value <= target;
        }
    }
    record Trial(UUID id, long seed, Map<String, Double> values) {}
    record Alternative(String name, double cost, int extra, List<UUID> runs) {}
    record Row(Alternative option, List<Trial> trials, Map<String, Double> means, int hits,
               double rate, double lower95, double upper95, boolean feasible, double gap) {}

    static void require(boolean valid, String why) {
        if (!valid) throw new IllegalArgumentException(why);
    }

    static Row evaluate(Alternative option, List<Trial> trials, List<Goal> goals, double threshold) {
        require(!trials.isEmpty() && threshold > 0 && threshold <= 100, "Invalid sample or threshold");
        var means = new LinkedHashMap<String, Double>();
        int hits = 0;
        double gap = 0;
        int n = trials.size();
        for (var trial : trials) {
            boolean pass = true;
            for (var goal : goals) {
                Double value = trial.values().get(goal.key());
                require(value != null && Double.isFinite(value), "Missing KPI: " + goal.key());
                means.merge(goal.key(), value / n, Double::sum);
                if (!goal.met(value)) {
                    pass = false;
                    gap += Math.abs(value - goal.target()) / Math.max(1e-9, Math.abs(goal.target())) / n;
                }
            }
            if (pass) hits++;
        }
        // Wilson interval for the observed joint success proportion.
        double p = (double) hits / n, z = 1.959963984540054, z2 = z*z;
        double center = (p + z2 / (2*n)) / (1 + z2/n);
        double radius = z * Math.sqrt(p*(1-p)/n + z2/(4*n*n)) / (1 + z2/n);
        return new Row(option, trials, means, hits, 100.0*hits/n, Math.max(0,100*(center-radius)),
                Math.min(100,100*(center+radius)), 100.0*hits/n >= threshold, gap);
    }

    static Comparator<Row> order(Goal main) {
        return Comparator.comparing(Row::feasible).reversed()
                .thenComparingDouble(r -> r.feasible() ? 0 : -r.rate())
                .thenComparingDouble(r -> r.feasible() ? 0 : r.gap())
                .thenComparingDouble(r -> r.option().cost())
                .thenComparingInt(r -> r.option().extra())
                .thenComparingDouble(r -> -r.rate())
                .thenComparingDouble(r -> r.means().get(main.key()) * ("MIN".equals(main.direction()) ? -1 : 1));
    }
}
