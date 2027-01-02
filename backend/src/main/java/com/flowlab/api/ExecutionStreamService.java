package com.flowlab.api;

import com.flowlab.api.dto.WorkflowExecutionResponse;
import com.flowlab.repository.WorkflowExecutionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Server-Sent Events hub.
 *
 * <p>Keeps one open HTTP connection per subscribed client and pushes fresh state on every change,
 * replacing the client-side polling timers. Two streams are supported:
 * <ul>
 *   <li>per-execution: full execution snapshots (drives the Steps view)</li>
 *   <li>list-wide: lightweight change notifications (drives the Executions view)</li>
 * </ul>
 */
@Service
public class ExecutionStreamService {

    private static final Logger log = LoggerFactory.getLogger(ExecutionStreamService.class);
    private static final long EMITTER_TIMEOUT_MS = 30 * 60 * 1000L;

    /** executionId -> emitters watching that single execution. */
    private final Map<String, Set<SseEmitter>> perExecution = new ConcurrentHashMap<>();
    /** emitters watching the executions list as a whole (change notifications only). */
    private final Set<SseEmitter> listSubscribers = ConcurrentHashMap.newKeySet();

    private final ExecutionResponseMapper mapper;
    private final WorkflowExecutionRepository executionRepository;

    public ExecutionStreamService(ExecutionResponseMapper mapper, WorkflowExecutionRepository executionRepository) {
        this.mapper = mapper;
        this.executionRepository = executionRepository;
    }

    public SseEmitter subscribeToExecution(String executionId) {
        SseEmitter emitter = new SseEmitter(EMITTER_TIMEOUT_MS);
        Set<SseEmitter> watchers = perExecution.computeIfAbsent(executionId, k -> ConcurrentHashMap.newKeySet());
        watchers.add(emitter);
        registerCleanup(emitter, () -> {
            Set<SseEmitter> current = perExecution.get(executionId);
            if (current != null) {
                current.remove(emitter);
                if (current.isEmpty()) perExecution.remove(executionId);
            }
        });
        // Push the current state immediately so a late joiner is never left blank.
        sendSnapshot(emitter, executionId, watchers);
        return emitter;
    }

    public SseEmitter subscribeToList() {
        SseEmitter emitter = new SseEmitter(EMITTER_TIMEOUT_MS);
        listSubscribers.add(emitter);
        registerCleanup(emitter, () -> listSubscribers.remove(emitter));
        send(emitter, SseEmitter.event().data("ready"), listSubscribers);
        return emitter;
    }

    /**
     * Broadcasts a change. Called whenever workflow state changes (an event is logged),
     * so connected clients update without polling.
     */
    public void notifyChanged(String executionId) {
        try {
            Set<SseEmitter> watchers = perExecution.get(executionId);
            if (watchers != null && !watchers.isEmpty()) {
                for (SseEmitter emitter : watchers) {
                    sendSnapshot(emitter, executionId, watchers);
                }
            }
            if (!listSubscribers.isEmpty()) {
                String payload = "{\"executionId\":\"" + executionId + "\",\"changedAt\":\"" + Instant.now() + "\"}";
                for (SseEmitter emitter : listSubscribers) {
                    send(emitter, SseEmitter.event().data(payload), listSubscribers);
                }
            }
        } catch (Exception e) {
            // Streaming must never break the engine.
            log.warn("Failed to broadcast change for execution {}: {}", executionId, e.getMessage());
        }
    }

    /** Keeps idle connections alive through proxies and resets the emitter inactivity timeout. */
    @Scheduled(fixedDelayString = "${flowlab.stream.heartbeat-ms:15000}")
    public void heartbeat() {
        for (Set<SseEmitter> watchers : perExecution.values()) {
            for (SseEmitter emitter : watchers) {
                send(emitter, SseEmitter.event().comment("ping"), watchers);
            }
        }
        for (SseEmitter emitter : listSubscribers) {
            send(emitter, SseEmitter.event().comment("ping"), listSubscribers);
        }
    }

    private void sendSnapshot(SseEmitter emitter, String executionId, Collection<SseEmitter> owner) {
        Optional<WorkflowExecutionResponse> snapshot =
                executionRepository.findByIdWithSteps(executionId).map(mapper::toDto);
        if (snapshot.isEmpty()) return;
        send(emitter, SseEmitter.event().data(snapshot.get()), owner);
    }

    private void send(SseEmitter emitter, SseEmitter.SseEventBuilder event, Collection<SseEmitter> owner) {
        try {
            synchronized (emitter) {
                emitter.send(event);
            }
        } catch (IOException | IllegalStateException e) {
            if (owner != null) owner.remove(emitter);
            try {
                emitter.complete();
            } catch (Exception ignored) {
                // already closed
            }
        }
    }

    private void registerCleanup(SseEmitter emitter, Runnable cleanup) {
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(error -> cleanup.run());
    }
}
