import React, { useCallback, useEffect, useState } from 'react';
import { Play, RefreshCw, Inbox, ChevronLeft, ChevronRight } from 'lucide-react';
import { WorkflowExecution } from '../types';
import { StatusBadge } from './StatusBadge';
import { formatStepName, formatTimestamp } from '../lib/format';
import * as api from '../api/client';

interface ExecutionsPageProps {
  onSelectExecution: (id: string) => void;
  onStartNew: () => void;
}

const PAGE_SIZE = 10;

export const ExecutionsPage: React.FC<ExecutionsPageProps> = ({ onSelectExecution, onStartNew }) => {
  const [executions, setExecutions] = useState<WorkflowExecution[]>([]);
  const [page, setPage] = useState(0);
  const [totalPages, setTotalPages] = useState(1);
  const [totalElements, setTotalElements] = useState(0);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [autoRefresh, setAutoRefresh] = useState(true);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const result = await api.fetchExecutionsPage(undefined, page, PAGE_SIZE);
      setExecutions(result.content);
      setTotalPages(Math.max(result.totalPages, 1));
      setTotalElements(result.totalElements);
    } catch (err: any) {
      setError('Backend not reachable. Start the engine to load executions.');
    } finally {
      setLoading(false);
    }
  }, [page]);

  useEffect(() => {
    load();
  }, [load]);

  // Live updates over SSE: the server pushes a change notification whenever any
  // execution changes, so the list refreshes without polling.
  useEffect(() => {
    if (!autoRefresh) return;
    const source = api.openExecutionsListStream(() => load());
    return () => source.close();
  }, [autoRefresh, load]);

  const currentStepName = (exec: WorkflowExecution) => {
    if (!exec.steps || exec.steps.length === 0) return '-';
    const current = exec.steps[exec.currentStepIndex] ?? exec.steps[exec.steps.length - 1];
    return formatStepName(current.stepName);
  };

  return (
    <div className="max-w-6xl mx-auto">
      {/* Page Header */}
      <div className="flex items-center justify-between mb-6">
        <div>
          <h1 className="text-2xl font-bold text-white tracking-tight">Workflows</h1>
          <p className="text-sm text-slate-400 mt-0.5">
            All workflow executions and their latest status.
          </p>
        </div>
        <div className="flex items-center gap-3">
          <button
            onClick={() => setAutoRefresh((v) => !v)}
            title={autoRefresh ? 'Auto-refresh active' : 'Auto-refresh paused'}
            className={`flex items-center gap-1.5 px-3 py-2 rounded-lg text-xs font-medium border transition-colors ${
              autoRefresh
                ? 'bg-slate-800/80 text-blue-400 border-blue-500/30'
                : 'bg-slate-900 text-slate-400 border-slate-800 hover:text-slate-200'
            }`}
          >
            <RefreshCw className={`w-3.5 h-3.5 ${autoRefresh ? 'animate-spin' : ''}`} style={{ animationDuration: '3s' }} />
            <span>Live</span>
          </button>
          <button
            onClick={onStartNew}
            className="flex items-center gap-2 px-4 py-2.5 rounded-lg text-sm font-semibold bg-blue-600 hover:bg-blue-500 active:bg-blue-700 text-white shadow-lg shadow-blue-600/25 transition-all"
          >
            <Play className="w-4 h-4 fill-white" />
            <span>Start New Workflow</span>
          </button>
        </div>
      </div>

      {/* Executions Table */}
      <div className="bg-[#101520] border border-slate-800/80 rounded-xl overflow-hidden shadow-xl">
        <div className="overflow-x-auto">
          <table className="w-full text-left text-sm">
            <thead>
              <tr className="border-b border-slate-800/60 text-xs font-semibold text-slate-400 uppercase tracking-wider bg-slate-900/40">
                <th className="px-6 py-3.5">Order Id</th>
                <th className="px-6 py-3.5">Step</th>
                <th className="px-6 py-3.5">Workflow Status</th>
                <th className="px-6 py-3.5">Started At</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-800/50">
              {loading && executions.length === 0 && (
                <tr>
                  <td colSpan={4} className="px-6 py-16 text-center text-slate-500 text-sm">
                    Loading executions...
                  </td>
                </tr>
              )}

              {!loading && executions.length === 0 && (
                <tr>
                  <td colSpan={4} className="px-6 py-16">
                    <div className="flex flex-col items-center justify-center text-center text-slate-500">
                      <Inbox className="w-8 h-8 text-slate-700 mb-3" />
                      <p className="text-sm">{error ?? 'No executions yet.'}</p>
                      {!error && (
                        <button
                          onClick={onStartNew}
                          className="mt-4 text-xs font-medium text-blue-400 hover:text-blue-300"
                        >
                          Start your first workflow
                        </button>
                      )}
                    </div>
                  </td>
                </tr>
              )}

              {executions.map((exec) => (
                <tr
                  key={exec.id}
                  onClick={() => onSelectExecution(exec.id)}
                  className="cursor-pointer hover:bg-slate-800/40 transition-colors"
                >
                  <td className="px-6 py-4">
                    <div className="font-mono text-xs text-slate-200">{exec.orderId}</div>
                    <div className="text-[11px] text-slate-500 mt-0.5 capitalize">
                      {exec.workflowName?.replace(/-/g, ' ')}
                    </div>
                  </td>
                  <td className="px-6 py-4">
                    <span className="text-xs font-medium text-slate-300">{currentStepName(exec)}</span>
                  </td>
                  <td className="px-6 py-4">
                    <StatusBadge status={exec.status} />
                  </td>
                  <td className="px-6 py-4 text-xs text-slate-400 font-mono whitespace-nowrap">
                    {formatTimestamp(exec.createdAt)}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>

        {/* Pagination Footer */}
        <div className="flex items-center justify-between px-6 py-3 border-t border-slate-800/60 bg-slate-900/30">
          <span className="text-[11px] font-mono text-slate-500">
            {totalElements} execution{totalElements === 1 ? '' : 's'}
          </span>
          <div className="flex items-center gap-2">
            <button
              onClick={() => setPage((p) => Math.max(p - 1, 0))}
              disabled={page === 0}
              className="p-1.5 rounded-lg text-slate-400 hover:text-white hover:bg-slate-800 disabled:text-slate-700 disabled:hover:bg-transparent transition-colors"
            >
              <ChevronLeft className="w-4 h-4" />
            </button>
            <span className="text-[11px] font-mono text-slate-400">
              Page {page + 1} / {totalPages}
            </span>
            <button
              onClick={() => setPage((p) => Math.min(p + 1, totalPages - 1))}
              disabled={page >= totalPages - 1}
              className="p-1.5 rounded-lg text-slate-400 hover:text-white hover:bg-slate-800 disabled:text-slate-700 disabled:hover:bg-transparent transition-colors"
            >
              <ChevronRight className="w-4 h-4" />
            </button>
          </div>
        </div>
      </div>
    </div>
  );
};
