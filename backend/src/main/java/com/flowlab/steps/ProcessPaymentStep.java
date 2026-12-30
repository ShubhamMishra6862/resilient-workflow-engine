package com.flowlab.steps;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowlab.engine.IdempotencyService;
import com.flowlab.engine.Step;
import com.flowlab.engine.StepContext;
import com.flowlab.engine.StepResult;
import com.flowlab.service.EmailService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Component
public class ProcessPaymentStep implements Step {

    private static final Logger log = LoggerFactory.getLogger(ProcessPaymentStep.class);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final IdempotencyService idempotencyService;
    private final EmailService emailService;

    @Value("${flowlab.step.delay-ms:2000}")
    private long stepDelayMs;

    public ProcessPaymentStep(IdempotencyService idempotencyService, EmailService emailService) {
        this.idempotencyService = idempotencyService;
        this.emailService = emailService;
    }

    @Override
    public String getName() {
        return "ProcessPayment";
    }

    @Override
    public StepResult execute(StepContext context) throws Exception {
        String executionId = context.getExecutionId();
        String idempotencyKey = IdempotencyService.buildKey(executionId, getName());

        log.info("==========================================");
        log.info("STEP EXECUTING: ProcessPayment");
        log.info("Execution ID: {}", executionId);
        log.info("==========================================");

        log.info("[ProcessPayment] Checking idempotency for key={}", idempotencyKey);
        Optional<String> cachedResult = idempotencyService.getResult(idempotencyKey);
        if (cachedResult.isPresent()) {
            log.info("[ProcessPayment] Idempotency record FOUND! Skipping payment gateway call: {}", cachedResult.get());
            @SuppressWarnings("unchecked")
            Map<String, Object> output = OBJECT_MAPPER.readValue(cachedResult.get(), Map.class);
            output.put("idempotencyHit", true);
            return StepResult.success(output);
        }

        // Simulate gateway network latency (configurable)
        Thread.sleep(stepDelayMs);

        Double amount = context.getDouble("amount");
        if (amount == null) {
            amount = 149.99;
        }

        String paymentId = "PAY-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();

        Map<String, Object> output = new HashMap<>();
        output.put("paymentId", paymentId);
        output.put("paidAmount", amount);
        output.put("paymentStatus", "SETTLED");
        output.put("paidAt", Instant.now().toString());

        // Save idempotency record atomically so repeated attempts won't double-charge
        idempotencyService.saveResult(
                idempotencyKey,
                executionId,
                getName(),
                OBJECT_MAPPER.writeValueAsString(output)
        );

        // Send payment confirmation email (real side effect persisted to outbox)
        String customerEmail = context.getString("customerEmail");
        if (customerEmail == null) {
            customerEmail = "customer@example.com";
        }
        emailService.sendEmail(
                customerEmail,
                "Payment Confirmation - " + paymentId,
                "Your payment of $" + amount + " has been settled. Payment ID: " + paymentId,
                executionId
        );

        log.info("[ProcessPayment] Successfully charged amount={} paymentId={}", amount, paymentId);
        log.info("==========================================");
        log.info("STEP COMPLETED: ProcessPayment");
        log.info("==========================================");
        return StepResult.success(output);
    }

    @Override
    public void compensate(StepContext context) throws Exception {
        String paymentId = context.getString("paymentId");
        log.info("[ProcessPayment SAGA] Compensating: Refunding paymentId={} for executionId={}", paymentId, context.getExecutionId());
        Thread.sleep(stepDelayMs);
        context.put("paymentRefunded", true);
        context.put("refundedAt", Instant.now().toString());
    }
}
