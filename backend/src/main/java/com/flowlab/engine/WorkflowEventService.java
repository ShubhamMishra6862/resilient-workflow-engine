package com.flowlab.engine;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowlab.api.ExecutionStreamService;
import com.flowlab.domain.WorkflowEvent;
import com.flowlab.domain.WorkflowEventType;
import com.flowlab.repository.WorkflowEventRepository;

@Service
public class WorkflowEventService {

    private static final Logger log = LoggerFactory.getLogger(WorkflowEventService.class);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final WorkflowEventRepository eventRepository;
    private final ExecutionStreamService streamService;

    public WorkflowEventService(WorkflowEventRepository eventRepository, ExecutionStreamService streamService) {
        this.eventRepository = eventRepository;
        this.streamService = streamService;
    }

    @Transactional
    public void logEvent(String executionId, WorkflowEventType eventType, String stepName, Object detail) {
        String detailJson = null;
        if (detail != null) {
            try {
                detailJson = detail instanceof String ? (String) detail : OBJECT_MAPPER.writeValueAsString(detail);
            } catch (Exception e) {
                detailJson = String.valueOf(detail);
            }
        }

        try {
            WorkflowEvent event = new WorkflowEvent(executionId, eventType, stepName, detailJson);
            eventRepository.save(event);
            log.info("[AUDIT] executionId={} event={} step={} detail={}", executionId, eventType, stepName, detailJson);
        } catch (Exception e) {
            log.error("Failed to persist workflow event for executionId={}", executionId, e);
        }

        // Every state change is also pushed to any subscribed SSE clients.
        streamService.notifyChanged(executionId);
    }
}
