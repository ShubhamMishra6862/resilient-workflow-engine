package com.flowlab.steps;

import com.flowlab.engine.Step;
import com.flowlab.engine.StepContext;
import com.flowlab.engine.StepResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

@Component
public class UpdateInventoryStep implements Step {

    private static final Logger log = LoggerFactory.getLogger(UpdateInventoryStep.class);

    @Value("${flowlab.step.delay-ms:2000}")
    private long stepDelayMs;

    @Override
    public String getName() {
        return "UpdateInventory";
    }

    @Override
    public StepResult execute(StepContext context) throws Exception {
        log.info("==========================================");
        log.info("STEP EXECUTING: UpdateInventory");
        log.info("Execution ID: {}", context.getExecutionId());
        log.info("==========================================");

        // Simulate processing duration (configurable)
        Thread.sleep(stepDelayMs);

        boolean simulateFailure = context.getBoolean("simulateFailure", false);
        int failAttempts = context.getInteger("failAttempts") != null ? context.getInteger("failAttempts") : 1;
        boolean failPermanently = context.getBoolean("failPermanently", false);

        if (failPermanently) {
            log.warn("[UpdateInventory] Permanent failure triggered for demonstration!");
            return StepResult.fail("Out of stock: SKU-7740 is exhausted in all regional warehouses");
        }

        if (simulateFailure && context.getAttemptCount() <= failAttempts) {
            log.warn("[UpdateInventory] Simulated transient failure on attempt {}/{}",
                    context.getAttemptCount(), failAttempts);
            return StepResult.retry("Warehouse inventory sync timed out (attempt " + context.getAttemptCount() + ")");
        }

        Map<String, Object> output = new HashMap<>();
        output.put("inventoryReserved", true);
        output.put("warehouseId", "WH-EAST-04");
        output.put("reservedAt", Instant.now().toString());

        log.info("[UpdateInventory] Inventory reserved successfully");
        log.info("==========================================");
        log.info("STEP COMPLETED: UpdateInventory");
        log.info("==========================================");
        return StepResult.success(output);
    }

    @Override
    public void compensate(StepContext context) throws Exception {
        log.info("[UpdateInventory SAGA] Compensating: Releasing reserved stock for executionId={}", context.getExecutionId());
        Thread.sleep(stepDelayMs);
        context.put("inventoryReleased", true);
        context.put("releasedAt", Instant.now().toString());
    }
}
