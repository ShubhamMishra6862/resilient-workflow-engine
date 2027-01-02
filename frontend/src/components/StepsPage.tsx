import React, { useCallback, useEffect, useState } from 'react';
import { Search, RefreshCw, RefreshCcw, FileText, Layers, AlertCircle } from 'lucide-react';
import { WorkflowExecution } from '../types';
import { StatusBadge } from './StatusBadge';
import { formatDuration, formatStepName, formatTimestamp } from '../lib/format';
import * as api from '../api/client';

interface StepsPageProps {
  executionId: string | null;
  onSelectExecution: (id: string | null) => void;
  onViewLogs: (id: string) => void;
  showNotification: (message: string) => void;
}

export const StepsPage: React.FC<StepsPageProps> = ({
  executionId,
  onSelectExecution,
  onViewLogs,
  showNotification,
}) => {
  const [inputValue, setInputValue] = useState('');
  const [execution, setExecution] = useState<WorkflowExecution | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(
    async (id: string, syncSearchBox = false) => {
      setLoading(true);
      setError(null);
      try {
        const result = await api.fetchExecution(id);
        setExecution(result);
        // Display the business order id in the search box rather than the internal execution id.
        if (syncSearchBox) setInputValue(result.orderId);
      } catch (err) {
        setExecution(null);
        setError(`No order found for id "${id}".`);
      } finally {
        setLoading(false);
      }
    },
    []
  );

  useEffect(() => {
    if (executionId) {
      // Navigation-driven load: mirror the resolved order id into the search box.
      load(executionId, true);
    } else {
      setExecution(null);
      setInputValue('');
    }
  }, [executionId, load]);

  // Live updates over SSE while the execution is in flight (running or compensating):
  // the server pushes a fresh snapshot on every change, so no polling is needed.
  useEffect(() => {
    const isInFlight = execution?.status === 'RUNNING' || execution?.status === 'COMPENSATING';
    const id = execution?.id;
    if (!id || !isInFlight) return;
    const source = api.openExecutionStream(id, (snapshot) => setExecution(snapshot));
    return () => source.close();
  }, [execution?.id, execution?.status]);

  const handleSearch = (e: React.FormEvent) => {
    e.preventDefault();
    const id = inputValue.trim();
    if (id) onSelectExecution(id);
  };

  const handleRetry = async (stepName: string) => {
    if (!execution) return;
    try {
      await api.retryStep(execution.id, stepName);
      showNotification(`Manually dispatched retry for ${formatStepName(stepName)}`);
      load(execution.id);
    } catch (err: any) {
      showNotification(`Retry failed: ${err.message}`);
    }
  };

  return (
    <div className="max-w-6xl mx-auto">
      {/* Page Header */}
      <div className="flex items-center justify-between mb-6">
        <div>
          <h1 className="text-2xl font-bold text-white tracking-tight">Steps</h1>
          <p className="text-sm text-slate-400 mt-0.5">
            Inspect the step-by-step progress of an execution and retry failed steps.
          </p>
        </div>
        {execution && (
          <button
            onClick={() => onViewLogs(execution.id)}
            className="flex items-center gap-1.5 px-3 py-2 rounded-lg text-xs font-medium text-slate-300 hover:text-white bg-slate-800/60 hover:bg-slate-800 border border-slate-700/60 transition-colors"
          >
            <FileText className="w-3.5 h-3.5" />
            <span>View Logs</span>
          </button>
        )}
      </div>

      {/* Order ID Search */}
      <form onSubmit={handleSearch} className="flex items-center gap-3 mb-6">
        <div className="relative flex-1 max-w-xl">
          <Search className="absolute left-3.5 top-1/2 -translate-y-1/2 w-4 h-4 text-slate-500" />
          <input
            type="text"
            value={inputValue}
            onChange={(e) => setInputValue(e.target.value)}
            placeholder="Order id (e.g. ORD-12345)"
            className="w-full pl-10 pr-4 py-2.5 bg-slate-900 border border-slate-700 rounded-lg text-sm font-mono text-slate-200 placeholder:text-slate-600 focus:outline-none focus:border-blue-500"
          />
        </div>
        <button
          type="submit"
          className="px-4 py-2.5 rounded-lg text-sm font-semibold bg-blue-600 hover:bg-blue-500 active:bg-blue-700 text-white shadow-lg shadow-blue-600/25 transition-all"
        >
          Load Steps
        </button>
      </form>

      {/* Empty state */}
      {!executionId && (
        <div className="bg-[#101520] border border-slate-800/80 rounded-xl py-20 flex flex-col items-center justify-center text-slate-500">
          <Layers className="w-8 h-8 text-slate-700 mb-3" />
          <p className="text-sm">Select an execution from the Executions tab, or paste an order id above.</p>
        </div>
      )}

      {/* Error / Not found */}
      {executionId && error && !loading && (
        <div className="bg-[#101520] border border-slate-800/80 rounded-xl py-16 flex flex-col items-center justify-center text-slate-500">
          <AlertCircle className="w-8 h-8 text-slate-700 mb-3" />
          <p className="text-sm">{error}</p>
        </div>
      )}

      {/* Execution summary + steps */}
      {executionId && execution && (
        <>
          <div className="mb-6 p-5 rounded-xl bg-[#101520] border border-slate-800/80 flex flex-wrap items-center justify-between gap-4">
            <div>
              <div className="font-mono text-xs text-slate-400">{execution.orderId}</div>
              <div className="text-base font-semibold text-white capitalize mt-1">
                {execution.workflowName?.replace(/-/g, ' ')}
              </div>
            </div>
            <div className="flex items-center gap-6">
              <div>
                <div className="text-[11px] uppercase tracking-wider text-slate-500 mb-1">Status</div>
                <StatusBadge status={execution.status} />
              </div>
              <div>
                <div className="text-[11px] uppercase tracking-wider text-slate-500 mb-1">Started</div>
                <div className="text-xs font-mono text-slate-300">{formatTimestamp(execution.createdAt)}</div>
              </div>
              <button
                onClick={() => load(execution.id)}
                title="Refresh"
                className="p-2 rounded-lg text-slate-400 hover:text-white hover:bg-slate-800 transition-colors"
              >
                <RefreshCw className={`w-4 h-4 ${loading ? 'animate-spin' : ''}`} />
              </button>
            </div>
          </div>

          <div className="bg-[#101520] border border-slate-800/80 rounded-xl overflow-hidden shadow-xl">
            <div className="overflow-x-auto">
              <table className="w-full text-left text-sm">
                <thead>
                  <tr className="border-b border-slate-800/60 text-xs font-semibold text-slate-400 uppercase tracking-wider bg-slate-900/40">
                    <th className="px-6 py-3.5">Step</th>
                    <th className="px-6 py-3.5">Status</th>
                    <th className="px-6 py-3.5">Attempts</th>
                    <th className="px-6 py-3.5">Duration</th>
                    <th className="px-6 py-3.5">Started At</th>
                    <th className="px-6 py-3.5 text-right">Actions</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-800/50">
                  {execution.steps.map((step) => (
                    <tr key={step.id || step.stepName} className="hover:bg-slate-800/40 transition-colors">
                      <td className="px-6 py-4 font-medium text-white">
                        <span className="flex items-center gap-2">
                          <span className="text-xs font-mono text-slate-500">
                            {String(step.stepIndex + 1).padStart(2, '0')}
                          </span>
                          {formatStepName(step.stepName)}
                          {step.error && (
                            <span title={step.error} className="cursor-help">
                              <AlertCircle className="w-4 h-4 text-amber-400/80" />
                            </span>
                          )}
                        </span>
                      </td>
                      <td className="px-6 py-4 whitespace-nowrap">
                        <StatusBadge status={step.status} />
                      </td>
                      <td className="px-6 py-4 text-xs font-mono text-slate-400">
                        {step.attemptCount > 0 ? `${step.attemptCount}/${step.maxAttempts}` : '-'}
                      </td>
                      <td className="px-6 py-4 text-xs font-mono text-slate-400">
                        {formatDuration(step.durationMs, step.status)}
                      </td>
                      <td className="px-6 py-4 text-xs font-mono text-slate-400 whitespace-nowrap">
                        {formatTimestamp(step.startedAt)}
                      </td>
                      <td className="px-6 py-4 text-right">
                        {step.status === 'FAILED' ? (
                          <button
                            onClick={() => handleRetry(step.stepName)}
                            className="inline-flex items-center gap-1 px-2.5 py-1 text-xs font-medium text-blue-400 hover:text-blue-300 bg-blue-500/10 hover:bg-blue-500/20 rounded border border-blue-500/30 transition-all"
                          >
                            <RefreshCcw className="w-3 h-3" />
                            Retry
                          </button>
                        ) : (
                          <span className="text-xs text-slate-600">-</span>
                        )}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </div>
        </>
      )}
    </div>
  );
};
