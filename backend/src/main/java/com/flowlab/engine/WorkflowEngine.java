package com.flowlab.engine;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowlab.domain.*;
import com.flowlab.repository.StepExecutionRepository;
import com.flowlab.repository.WorkflowDefinitionRepository;
import com.flowlab.repository.WorkflowExecutionRepository;
import com.flowlab.scheduler.RetryScheduler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;

@Service
public class WorkflowEngine {

    private static final Logger log = LoggerFactory.getLogger(WorkflowEngine.class);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final WorkflowDefinitionRepository definitionRepository;
    private final WorkflowExecutionRepository executionRepository;
    private final StepExecutionRepository stepRepository;
    private final StepRegistry stepRegistry;
    private final RetryPolicy retryPolicy;
    private final WorkflowEventService eventService;
    private final RetryScheduler retryScheduler;

    /**
     * Lazy self-reference so calls that rely on Spring proxies (@Async / @Transactional)
     * are actually dispatched asynchronously instead of running inline on the caller thread.
     */
    @Lazy
    @Autowired
    private WorkflowEngine self;

    @Value("${flowlab.lease.duration-seconds:30}")
    private long leaseDurationSeconds;

    public WorkflowEngine(
            WorkflowDefinitionRepository definitionRepository,
            WorkflowExecutionRepository executionRepository,
            StepExecutionRepository stepRepository,
            StepRegistry stepRegistry,
            RetryPolicy retryPolicy,
            WorkflowEventService eventService,
            @Lazy RetryScheduler retryScheduler
    ) {
        this.definitionRepository = definitionRepository;
        this.executionRepository = executionRepository;
        this.stepRepository = stepRepository;
        this.stepRegistry = stepRegistry;
        this.retryPolicy = retryPolicy;
        this.eventService = eventService;
        this.retryScheduler = retryScheduler;
    }

