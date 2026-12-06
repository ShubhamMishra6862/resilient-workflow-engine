package com.flowlab.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;

@Configuration
@EnableAsync
public class AsyncConfig {

    /**
     * Dedicated thread pool for asynchronous workflow step execution.
     * Referenced by @Async("workflowStepExecutor") on WorkflowEngine.executeStepAsync(...).
     * Keeps step execution off the calling/request threads so retries and crash recovery
     * never block HTTP workers.
     */
    @Bean(name = "workflowStepExecutor")
    public Executor workflowStepExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(8);
        executor.setQueueCapacity(200);
        executor.setThreadNamePrefix("workflowStepExecutor-");
        executor.initialize();
        return executor;
    }
}
