import React from 'react';
import { StepStatus, WorkflowStatus } from '../types';
import { getStatusStyle } from '../lib/format';

interface StatusBadgeProps {
  status: WorkflowStatus | StepStatus;
}

export const StatusBadge: React.FC<StatusBadgeProps> = ({ status }) => {
  const style = getStatusStyle(status);
  return (
    <span className={`inline-flex items-center gap-2 text-xs font-medium ${style.text}`}>
      <span className={`w-2 h-2 rounded-full ${style.dot} ${style.pulse ? 'animate-ping' : ''}`} />
      {style.label}
    </span>
  );
};
