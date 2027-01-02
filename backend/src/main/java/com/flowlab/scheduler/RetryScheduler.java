package com.flowlab.scheduler;

import com.flowlab.domain.StepExecution;
import com.flowlab.domain.StepStatus;
import com.flowlab.engine.WorkflowEngine;
import com.flowlab.repository.StepExecutionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Date;
import java.util.List;

/**
 * Event/timer-driven retry dispatch.
 *
 * <p>Instead of a background sweep that keeps polling the database for
 * {@code nextRetryAt <= now}, each scheduled retry arms an in-memory timer for its exact
 * due time. On startup, pending timers are re-armed from the database so restarts stay safe.
 */
@Component
public class RetryScheduler {

    private static final Logger log = LoggerFactory.getLogger(RetryScheduler.class);

    private final TaskScheduler taskScheduler;
    private final StepExecutionRepository stepRepository;
    private final WorkflowEngine workflowEngine;

    public RetryScheduler(
            TaskScheduler taskScheduler,
            StepExecutionRepository stepRepository,
            @Lazy WorkflowEngine workflowEngine
    ) {
        this.taskScheduler = taskScheduler;
        this.stepRepository = stepRepository;
        this.workflowEngine = workflowEngine;
    }

    /**
     * Arms a one-shot timer that re-dispatches the step when its backoff expires.
     * Past-due timestamps fire immediately.
     */
    public void scheduleRetry(String executionId, String stepName, Instant retryAt) {
        Instant now = Instant.now();
        Instant when = (retryAt != null && retryAt.isAfter(now)) ? retryAt : now;
        taskScheduler.schedule(() -> {
            log.info("[RETRY TIMER] Firing scheduled retry for step {} (execution {})", stepName, executionId);
            workflowEngine.executeStepAsync(executionId, stepName);
        }, Date.from(when));
    }

    /**
     * Re-arms timers for retries that were scheduled before the process restarted,
     * so in-flight backoffs survive a crash/restart.
     */
    @EventListener(ApplicationReadyEvent.class)
    @Transactional(readOnly = true)
    public void reloadPendingRetries() {
        List<StepExecution> pending = stepRepository.findPendingRetries(StepStatus.RETRY_SCHEDULED);
        if (!pending.isEmpty()) {
            log.info("[RETRY TIMER] Re-arming {} pending retry timer(s) after startup", pending.size());
        }
        for (StepExecution step : pending) {
            scheduleRetry(step.getExecution().getId(), step.getStepName(), step.getNextRetryAt());
        }
    }
}
