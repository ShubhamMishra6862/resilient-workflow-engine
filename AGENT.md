# AGENT.md — FlowLab Crash-Proof Resilient Workflow Engine

**Purpose:** Living reference for AI agents working on the FlowLab codebase. Summarizes the main motive, architectural flow, key components, conventions, and known pitfalls. Read this first before making code changes.

---

## 1. Main Motive / Business Goal

FlowLab is a **crash-proof, durable workflow engine** for long-running multi-step business processes (e-commerce orders, refund pipelines, money transfers, onboarding).

**Core problem:** In distributed systems, if a worker dies mid-step (`kill -9`) after charging payment but before updating inventory, memory is lost and the workflow is orphaned or double-charged.

**Core principle:** *Persist state before and after every step transition in PostgreSQL; the database is the source of truth, not in-memory state.*

**Five key guarantees:**
1. **Durable State** — State committed to PostgreSQL before/after every step.
2. **Crash-Proof Resume** — Recovery scheduler detects expired leases (`kill -9`) and resumes from the exact pending step.
3. **Strict Idempotency** — Side-effect operations write `idempotency_record`; re-running after a crash returns stored result without re-charging.
4. **Non-Blocking Retries** — Exponential backoff + jitter persisted as `next_retry_at`; no `Thread.sleep()` blocking worker threads.
5. **SAGA Backward Compensation** — When a step fails permanently, prior successful steps are reversed in reverse order.


---

## 2. High-Level Flow (Request Lifecycle)

```
Client (React Dashboard / API Client)
        │
        ▼
Spring Boot REST API  (/api/v1)
        │
        ▼
WorkflowEngine.startWorkflow(name, inputData)   [@Transactional]
        │
        ├─► Look up active WorkflowDefinition (name + version)
        ├─► Insert workflow_execution row (status=RUNNING)
        ├─► Insert step_execution rows (PENDING, one per step)
        ├─► Insert workflow_event (WORKFLOW_STARTED)
        ├─► executeStepAsync(executionId, firstStepName)   [@Async("workflowStepExecutor")]
        │       │
        │       ├─► Atomic lease claim (PENDING/RETRY_SCHEDULED -> RUNNING)
        │       ├─► Load step bean from StepRegistry
        │       ├─► Step.execute(context) -> StepResult
        │       ├─► SUCCESS  -> handleStepSuccess()  (advance to next step or mark COMPLETED)
        │       ├─► RETRY    -> handleStepRetry()    (schedule next_retry_at, free thread)
        │       └─► FAILED   -> handleStepFailure()  -> compensateWorkflow() (SAGA reverse)
        │
        ▼
Return 202 Accepted with execution id
```

### Step state machine
`PENDING -> RUNNING -> SUCCESS` (happy path)  
`RUNNING -> RETRY_SCHEDULED` (transient failure, retry budget remains)  
`RUNNING -> FAILED` (permanent failure or retries exhausted)  
`SUCCESS -> COMPENSATED` (SAGA backward rollback)

### Workflow state machine
`RUNNING -> COMPLETED` (all steps success)  
`RUNNING -> COMPENSATING` (unrecoverable failure) -> `COMPENSATED`  
`RUNNING -> CANCELLED` (manual cancel)  
`RUNNING -> FAILED` (compensation failure)

### Recovery path (crash `kill -9`)
`RecoveryScheduler` (`@Scheduled`) scans:
- `step_execution` where `status='RUNNING' AND lease_expires_at < now()` → reset to `RETRY_SCHEDULED`, re-dispatch
- `step_execution` where `status='RETRY_SCHEDULED' AND next_retry_at <= now()` → re-dispatch

On re-dispatch after crash, `ProcessPaymentStep` checks `idempotency_record` key (`executionId:stepName`) before calling the gateway → returns cached payment ID, no double-charge.


---

## 3. Tech Stack & Build Commands

| Layer | Tech |
|-------|------|
| Language | Java 21 |
| Framework | Spring Boot 3 |
| DB | PostgreSQL 16 (H2 mem `MODE=PostgreSQL` for local/dev) |
| Migration | Flyway (`classpath:db-dev/migration/V1__init_schema.sql`) |
| Frontend | React 18 + TypeScript + Tailwind (Vite, port 5173) |
| Build tool | Maven (`mvnw`) |

