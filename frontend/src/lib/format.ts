import { StepStatus, WorkflowStatus } from '../types';

/** "ValidateOrder" -> "Validate Order" */
export const formatStepName = (name: string) =>
  name.replace(/([A-Z])/g, ' $1').trim();

/** ISO string -> "Oct 10, 2024 10:24:11" */
export const formatTimestamp = (iso: string | null) => {
  if (!iso) return '-';
  try {
    const d = new Date(iso);
    const date = d.toLocaleDateString('en-US', {
      month: 'short',
      day: 'numeric',
      year: 'numeric',
    });
    const time = d.toLocaleTimeString('en-US', {
      hour: '2-digit',
      minute: '2-digit',
      second: '2-digit',
      hour12: false,
    });
    return `${date} ${time}`;
  } catch {
    return iso;
  }
};

export const formatDuration = (ms: number | null, status: StepStatus) => {
  if (status === 'RUNNING') return 'Running...';
  if (!ms) return '-';
  return `${(ms / 1000).toFixed(1)}s`;
};

type AnyStatus = WorkflowStatus | StepStatus;

interface StatusStyle {
  label: string;
  dot: string;
  text: string;
  pulse?: boolean;
}

const STATUS_STYLES: Record<AnyStatus, StatusStyle> = {
  RUNNING: { label: 'In Progress', dot: 'bg-blue-400', text: 'text-blue-400', pulse: true },
  COMPLETED: { label: 'Completed', dot: 'bg-emerald-400', text: 'text-emerald-400' },
  SUCCESS: { label: 'Success', dot: 'bg-emerald-400', text: 'text-emerald-400' },
  RETRY_SCHEDULED: { label: 'Retrying', dot: 'bg-amber-400', text: 'text-amber-400' },
  COMPENSATING: { label: 'Compensating', dot: 'bg-purple-400', text: 'text-purple-400', pulse: true },
  COMPENSATED: { label: 'Compensated', dot: 'bg-purple-400', text: 'text-purple-400' },
  FAILED: { label: 'Failed', dot: 'bg-rose-400', text: 'text-rose-400' },
  CANCELLED: { label: 'Cancelled', dot: 'bg-slate-500', text: 'text-slate-400' },
  PENDING: { label: 'Pending', dot: 'bg-slate-600', text: 'text-slate-400' },
};

export const getStatusStyle = (status: AnyStatus): StatusStyle =>
  STATUS_STYLES[status] ?? STATUS_STYLES.PENDING;
