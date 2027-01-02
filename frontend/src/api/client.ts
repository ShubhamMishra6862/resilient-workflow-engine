import { WorkflowDefinition, WorkflowExecution, WorkflowEvent, StartWorkflowParams, Page } from '../types';

/**
 * Backend API base URL.
 *
 * - Same-origin (local Vite proxy, or the nginx reverse proxy in the Docker image):
 *   `VITE_API_BASE_URL` is unset → relative `/api/v1`.
 * - Vercel (frontend and backend on different hosts): set `VITE_API_BASE_URL` in the
 *   Vercel dashboard to the backend origin, e.g. `https://flowlab-backend.onrender.com`.
 *   Do NOT include the `/api/v1` suffix — it is appended below.
 */
const API_ORIGIN = (import.meta.env.VITE_API_BASE_URL ?? '').replace(/\/+$/, '');
const API_BASE = `${API_ORIGIN}/api/v1`;

/**
 * Build a descriptive error from a failed response.
 * Surfaces the backend's JSON `message` when present, otherwise the HTTP status.
 * A 5xx with no body usually means the Vite proxy couldn't reach the engine.
 */
async function describeError(res: Response, fallback: string): Promise<string> {
  try {
    const body = await res.json();
    if (body && (body.message || body.error)) {
      return String(body.message || body.error);
    }
  } catch {
    /* response had no JSON body */
  }
  if (res.status >= 500) {
    return `${fallback} — backend unreachable (HTTP ${res.status}). Is the engine running on :8080?`;
  }
  return `${fallback} (HTTP ${res.status})`;
}

export async function fetchWorkflows(): Promise<WorkflowDefinition[]> {
  const res = await fetch(`${API_BASE}/workflows`);
  if (!res.ok) throw new Error('Failed to fetch workflows');
  return res.json();
}

export async function fetchWorkflow(name: string): Promise<WorkflowDefinition> {
  const res = await fetch(`${API_BASE}/workflows/${name}`);
  if (!res.ok) throw new Error(`Failed to fetch workflow ${name}`);
  return res.json();
}

export async function fetchExecutionsPage(
  workflowName?: string,
  page = 0,
  size = 20
): Promise<Page<WorkflowExecution>> {
  const params = new URLSearchParams();
  if (workflowName) params.append('workflowName', workflowName);
  params.append('page', String(page));
  params.append('size', String(size));

  const res = await fetch(`${API_BASE}/executions?${params.toString()}`);
  if (!res.ok) throw new Error('Failed to fetch executions');
  const data = await res.json();
  // Spring Data serializes pages either as a raw PageImpl (flat metadata) or,
  // with @EnableSpringDataWebSupport(VIA_DTO), as a PagedModel with a nested
  // `page` metadata object. Normalize both shapes.
  const meta = data.page ?? data;
  const content: WorkflowExecution[] = data.content || [];
  const totalElements = meta.totalElements ?? content.length;
  const totalPages = meta.totalPages ?? 1;
  const number = meta.number ?? page;
  return {
    content,
    totalElements,
    totalPages,
    number,
    size: meta.size ?? size,
    numberOfElements: data.numberOfElements ?? content.length,
    first: data.first ?? number === 0,
    last: data.last ?? number >= totalPages - 1,
    empty: data.empty ?? content.length === 0,
  };
}

export async function fetchExecutions(workflowName?: string): Promise<WorkflowExecution[]> {
  const page = await fetchExecutionsPage(workflowName, 0, 20);
  return page.content;
}

/**
 * Fetch an execution by either its internal id or its business order id.
 */
export async function fetchExecution(idOrOrderId: string): Promise<WorkflowExecution> {
  const res = await fetch(`${API_BASE}/executions/${encodeURIComponent(idOrOrderId)}`);
  if (res.ok) return res.json();

  // Fall back to resolving by business order id.
  const byOrder = await fetch(`${API_BASE}/executions/by-order/${encodeURIComponent(idOrOrderId)}`);
  if (byOrder.ok) return byOrder.json();

  throw new Error(`Failed to fetch execution ${idOrOrderId}`);
}

