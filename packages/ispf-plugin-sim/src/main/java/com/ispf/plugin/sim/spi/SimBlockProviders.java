package com.ispf.plugin.sim.spi;

import java.util.ArrayList;
import java.util.List;
import java.util.ServiceLoader;

/** Loads {@link SimBlockProvider} implementations via {@link ServiceLoader}. */
public final class SimBlockProviders {

    private SimBlockProviders() {
    }

    public static List<SimBlockProvider> load() {
        return load(SimBlockProvider.class.getClassLoader());
    }

    public static List<SimBlockProvider> load(ClassLoader classLoader) {
        List<SimBlockProvider> providers = new ArrayList<>();
        for (SimBlockProvider provider : ServiceLoader.load(SimBlockProvider.class, classLoader)) {
            providers.add(provider);
        }
        return List.copyOf(providers);
    }
}