    /**
     * Starts a new workflow run from a registered definition.
     */
    @Transactional
    public WorkflowExecution startWorkflow(String workflowName, Map<String, Object> inputData) {
        WorkflowDefinition definition = definitionRepository.findByNameAndActiveTrue(workflowName)
                .orElseThrow(() -> new IllegalArgumentException("Active workflow definition not found: " + workflowName));

        List<String> stepNames = parseStepsJson(definition.getStepsJson());
        if (stepNames.isEmpty()) {
            throw new IllegalStateException("Workflow definition has no steps configured: " + workflowName);
        }

        String executionId = UUID.randomUUID().toString();

        // Every execution is identified by a business order id, which must be unique.
        Object rawOrderId = inputData != null ? inputData.get("orderId") : null;
        String orderId = rawOrderId != null ? String.valueOf(rawOrderId).trim() : "";
        if (orderId.isEmpty()) {
            orderId = "ORD-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        }
        if (executionRepository.existsByOrderId(orderId)) {
            throw new IllegalStateException("Order id already exists: " + orderId);
        }

        String contextJson = "{}";
        try {
            if (inputData != null && !inputData.isEmpty()) {
                contextJson = OBJECT_MAPPER.writeValueAsString(inputData);
            }
        } catch (Exception e) {
            log.error("Failed to serialize input data for execution {}", executionId, e);
        }

        WorkflowExecution execution = new WorkflowExecution(executionId, orderId, workflowName, definition, contextJson);
        execution.setStatus(WorkflowStatus.RUNNING);
        execution.setCurrentStepIndex(0);

        for (int i = 0; i < stepNames.size(); i++) {
            String sName = stepNames.get(i);
            String stepId = UUID.randomUUID().toString();
            StepExecution step = new StepExecution(stepId, execution, sName, i, 3);
            execution.addStep(step);
        }

        WorkflowExecution savedExecution = executionRepository.save(execution);

        eventService.logEvent(executionId, WorkflowEventType.WORKFLOW_STARTED, null,
                Map.of("workflowName", workflowName, "totalSteps", stepNames.size()));

        // Kick off the first step asynchronously once the execution is committed,
        // so the caller returns immediately and the UI can show the run right away.
        dispatchStepAfterCommit(executionId, stepNames.get(0));

        return savedExecution;
    }

    /**
     * Executes a single step asynchronously using a leased lock to prevent double-execution.
     */
    @Transactional
    @Async("workflowStepExecutor")
    public void executeStepAsync(String executionId, String stepName) {
        long startTime = System.currentTimeMillis();

        Optional<StepExecution> stepOpt = stepRepository.findByExecutionIdAndStepName(executionId, stepName);
        if (stepOpt.isEmpty()) {
            log.warn("Step not found: executionId={}, stepName={}", executionId, stepName);
            return;
        }

        StepExecution step = stepOpt.get();
        if (step.getStatus() == StepStatus.SUCCESS || step.getStatus() == StepStatus.COMPENSATED) {
            log.info("Step {} for execution {} is already in terminal state {}, skipping",
                    stepName, executionId, step.getStatus());
            return;
        }

        // Atomically claim lease in PostgreSQL / H2
        Instant now = Instant.now();
        Instant leaseExpiresAt = now.plusSeconds(leaseDurationSeconds);
        int claimed = stepRepository.claimStepLease(
                step.getId(),
                StepStatus.RUNNING,
                List.of(StepStatus.PENDING, StepStatus.RETRY_SCHEDULED),
                leaseExpiresAt,
                now
        );

        if (claimed == 0) {
            log.info("Failed to claim lease for step {} on execution {} (already claimed or in progress)",
                    stepName, executionId);
            return;
        }

        // Reload fresh step entity after claim
        step = stepRepository.findById(step.getId()).orElseThrow();
        WorkflowExecution execution = executionRepository.findById(executionId).orElseThrow();

        eventService.logEvent(executionId, WorkflowEventType.STEP_STARTED, stepName,
                Map.of("attempt", step.getAttemptCount(), "leaseExpiresAt", leaseExpiresAt.toString()));

        Optional<Step> stepBeanOpt = stepRegistry.getStep(stepName);
        if (stepBeanOpt.isEmpty()) {
            handleStepFailure(executionId, step, "No bean implementation found for step: " + stepName);
            return;
        }

        Step stepBean = stepBeanOpt.get();
        StepContext context = StepContext.fromJson(executionId, stepName, step.getAttemptCount(), execution.getContextJson());

        try {
            StepResult result = stepBean.execute(context);
            long durationMs = System.currentTimeMillis() - startTime;

            if (result.isSuccess()) {
                handleStepSuccess(executionId, step, result, durationMs, context);
            } else if (result.isRetry()) {
                handleStepRetry(executionId, step, result.getErrorMessage(), result.getRetryDelay());
            } else {
                // until maxAttempts is exhausted, and only then marked FAILED.
                handleStepRetry(executionId, step, result.getErrorMessage(), null);
            }
        } catch (Exception ex) {
            log.error("Unhandled exception in step {} for execution {}", stepName, executionId, ex);
            handleStepRetry(executionId, step, "Exception: " + ex.getMessage(), null);
        }
    }

    @Transactional
    public void handleStepSuccess(String executionId, StepExecution step, StepResult result, long durationMs, StepContext context) {
        Instant now = Instant.now();
        step.setStatus(StepStatus.SUCCESS);
        step.setCompletedAt(now);
        step.setDurationMs(durationMs);
        step.setError(null);
        step.setLeaseExpiresAt(null);
        stepRepository.save(step);

        // Update workflow execution context with output data
        WorkflowExecution execution = executionRepository.findById(executionId).orElseThrow();
        if (!result.getOutput().isEmpty()) {
            context.putAll(result.getOutput());
            execution.setContextJson(context.toJson());
        }

        eventService.logEvent(executionId, WorkflowEventType.STEP_COMPLETED, step.getStepName(),
                Map.of("durationMs", durationMs, "output", result.getOutput()));

        List<StepExecution> allSteps = stepRepository.findByExecutionIdOrderByStepIndexAsc(executionId);
        int nextIndex = step.getStepIndex() + 1;

        if (nextIndex < allSteps.size()) {
            StepExecution nextStep = allSteps.get(nextIndex);
            execution.setCurrentStepIndex(nextIndex);
            executionRepository.save(execution);
            log.info("Advancing workflow {} to next step: {}", executionId, nextStep.getStepName());
            dispatchStepAfterCommit(executionId, nextStep.getStepName());
        } else {
            execution.setStatus(WorkflowStatus.COMPLETED);
            executionRepository.save(execution);
            eventService.logEvent(executionId, WorkflowEventType.WORKFLOW_COMPLETED, null,
                    Map.of("totalSteps", allSteps.size(), "completedAt", now.toString()));
            log.info("Workflow {} COMPLETED successfully!", executionId);
        }
    }

    @Transactional
    public void handleStepRetry(String executionId, StepExecution step, String reason, Duration customDelay) {
        int currentAttempt = step.getAttemptCount();
        int maxAttempts = step.getMaxAttempts();

        if (retryPolicy.canRetry(currentAttempt, maxAttempts)) {
            Duration delay = customDelay != null ? customDelay : retryPolicy.calculateDelay(currentAttempt);
            Instant nextRetryAt = Instant.now().plus(delay);

            step.setStatus(StepStatus.RETRY_SCHEDULED);
            step.setNextRetryAt(nextRetryAt);
            step.setLeaseExpiresAt(null);
            step.setError(reason);
            stepRepository.save(step);

            eventService.logEvent(executionId, WorkflowEventType.STEP_RETRY_SCHEDULED, step.getStepName(),
                    Map.of("attempt", currentAttempt, "maxAttempts", maxAttempts,
                           "nextRetryAt", nextRetryAt.toString(), "reason", reason));

            // Arm a one-shot timer for the exact due time instead of relying on a DB poll.
            retryScheduler.scheduleRetry(executionId, step.getStepName(), nextRetryAt);

            log.warn("Step {} failed (attempt {}/{}). Retry scheduled at {}: {}",
                    step.getStepName(), currentAttempt, maxAttempts, nextRetryAt, reason);
        } else {
            log.error("Step {} exhausted all {} attempts. Marking as FAILED: {}",
                    step.getStepName(), maxAttempts, reason);
            handleStepFailure(executionId, step, "Exhausted all retries (" + maxAttempts + "): " + reason);
        }
    }

    @Transactional
    public void handleStepFailure(String executionId, StepExecution step, String reason) {
        step.setStatus(StepStatus.FAILED);
        step.setCompletedAt(Instant.now());
        step.setError(reason);
        step.setLeaseExpiresAt(null);
        stepRepository.save(step);

        eventService.logEvent(executionId, WorkflowEventType.STEP_FAILED, step.getStepName(),
                Map.of("error", reason));

        // Trigger SAGA backward compensation
        compensateWorkflow(executionId, reason);
    }

    /**
     * SAGA Backward Compensation.
     * Reverses all previously completed steps in reverse order.
     */
    public void compensateWorkflow(String executionId, String failureReason) {
        log.warn("Initiating SAGA compensation for execution {}. Reason: {}", executionId, failureReason);

        WorkflowExecution execution = executionRepository.findById(executionId).orElseThrow();
        execution.setStatus(WorkflowStatus.COMPENSATING);
        executionRepository.save(execution);

        eventService.logEvent(executionId, WorkflowEventType.COMPENSATION_STARTED, null,
                Map.of("reason", failureReason));

        List<StepExecution> steps = stepRepository.findByExecutionIdOrderByStepIndexAsc(executionId);

        // Reverse iterate over steps that completed successfully
        for (int i = steps.size() - 1; i >= 0; i--) {
            StepExecution s = steps.get(i);
            if (s.getStatus() == StepStatus.SUCCESS) {
                log.info("Compensating step {} for execution {}", s.getStepName(), executionId);
                Optional<Step> stepBeanOpt = stepRegistry.getStep(s.getStepName());
                if (stepBeanOpt.isPresent()) {
                    Step stepBean = stepBeanOpt.get();
                    StepContext context = StepContext.fromJson(executionId, s.getStepName(), s.getAttemptCount(), execution.getContextJson());
                    try {
                        stepBean.compensate(context);
                        s.setStatus(StepStatus.COMPENSATED);
                        stepRepository.save(s);
                        eventService.logEvent(executionId, WorkflowEventType.STEP_COMPENSATED, s.getStepName(), null);
                    } catch (Exception ex) {
                        log.error("Compensation failed for step {}", s.getStepName(), ex);
                    }
                }
            }
        }

        execution.setStatus(WorkflowStatus.COMPENSATED);
        executionRepository.save(execution);

        eventService.logEvent(executionId, WorkflowEventType.WORKFLOW_FAILED, null,
                Map.of("finalStatus", "COMPENSATED", "failureReason", failureReason));
        log.warn("SAGA compensation completed for execution {}", executionId);
    }

    /**
     * Manually retries a failed step from the UI.
     */
    @Transactional
    public void manualRetry(String executionId, String stepName) {
        StepExecution step = stepRepository.findByExecutionIdAndStepName(executionId, stepName)
                .orElseThrow(() -> new IllegalArgumentException("Step not found: " + stepName));

        step.setStatus(StepStatus.PENDING);
        step.setNextRetryAt(null);
        step.setError(null);
        step.setLeaseExpiresAt(null);
        stepRepository.save(step);

        WorkflowExecution execution = executionRepository.findById(executionId).orElseThrow();
        if (execution.getStatus() != WorkflowStatus.RUNNING) {
            execution.setStatus(WorkflowStatus.RUNNING);
            executionRepository.save(execution);
        }

        eventService.logEvent(executionId, WorkflowEventType.STEP_RECOVERED, stepName,
                Map.of("trigger", "MANUAL_RETRY"));

        dispatchStepAfterCommit(executionId, stepName);
    }

    /**
     * Dispatches a step to the async executor only after the current transaction commits.
     * This keeps the HTTP request non-blocking and guarantees the async worker sees committed state.
     */
    private void dispatchStepAfterCommit(String executionId, String stepName) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    self.executeStepAsync(executionId, stepName);
                }
            });
        } else {
            self.executeStepAsync(executionId, stepName);
        }
    }

    /**
     * Cancels an active workflow execution.
     */
    @Transactional
    public void cancelWorkflow(String executionId) {
        WorkflowExecution execution = executionRepository.findById(executionId)
                .orElseThrow(() -> new IllegalArgumentException("Execution not found: " + executionId));

        if (execution.getStatus().isTerminal()) {
            throw new IllegalStateException("Cannot cancel workflow in terminal state: " + execution.getStatus());
        }

        execution.setStatus(WorkflowStatus.CANCELLED);
        executionRepository.save(execution);

        eventService.logEvent(executionId, WorkflowEventType.WORKFLOW_CANCELLED, null,
                Map.of("cancelledAt", Instant.now().toString()));
    }

    /**
     * Simulates a worker crash (kill -9) on a running step.
     * Sets its lease as expired so the recovery scheduler rescues it.
     */
    @Transactional
    public boolean simulateCrash(String executionId) {
        log.info("[SIMULATION] Checking for active running steps in execution {}", executionId);
        List<StepExecution> steps = stepRepository.findByExecutionIdOrderByStepIndexAsc(executionId);
        
        for (StepExecution step : steps) {
            if (step.getStatus() == StepStatus.RUNNING) {
                log.info("[SIMULATION] Found running step {} for execution {}, setting lease expired", 
                        step.getStepName(), executionId);
                // Set lease to expired 10 seconds ago to trigger recovery scheduler
                Instant now = Instant.now();
                step.setLeaseExpiresAt(now.minusSeconds(10));
                
                StepExecution savedStep = stepRepository.save(step);
                if (savedStep != null) {
                    log.warn("[CRASH SIMULATION] Worker crash simulated successfully for step {} of execution {}", 
                            step.getStepName(), executionId);
                    return true;
                }
            }
        }
        
        // If no RUNNING step found, start simulation from current step
        log.info("[SIMULATION] No running step found. Starting from current step.", "executionId", executionId);
        if (!steps.isEmpty() && steps.get(0).getStatus() != StepStatus.SUCCESS) {
            StepExecution currentStep = steps.get(0);
            log.info("[SIMULATION] Starting simulation from current step: {}", currentStep.getStepName());
            
            // Set lease to expired immediately for demonstration
            Instant now = Instant.now();
            currentStep.setLeaseExpiresAt(now.minusSeconds(10));
            StepExecution savedStep = stepRepository.save(currentStep);
            
            if (savedStep != null) {
                return true;
            }
        }
        
        log.warn("[SIMULATION] No active step found for simulation in execution {}", executionId);
        return false;
    }

    /**
     * Execute a step with simulated delay for demonstration purposes.
     */
    @Transactional
    public CompletableFuture<Void> executeStepWithDelay(String executionId, String stepName, int delaySeconds) {
        return java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            log.info("[DELAY EXECUTION] Starting delayed execution of step {} for execution {}", 
                    stepName, executionId);
            
            // Simulate network/DB latency
            try {
                Thread.sleep(delaySeconds * 1000L);
                log.info("[DELAY EXECUTION] Completed step {} after {} seconds", stepName, delaySeconds);
                
                return CompletableFuture.completedFuture(null);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.warn("[DELAY EXECUTION] Interrupted after waiting {} seconds", delaySeconds);
                return CompletableFuture.completedFuture(null);
            }
        }).thenAccept(v -> {
            // Execution complete, handler will move to next step
        });
    }

    private List<String> parseStepsJson(String stepsJson) {
        try {
            return OBJECT_MAPPER.readValue(stepsJson, new TypeReference<List<String>>() {});
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }
}