export async function fetchEvents(id: string): Promise<WorkflowEvent[]> {
  const res = await fetch(`${API_BASE}/executions/${id}/events`);
  if (!res.ok) throw new Error(`Failed to fetch events for ${id}`);
  return res.json();
}

export async function startWorkflow(workflowName: string, params: StartWorkflowParams): Promise<WorkflowExecution> {
  const res = await fetch(`${API_BASE}/workflows/${workflowName}/executions`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ inputData: params })
  });
  if (!res.ok) throw new Error(await describeError(res, 'Failed to start workflow'));
  return res.json();
}

export async function retryStep(executionId: string, stepName: string): Promise<void> {
  const res = await fetch(`${API_BASE}/executions/${executionId}/steps/${stepName}/retry`, {
    method: 'POST'
  });
  if (!res.ok) throw new Error(`Failed to retry step ${stepName}`);
}

export async function cancelWorkflow(executionId: string): Promise<void> {
  const res = await fetch(`${API_BASE}/executions/${executionId}/cancel`, {
    method: 'POST'
  });
  if (!res.ok) throw new Error('Failed to cancel workflow');
}

export async function simulateCrash(executionId: string): Promise<{ success: boolean; message: string }> {
  const res = await fetch(`${API_BASE}/executions/${executionId}/simulate-crash`, {
    method: 'POST'
  });
  if (!res.ok) throw new Error('Failed to simulate crash');
  return res.json();
}

/**
 * Execute a step with a delay (sleep) for demonstration.
 */
export async function executeStepWithDelay(executionId: string): Promise<{ success: boolean; message: string }> {
  const res = await fetch(`${API_BASE}/executions/${executionId}/execute-step-with-delay`);
  if (!res.ok) throw new Error('Failed to start delay execution');
  return res.json();
}

/**
 * Open an SSE stream for a single execution. `onSnapshot` is called with a full
 * execution snapshot on every change; returns the EventSource so callers can close it.
 */
export function openExecutionStream(
  executionId: string,
  onSnapshot: (execution: WorkflowExecution) => void
): EventSource {
  const es = new EventSource(`${API_BASE}/executions/${encodeURIComponent(executionId)}/stream`);
  es.onmessage = (event) => {
    if (!event.data) return;
    try {
      onSnapshot(JSON.parse(event.data) as WorkflowExecution);
    } catch {
      /* heartbeat / partial frame — ignore */
    }
  };
  return es;
}

/**
 * Open an SSE stream for the executions list. `onChange` fires (with the changed
 * execution id) whenever any execution changes; returns the EventSource to close it.
 */
export function openExecutionsListStream(onChange: (executionId?: string) => void): EventSource {
  const es = new EventSource(`${API_BASE}/executions/stream`);
  es.onmessage = (event) => {
    let id: string | undefined;
    if (event.data && event.data !== 'ready') {
      try {
        id = (JSON.parse(event.data) as { executionId?: string }).executionId;
      } catch {
        /* ignore non-JSON frames */
      }
    }
    onChange(id);
  };
  return es;
}

/**
 * Wait for an execution to complete (with timeout handling).
 */
export async function waitForExecutionCompletion(executionId: string, maxTimeInSeconds = 60): Promise<WorkflowExecution> {
  const startTime = Date.now();
  while (true) {
    // Check if we've exceeded the timeout
    if ((Date.now() - startTime) / 1000 > maxTimeInSeconds) {
      throw new Error('Wait timeout exceeded. Execution may not have completed in time.');
    }

    try {
      const execution = await fetchExecution(executionId);
      
      // Check if execution is complete
      if (execution.status === 'COMPLETED') {
        return execution;
      } else if (execution.status === 'FAILED' || execution.status === 'COMPENSATED') {
        throw new Error(`Execution completed with status: ${execution.status}`);
      }
    } catch (e) {
      // If fetch fails, retry after a short delay
      await new Promise(resolve => setTimeout(resolve, 1000));
      continue;
    }
  }
}
