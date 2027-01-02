package com.flowlab.api;

import com.flowlab.api.dto.StartWorkflowRequest;
import com.flowlab.api.dto.WorkflowEventResponse;
import com.flowlab.api.dto.WorkflowExecutionResponse;
import com.flowlab.domain.WorkflowEvent;
import com.flowlab.domain.WorkflowExecution;
import com.flowlab.domain.WorkflowStatus;
import com.flowlab.engine.WorkflowEngine;
import com.flowlab.repository.WorkflowEventRepository;
import com.flowlab.repository.WorkflowExecutionRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.net.URI;
import java.util.Collections;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class ExecutionController {

    private final WorkflowEngine workflowEngine;
    private final WorkflowExecutionRepository executionRepository;
    private final WorkflowEventRepository eventRepository;
    private final ExecutionResponseMapper responseMapper;
    private final ExecutionStreamService streamService;

    public ExecutionController(
            WorkflowEngine workflowEngine,
            WorkflowExecutionRepository executionRepository,
            WorkflowEventRepository eventRepository,
            ExecutionResponseMapper responseMapper,
            ExecutionStreamService streamService
    ) {
        this.workflowEngine = workflowEngine;
        this.executionRepository = executionRepository;
        this.eventRepository = eventRepository;
        this.responseMapper = responseMapper;
        this.streamService = streamService;
    }

    /**
     * Start a new workflow execution.
     * Returns 202 Accepted with Location header.
     */
    @PostMapping("/workflows/{name}/executions")
    public ResponseEntity<WorkflowExecutionResponse> startWorkflow(
            @PathVariable String name,
            @RequestBody(required = false) StartWorkflowRequest request
    ) {
        Map<String, Object> input = (request != null && request.getInputData() != null)
                ? request.getInputData()
                : Collections.emptyMap();

        WorkflowExecution execution = workflowEngine.startWorkflow(name, input);
        WorkflowExecutionResponse response = responseMapper.toDto(execution);

        URI location = URI.create("/api/v1/executions/" + execution.getId());
        return ResponseEntity.accepted().location(location).body(response);
    }

    /**
     * List executions with optional filters.
     */
    @GetMapping("/executions")
    public ResponseEntity<Page<WorkflowExecutionResponse>> listExecutions(
            @RequestParam(required = false) String workflowName,
            @RequestParam(required = false) WorkflowStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        Pageable pageable = PageRequest.of(page, size);
        Page<WorkflowExecution> results;

        if (workflowName != null && status != null) {
            results = executionRepository.findByWorkflowNameAndStatusOrderByCreatedAtDesc(workflowName, status, pageable);
        } else if (workflowName != null) {
            results = executionRepository.findByWorkflowNameOrderByCreatedAtDesc(workflowName, pageable);
        } else if (status != null) {
            results = executionRepository.findByStatusOrderByCreatedAtDesc(status, pageable);
        } else {
            results = executionRepository.findAll(pageable);
        }

        Page<WorkflowExecutionResponse> mapped = results.map(responseMapper::toDto);
        return ResponseEntity.ok(mapped);
    }

    /**
     * Get single execution by ID with all steps.
     */
    @GetMapping("/executions/{id}")
    public ResponseEntity<WorkflowExecutionResponse> getExecution(@PathVariable String id) {
        return executionRepository.findByIdWithSteps(id)
                .map(responseMapper::toDto)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    /**
     * Get single execution by its business order id.
     */
    @GetMapping("/executions/by-order/{orderId}")
    public ResponseEntity<WorkflowExecutionResponse> getExecutionByOrderId(@PathVariable String orderId) {
        return executionRepository.findByOrderId(orderId)
                .map(responseMapper::toDto)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    /**
     * Server-Sent Events stream of a single execution: pushes a fresh snapshot on every change
     * so the Steps view updates live without polling. Returns a long-lived {@link SseEmitter}.
     */
    @GetMapping(path = "/executions/{id}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamExecution(@PathVariable String id) {
        return streamService.subscribeToExecution(id);
    }

    /**
     * Server-Sent Events stream of the executions list: notifies subscribers whenever any
     * execution changes, so the Executions view refreshes without polling.
     */
    @GetMapping(path = "/executions/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamExecutions() {
        return streamService.subscribeToList();
    }

    /**
     * Get event audit logs for an execution.
     */
    @GetMapping("/executions/{id}/events")
    public ResponseEntity<List<WorkflowEventResponse>> getEvents(@PathVariable String id) {
        List<WorkflowEvent> events = eventRepository.findByExecutionIdOrderByCreatedAtAsc(id);
        List<WorkflowEventResponse> responses = events.stream()
                .map(e -> new WorkflowEventResponse(
                        e.getId(),
                        e.getExecutionId(),
                        e.getEventType(),
                        e.getStepName(),
                        e.getDetailJson(),
                        e.getCreatedAt()
                ))
                .toList();
        return ResponseEntity.ok(responses);
    }

    /**
     * Manually retry a failed step.
     */
    @PostMapping("/executions/{id}/steps/{stepName}/retry")
    public ResponseEntity<Void> retryStep(@PathVariable String id, @PathVariable String stepName) {
        workflowEngine.manualRetry(id, stepName);
        return ResponseEntity.ok().build();
    }

    /**
     * Cancel an active execution.
     */
    @PostMapping("/executions/{id}/cancel")
    public ResponseEntity<Void> cancelExecution(@PathVariable String id) {
        workflowEngine.cancelWorkflow(id);
        return ResponseEntity.ok().build();
    }

    /**
     * Simulates a worker crash (kill -9) on the running step for crash-proof demonstration.
     */
    @PostMapping("/executions/{id}/simulate-crash")
    public ResponseEntity<Map<String, Object>> simulateCrash(@PathVariable String id) {
        boolean crashed = workflowEngine.simulateCrash(id);
        return ResponseEntity.ok(Map.of(
                "success", crashed,
                "message", crashed ? "Worker crash simulated. Recovery scheduler will rescue within 8 seconds."
                                   : "No active step found in RUNNING state to crash."
        ));
    }

    /**
     * Execute a step with a delay (sleep) for demonstration purposes.
     */
    @PostMapping("/executions/{id}/execute-step-with-delay")
    public ResponseEntity<Map<String, Object>> executeWithDelay(@PathVariable String id) {
        // Default delay of 2 seconds for demo
        workflowEngine.executeStepWithDelay(id, "default-step", 2);
        return ResponseEntity.ok(Map.of(
                "success", true,
                "message", "Step execution with delay started. It will wait before continuing to the next step.",
                "delaySeconds", 2
        ));
    }
}
