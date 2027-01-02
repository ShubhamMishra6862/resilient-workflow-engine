package com.flowlab.api;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowlab.api.dto.StepExecutionResponse;
import com.flowlab.api.dto.WorkflowExecutionResponse;
import com.flowlab.domain.StepExecution;
import com.flowlab.domain.WorkflowExecution;
import com.flowlab.repository.StepExecutionRepository;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Builds the API representation of a workflow execution (with its steps).
 * Shared by the REST controller and the SSE stream so both emit identical shapes.
 */
@Component
public class ExecutionResponseMapper {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final StepExecutionRepository stepRepository;

    public ExecutionResponseMapper(StepExecutionRepository stepRepository) {
        this.stepRepository = stepRepository;
    }

    public WorkflowExecutionResponse toDto(WorkflowExecution execution) {
        List<StepExecution> steps = stepRepository.findByExecutionIdOrderByStepIndexAsc(execution.getId());
        List<StepExecutionResponse> stepResponses = steps.stream().map(this::toStepDto).toList();

        Map<String, Object> context = Collections.emptyMap();
        try {
            if (execution.getContextJson() != null && !execution.getContextJson().isEmpty()) {
                context = OBJECT_MAPPER.readValue(execution.getContextJson(), new TypeReference<Map<String, Object>>() {});
            }
        } catch (Exception ignored) {}

        return new WorkflowExecutionResponse(
                execution.getId(),
                execution.getOrderId(),
                execution.getWorkflowName(),
                execution.getStatus(),
                execution.getCurrentStepIndex(),
                context,
                execution.getVersion(),
                execution.getCreatedAt(),
                execution.getUpdatedAt(),
                stepResponses
        );
    }

    private StepExecutionResponse toStepDto(StepExecution s) {
        return new StepExecutionResponse(
                s.getId(),
                s.getStepName(),
                s.getStepIndex(),
                s.getStatus(),
                s.getAttemptCount(),
                s.getMaxAttempts(),
                s.getNextRetryAt(),
                s.getLeaseExpiresAt(),
                s.getStartedAt(),
                s.getCompletedAt(),
                s.getDurationMs(),
                s.getError()
        );
    }
}
