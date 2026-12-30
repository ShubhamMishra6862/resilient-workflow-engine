import React, { useCallback, useEffect, useState } from 'react';
import {
  Search,
  RefreshCw,
  ScrollText,
  Terminal,
  CheckCircle2,
  AlertTriangle,
  RotateCcw,
  XCircle,
  Clock,
  ChevronLeft,
  ChevronRight,
} from 'lucide-react';
import { WorkflowEvent } from '../types';
import { formatTimestamp } from '../lib/format';
import * as api from '../api/client';

interface HistoryPageProps {
  executionId: string | null;
  onExecutionIdChange: (id: string) => void;
}

const PAGE_SIZE = 10;

const eventBadge = (eventType: string) => {
  switch (eventType) {
    case 'WORKFLOW_STARTED':
    case 'STEP_STARTED':
      return { bg: 'bg-blue-500/10 text-blue-400 border-blue-500/30', icon: Terminal };
    case 'STEP_COMPLETED':
    case 'WORKFLOW_COMPLETED':
      return { bg: 'bg-emerald-500/10 text-emerald-400 border-emerald-500/30', icon: CheckCircle2 };
    case 'STEP_RETRY_SCHEDULED':
      return { bg: 'bg-amber-500/10 text-amber-400 border-amber-500/30', icon: AlertTriangle };
    case 'STEP_RECOVERED':
      return { bg: 'bg-cyan-500/10 text-cyan-400 border-cyan-500/30', icon: RotateCcw };
    case 'COMPENSATION_STARTED':
    case 'STEP_COMPENSATED':
      return { bg: 'bg-purple-500/10 text-purple-400 border-purple-500/30', icon: RotateCcw };
    case 'STEP_FAILED':
    case 'WORKFLOW_FAILED':
      return { bg: 'bg-rose-500/10 text-rose-400 border-rose-500/30', icon: XCircle };
    default:
      return { bg: 'bg-slate-800 text-slate-300 border-slate-700', icon: Clock };
  }
};