**Backend:** `cd backend && ./mvnw spring-boot:run` (port 8080)  
**Frontend:** `cd frontend && npm install && npm run dev` (port 5173)  
**Tests:** `./mvnw test`  
**Test profile:** `SPRING_PROFILES_ACTIVE=dev` (default). `ddl-auto: none` + Flyway migrations create schema.


---

## 4. Database Schema (Source of Truth)

| Table | Role |
|-------|------|
| `workflow_definition` | Recipe/blueprint: step list, version, active flag |
| `workflow_execution` | Cooking session: one run of a workflow, overall status + `@Version` optimistic locking |
| `step_execution` | Checklist: per-step status, attempts, lease, retry timing, error |
| `workflow_event` | CCTV footage: append-only audit log |
| `idempotency_record` | Cashier receipt: dedup of side effects (`executionId:stepName`) |
| `outbox` | Transactional outbox tray: durable events awaiting dispatch |

**Key constraints:**  
- `workflow_execution.id` PK; `step_execution.execution_id` FK → `workflow_execution(id)`  
- `workflow_event.execution_id` FK → `workflow_execution(id)`  
- `UNIQUE (execution_id, step_name)` on `step_execution` (prevents duplicate step rows)


---

## 5. Key Java Packages & Classes (backend/src/main/java/com/flowlab)

```
engine/
  WorkflowEngine.java          # Core orchestration: startWorkflow, executeStepAsync,
                                handleStepSuccess/Retry/Failure, compensateWorkflow,
                                manualRetry, cancelWorkflow, simulateCrash
  WorkflowEventService.java    # logEvent(...) audit logging (@Transactional REQUIRES_NEW)
  IdempotencyService.java      # Idempotency key check/write for side effects
  StepContext.java             # Input/output context passed to steps (JSON-serializable)
  StepResult.java              # Result: success/retry/fail + output + retryDelay
  StepRegistry.java            # Registry of Step beans by name
  RetryPolicy.java             # Exponential backoff + jitter calculation
  RecoveryScheduler.java       # @Scheduled: stuck-lease recovery + due-retry dispatch

domain/
  WorkflowDefinition.java
  WorkflowExecution.java       # Has @Version for optimistic locking
  WorkflowEvent.java
  WorkflowEventType.java       # Enum: WORKFLOW_STARTED, STEP_STARTED, STEP_COMPLETED,
                                STEP_RETRY_SCHEDULED, STEP_FAILED, COMPENSATION_STARTED,
                                STEP_COMPENSATED, WORKFLOW_COMPLETED, WORKFLOW_FAILED, etc.
  StepStatus.java              # Enum: PENDING, RUNNING, SUCCESS, RETRY_SCHEDULED, FAILED, COMPENSATED

repository/
  WorkflowDefinitionRepository
  WorkflowExecutionRepository
  StepExecutionRepository      # claimStepLease(...): atomic UPDATE for lease locking
  WorkflowEventRepository

steps/
  ProcessPaymentStep.java      # Idempotent payment step (writes idempotency_record)
  ValidateOrderStep.java
  UpdateInventoryStep.java     # Simulated faults
  SendNotificationStep.java
```


---

## 6. Coding Conventions & Patterns to Follow

1. **Transactions:** `@Transactional` on service methods. `WorkflowEventService.logEvent` uses `Propagation.REQUIRES_NEW` (audit must persist independently). **Pitfall:** combining `REQUIRES_NEW` with an uncommitted parent row + FK constraint causes `UnexpectedRollbackException` — see Known Pitfalls below.
2. **Lease locking:** Use `stepRepository.claimStepLease(...)` — atomic `UPDATE ... WHERE id=? AND status IN (PENDING, RETRY_SCHEDULED)`. Returns rows updated (0 = already claimed).
3. **Idempotency:** Side-effect steps (`ProcessPaymentStep`) must check `idempotency_record` before external calls and write the result atomically.
4. **Retry:** Never `Thread.sleep()`. Return `StepResult.retry(reason, delay)`; engine persists `next_retry_at` and frees the thread.
5. **SAGA:** On permanent failure, call `compensateWorkflow(executionId, reason)` which reverses `SUCCESS` steps in reverse `stepIndex` order via `step.compensate(context)`.
6. **Async execution:** Step execution runs on `@Async("workflowStepExecutor")` thread pool. Do not block the caller.
7. **Entities:** Use `@Version` on `WorkflowExecution` for optimistic locking; handle `OptimisticLockingFailureException`.
