package com.flowlab.steps;

import com.flowlab.engine.Step;
import com.flowlab.engine.StepContext;
import com.flowlab.engine.StepResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

@Component
public class RestockInventoryStep implements Step {

    private static final Logger log = LoggerFactory.getLogger(RestockInventoryStep.class);

    @Override
    public String getName() {
        return "RestockInventory";
    }

    @Override
    public StepResult execute(StepContext context) throws Exception {
        Thread.sleep(700);

        boolean simulateFailure = context.getBoolean("simulateFailure", false);
        int failAttempts = context.getInteger("failAttempts") != null ? context.getInteger("failAttempts") : 1;
        boolean failPermanently = context.getBoolean("failPermanently", false);

        if (failPermanently) {
            log.warn("[RestockInventory] Permanent failure triggered for demonstration!");
            return StepResult.fail("Restock rejected: returns center cannot receive SKU-7740");
        }

        if (simulateFailure && context.getAttemptCount() <= failAttempts) {
            log.warn("[RestockInventory] Simulated transient failure on attempt {}/{}",
                    context.getAttemptCount(), failAttempts);
            return StepResult.retry("RMA restock sync timed out (attempt " + context.getAttemptCount() + ")");
        }

        Map<String, Object> output = new HashMap<>();
        output.put("itemsRestocked", true);
        output.put("restockedAt", Instant.now().toString());
        return StepResult.success(output);
    }
}
