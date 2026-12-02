package com.ispf.server.tenant;

import com.ispf.core.object.ObjectTreeTenantContext;
import jakarta.annotation.PreDestroy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskDecorator;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.servlet.config.annotation.AsyncSupportConfigurer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Carries the request's object-tree scope into Spring MVC async processing ({@code Callable},
 * {@code WebAsyncTask}) and, through the {@link TaskDecorator} bean, into Spring Boot's
 * {@code applicationTaskExecutor} ({@code @Async}). Background schedulers deliberately do not use it: their
 * tasks run for an owner object, not for a request.
 */
@Configuration
public class TenantScopeAsyncConfiguration implements WebMvcConfigurer {

    private final TaskDecorator decorator = ObjectTreeTenantContext::wrap;
    private ThreadPoolTaskExecutor mvcAsyncExecutor;

    @Bean
    public TaskDecorator tenantScopeTaskDecorator() {
        return decorator;
    }

    @Override
    public void configureAsyncSupport(AsyncSupportConfigurer configurer) {
        mvcAsyncExecutor = new ThreadPoolTaskExecutor();
        mvcAsyncExecutor.setThreadNamePrefix("mvc-async-");
        mvcAsyncExecutor.setCorePoolSize(4);
        mvcAsyncExecutor.setMaxPoolSize(32);
        mvcAsyncExecutor.setQueueCapacity(256);
        mvcAsyncExecutor.setTaskDecorator(decorator);
        mvcAsyncExecutor.initialize();
        configurer.setTaskExecutor(mvcAsyncExecutor);
    }

    @PreDestroy
    void shutdown() {
        if (mvcAsyncExecutor != null) {
            mvcAsyncExecutor.shutdown();
        }
    }
}