export const HistoryPage: React.FC<HistoryPageProps> = ({ executionId, onExecutionIdChange }) => {
  const [inputValue, setInputValue] = useState(executionId ?? '');
  const [activeId, setActiveId] = useState<string | null>(executionId);
  const [events, setEvents] = useState<WorkflowEvent[]>([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [page, setPage] = useState(0);

  const loadEvents = useCallback(async (idOrOrderId: string) => {
    setLoading(true);
    setError(null);
    setPage(0);
    try {
      // Resolve by internal id or business order id, then load its event log.
      const execution = await api.fetchExecution(idOrOrderId);
      const result = await api.fetchEvents(execution.id);
      setEvents(result);
      setActiveId(execution.orderId);
      setInputValue(execution.orderId);
    } catch (err) {
      setEvents([]);
      setActiveId(idOrOrderId);
      setError(`No event logs found for "${idOrOrderId}".`);
    } finally {
      setLoading(false);
    }
  }, []);

  // Default: show the most recent execution's logs, or the one already selected.
  useEffect(() => {
    if (executionId) {
      setInputValue(executionId);
      loadEvents(executionId);
      return;
    }
    let cancelled = false;
    (async () => {
      try {
        const latest = await api.fetchExecutionsPage(undefined, 0, 1);
        const orderId = latest.content[0]?.orderId;
        if (orderId && !cancelled) {
          setInputValue(orderId);
          loadEvents(orderId);
        }
      } catch {
        /* no executions yet */
      }
    })();
    return () => {
      cancelled = true;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [executionId]);

  const handleSearch = (e: React.FormEvent) => {
    e.preventDefault();
    const id = inputValue.trim();
    if (!id) return;
    loadEvents(id);
    onExecutionIdChange(id);
  };

  const totalPages = Math.max(Math.ceil(events.length / PAGE_SIZE), 1);
  const pageEvents = events.slice(page * PAGE_SIZE, page * PAGE_SIZE + PAGE_SIZE);

  return (
    <div className="max-w-6xl mx-auto">
      {/* Page Header */}
      <div className="flex items-center justify-between mb-6">
        <div>
          <h1 className="text-2xl font-bold text-white tracking-tight">History</h1>
          <p className="text-sm text-slate-400 mt-0.5">
            Full append-only event log of everything that happened during an execution.
          </p>
        </div>
        {activeId && (
          <button
            onClick={() => loadEvents(activeId)}
            className="flex items-center gap-1.5 px-3 py-2 rounded-lg text-xs font-medium text-slate-300 hover:text-white bg-slate-800/60 hover:bg-slate-800 border border-slate-700/60 transition-colors"
          >
            <RefreshCw className={`w-3.5 h-3.5 ${loading ? 'animate-spin' : ''}`} />
            <span>Refresh</span>
          </button>
        )}
      </div>

      {/* Search */}
      <form onSubmit={handleSearch} className="flex items-center gap-3 mb-6">
        <div className="relative flex-1 max-w-xl">
          <Search className="absolute left-3.5 top-1/2 -translate-y-1/2 w-4 h-4 text-slate-500" />
          <input
            type="text"
            value={inputValue}
            onChange={(e) => setInputValue(e.target.value)}
            placeholder="Search order id"
            className="w-full pl-10 pr-4 py-2.5 bg-slate-900 border border-slate-700 rounded-lg text-sm font-mono text-slate-200 placeholder:text-slate-600 focus:outline-none focus:border-blue-500"
          />
        </div>
        <button
          type="submit"
          className="px-4 py-2.5 rounded-lg text-sm font-semibold bg-blue-600 hover:bg-blue-500 active:bg-blue-700 text-white shadow-lg shadow-blue-600/25 transition-all"
        >
          Search Logs
        </button>
      </form>

      {/* Log list */}
      <div className="bg-[#101520] border border-slate-800/80 rounded-xl overflow-hidden shadow-xl">
        <div className="px-6 py-4 border-b border-slate-800/80 flex items-center justify-between">
          <div>
            <h2 className="text-base font-semibold text-white tracking-tight">Activity Log</h2>
            <p className="text-xs text-slate-500 font-mono mt-0.5">
              {activeId ? activeId : 'No order selected'}
            </p>
          </div>
          <span className="text-[11px] font-mono text-slate-500">{events.length} events</span>
        </div>

        <div className="p-6 space-y-3 min-h-[200px]">
          {loading && <div className="text-center py-10 text-slate-500 text-sm">Loading logs...</div>}

          {!loading && events.length === 0 && (
            <div className="flex flex-col items-center justify-center py-10 text-center text-slate-500">
              <ScrollText className="w-8 h-8 text-slate-700 mb-3" />
              <p className="text-sm">{error ?? 'No event logs captured yet.'}</p>
            </div>
          )}

          {!loading &&
            pageEvents.map((evt) => {
              const badge = eventBadge(evt.eventType);
              const Icon = badge.icon;
              let detail: unknown = null;
              if (evt.detailJson) {
                try {
                  detail = JSON.parse(evt.detailJson);
                } catch {
                  detail = evt.detailJson;
                }
              }
              return (
                <div
                  key={evt.id}
                  className="p-4 rounded-xl bg-slate-900/60 border border-slate-800/80 hover:border-slate-700/80 transition-colors"
                >
                  <div className="flex items-center justify-between mb-1">
                    <div className="flex items-center gap-2">
                      <span className={`inline-flex items-center gap-1.5 px-2.5 py-0.5 rounded-full text-[11px] font-semibold border ${badge.bg}`}>
                        <Icon className="w-3 h-3" />
                        {evt.eventType}
                      </span>
                      {evt.stepName && (
                        <span className="text-xs font-semibold text-slate-300">{evt.stepName}</span>
                      )}
                    </div>
                    <span className="text-[11px] font-mono text-slate-500">{formatTimestamp(evt.createdAt)}</span>
                  </div>
                  {detail !== null && (
                    <pre className="mt-2 bg-black/40 rounded-lg p-2.5 border border-slate-800/60 text-[11px] font-mono text-slate-400 whitespace-pre-wrap overflow-x-auto">
                      {typeof detail === 'string' ? detail : JSON.stringify(detail, null, 2)}
                    </pre>
                  )}
                </div>
              );
            })}
        </div>

        {/* Pagination */}
        {events.length > 0 && (
          <div className="flex items-center justify-between px-6 py-3 border-t border-slate-800/60 bg-slate-900/30">
            <span className="text-[11px] font-mono text-slate-500">
              Showing {page * PAGE_SIZE + 1}-{Math.min((page + 1) * PAGE_SIZE, events.length)} of {events.length}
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
        )}
      </div>
    </div>
  );
};
