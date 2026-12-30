package com.flowlab.steps;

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

@Component
public class SendNotificationStep implements Step {

    private static final Logger log = LoggerFactory.getLogger(SendNotificationStep.class);

    private final EmailService emailService;

    @Value("${flowlab.step.delay-ms:2000}")
    private long stepDelayMs;

    public SendNotificationStep(EmailService emailService) {
        this.emailService = emailService;
    }

    @Override
    public String getName() {
        return "SendNotification";
    }

    @Override
    public StepResult execute(StepContext context) throws Exception {
        log.info("==========================================");
        log.info("STEP EXECUTING: SendNotification");
        log.info("Execution ID: {}", context.getExecutionId());
        log.info("==========================================");

        // Simulate processing duration (configurable)
        Thread.sleep(stepDelayMs);

        String customerEmail = context.getString("customerEmail");
        if (customerEmail == null) {
            customerEmail = "customer@example.com";
        }

        // Send real email notification (persisted to outbox table)
        emailService.sendEmail(
                customerEmail,
                "Order Confirmation",
                "Your order has been processed successfully. Thank you for shopping with us!",
                context.getExecutionId()
        );

        Map<String, Object> output = new HashMap<>();
        output.put("notificationSent", true);
        output.put("recipient", customerEmail);
        output.put("channel", "EMAIL_AND_SMS");
        output.put("sentAt", Instant.now().toString());

        log.info("[SendNotification] Dispatched customer confirmation to {}", customerEmail);
        log.info("==========================================");
        log.info("STEP COMPLETED: SendNotification");
        log.info("==========================================");
        return StepResult.success(output);
    }

    @Override
    public void compensate(StepContext context) throws Exception {
        log.info("[SendNotification SAGA] Sending cancellation notice to customer for executionId={}", context.getExecutionId());
        Thread.sleep(stepDelayMs);
    }
}
