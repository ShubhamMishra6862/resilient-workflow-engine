import React, { useEffect, useState } from 'react';
import { Sidebar, NavTab } from './components/Sidebar';
import { ExecutionsPage } from './components/ExecutionsPage';
import { StepsPage } from './components/StepsPage';
import { HistoryPage } from './components/HistoryPage';
import { StartWorkflowModal } from './components/StartWorkflowModal';
import { WorkflowDefinition, StartWorkflowParams } from './types';
import * as api from './api/client';
import { useClipboardShortcuts } from './lib/shortcuts';
import { Info, CheckCircle2 } from 'lucide-react';

export const App: React.FC = () => {
  useClipboardShortcuts();
  const [currentTab, setCurrentTab] = useState<NavTab>('executions');
  const [selectedExecutionId, setSelectedExecutionId] = useState<string | null>(null);
  const [isStartModalOpen, setIsStartModalOpen] = useState(false);
  const [workflows, setWorkflows] = useState<WorkflowDefinition[]>([]);
  const [notification, setNotification] = useState<string | null>(null);

  const showNotification = (msg: string) => {
    setNotification(msg);
    setTimeout(() => setNotification(null), 4500);
  };

  // Load workflow definitions for the launch modal dropdown.
  useEffect(() => {
    const loadWorkflows = async () => {
      try {
        const list = await api.fetchWorkflows();
        if (list && list.length > 0) setWorkflows(list);
      } catch (err) {
        console.warn('Backend not yet reachable, rendering in preview mode', err);
      }
    };
    loadWorkflows();
  }, []);

  const handleStartWorkflow = async (workflowName: string, params: StartWorkflowParams) => {
    try {
      showNotification('Launching resilient workflow execution...');
      const created = await api.startWorkflow(workflowName, params);
      setSelectedExecutionId(created.id);
      setCurrentTab('steps');
      showNotification(`Execution started: ${created.orderId}`);
    } catch (err: any) {
      showNotification(`Failed to start: ${err.message}`);
    }
  };

  const openExecutionSteps = (id: string) => {
    setSelectedExecutionId(id);
    setCurrentTab('steps');
  };

  const openExecutionLogs = (id: string) => {
    setSelectedExecutionId(id);
    setCurrentTab('history');
  };

  return (
    <div className="flex h-screen bg-[#0c1017] text-slate-100 antialiased overflow-hidden">
      {/* Left Navigation Sidebar */}
      <Sidebar currentTab={currentTab} onSelectTab={setCurrentTab} />

      {/* Main Content Viewport */}
      <main className="flex-1 overflow-y-auto px-8 py-6">
        {/* Floating Notification */}
        {notification && (
          <div className="fixed top-5 right-6 z-50 flex items-center gap-2.5 px-4 py-2.5 rounded-xl bg-slate-900 border border-blue-500/40 text-blue-300 text-xs shadow-2xl">
            {notification.toLowerCase().includes('started') ? (
              <CheckCircle2 className="w-4 h-4 text-emerald-400" />
            ) : (
              <Info className="w-4 h-4 text-blue-400" />
            )}
            <span>{notification}</span>
          </div>
        )}

        {currentTab === 'executions' && (
          <ExecutionsPage
            onSelectExecution={openExecutionSteps}
            onStartNew={() => setIsStartModalOpen(true)}
          />
        )}

        {currentTab === 'steps' && (
          <StepsPage
            executionId={selectedExecutionId}
            onSelectExecution={setSelectedExecutionId}
            onViewLogs={openExecutionLogs}
            showNotification={showNotification}
          />
        )}

        {currentTab === 'history' && (
          <HistoryPage
            executionId={selectedExecutionId}
            onExecutionIdChange={setSelectedExecutionId}
          />
        )}
      </main>

      {/* Start Workflow Modal */}
      <StartWorkflowModal
        isOpen={isStartModalOpen}
        onClose={() => setIsStartModalOpen(false)}
        onSubmit={handleStartWorkflow}
        workflows={workflows}
        initialWorkflowName={workflows[0]?.name || 'order-processing'}
      />
    </div>
  );
};

export default App;
