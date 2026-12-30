package com.flowlab.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowlab.domain.OutboxMessage;
import com.flowlab.repository.OutboxRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

@Service
public class EmailService {

    private static final Logger log = LoggerFactory.getLogger(EmailService.class);

    private final OutboxRepository outboxRepository;
    private final ObjectMapper objectMapper;

    public EmailService(OutboxRepository outboxRepository, ObjectMapper objectMapper) {
        this.outboxRepository = outboxRepository;
        this.objectMapper = objectMapper;
    }

    /**
     * Sends an email (simulated with prominent console output) and persists it
     * to the outbox table for reliable delivery tracking.
     */
    public void sendEmail(String to, String subject, String body, String aggregateId) {
        try {
            // Prominent console output so you can see it happening in real time
            log.info("==========================================");
            log.info("EMAIL SENT");
            log.info("To: {}", to);
            log.info("Subject: {}", subject);
            log.info("Body: {}", body);
            log.info("Sent At: {}", Instant.now());
            log.info("==========================================");

            // Persist to outbox table (transactional outbox pattern)
            Map<String, Object> payload = new HashMap<>();
            payload.put("to", to);
            payload.put("subject", subject);
            payload.put("body", body);
            payload.put("sentAt", Instant.now().toString());

            OutboxMessage message = new OutboxMessage(
                    aggregateId,
                    "email-notifications",
                    objectMapper.writeValueAsString(payload)
            );
            outboxRepository.save(message);
        } catch (Exception e) {
            log.error("Failed to send email to {}", to, e);
        }
    }
}