package com.ispf.server.config;

import com.ispf.expression.BindingExpressionEvaluator;
import com.ispf.expression.PlatformBindingRegistry;
import com.ispf.server.object.ObjectBindingStatePort;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

@Configuration
public class BindingStateConfig {

    /**
     * Static on purpose: {@link PlatformBindingRegistry} is process-global, and several Spring contexts can live in
     * one JVM (cached test contexts, @DirtiesContext). The stack lets a closing context hand the registry back to the
     * context that is still alive instead of leaving it pointing at a closed one. Do not "simplify" it to a field.
     */
    private static final List<ObjectBindingStatePort> ACTIVE_PORTS = new CopyOnWriteArrayList<>();

    private final ObjectBindingStatePort objectBindingStatePort;

    public BindingStateConfig(ObjectBindingStatePort objectBindingStatePort) {
        this.objectBindingStatePort = objectBindingStatePort;
    }

    @Bean
    BindingExpressionEvaluator bindingExpressionEvaluator() {
        return new BindingExpressionEvaluator();
    }

    @PostConstruct
    void wireBindingStatePort() {
        ACTIVE_PORTS.add(objectBindingStatePort);
        PlatformBindingRegistry.setBindingStatePort(objectBindingStatePort);
    }

    @PreDestroy
    void unwireBindingStatePort() {
        ACTIVE_PORTS.remove(objectBindingStatePort);
        PlatformBindingRegistry.setBindingStatePort(
                ACTIVE_PORTS.isEmpty() ? null : ACTIVE_PORTS.getLast()
        );
    }
}
