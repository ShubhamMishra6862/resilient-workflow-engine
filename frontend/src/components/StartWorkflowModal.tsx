import React, { useEffect, useState } from 'react';
import { X, Play, Sparkles } from 'lucide-react';
import { StartWorkflowParams, WorkflowDefinition } from '../types';

interface StartWorkflowModalProps {
  isOpen: boolean;
  onClose: () => void;
  onSubmit: (workflowName: string, params: StartWorkflowParams) => void;
  workflows: WorkflowDefinition[];
  initialWorkflowName: string;
}

export const StartWorkflowModal: React.FC<StartWorkflowModalProps> = ({
  isOpen,
  onClose,
  onSubmit,
  workflows,
  initialWorkflowName,
}) => {
  const [workflowName, setWorkflowName] = useState(initialWorkflowName);
  const [orderId, setOrderId] = useState('');
  const [amount, setAmount] = useState('149.99');
  const [email, setEmail] = useState('alice@example.com');
  const [simulateFailure, setSimulateFailure] = useState(false);
  const [sagaCompensation, setSagaCompensation] = useState(false);

  // Reset defaults each time the modal is opened.
  useEffect(() => {
    if (!isOpen) return;
    setWorkflowName(initialWorkflowName);
    setOrderId(`ORD-${Math.floor(10000 + Math.random() * 90000)}`);
    setAmount('149.99');
    setEmail('alice@example.com');
    setSimulateFailure(false);
    setSagaCompensation(false);
  }, [isOpen, initialWorkflowName]);

  if (!isOpen) return null;

  const workflowOptions =
    workflows.length > 0
      ? workflows.map((w) => ({ value: w.name, label: `${w.name.replace(/-/g, ' ')} (v${w.version})` }))
      : [{ value: 'order-processing', label: 'order processing' }];

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    onSubmit(workflowName, {
      orderId,
      amount: Number(amount),
      customerEmail: email,
      simulateFailure,
      failAttempts: simulateFailure ? 1 : 0,
      failPermanently: sagaCompensation,
    });
    onClose();
  };

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/70 backdrop-blur-sm">
      <div className="w-full max-w-lg bg-[#111723] border border-slate-800 rounded-2xl shadow-2xl overflow-hidden">
        {/* Header */}
        <div className="flex items-center justify-between px-6 py-4 border-b border-slate-800 bg-slate-900/40">
          <div className="flex items-center gap-2.5">
            <div className="p-2 rounded-lg bg-blue-500/10 text-blue-400">
              <Play className="w-4 h-4 fill-blue-400" />
            </div>
            <h2 className="text-base font-semibold text-white">Start New Workflow</h2>
          </div>
          <button
            onClick={onClose}
            className="p-1 rounded-lg text-slate-400 hover:text-white hover:bg-slate-800 transition-colors"
          >
            <X className="w-5 h-5" />
          </button>
        </div>

        {/* Form Body */}
        <form onSubmit={handleSubmit} className="p-6 space-y-4">
          <div>
            <label className="block text-xs font-medium text-slate-300 mb-1.5">Workflow Type</label>
            <select
              value={workflowName}
              onChange={(e) => setWorkflowName(e.target.value)}
              className="w-full px-3 py-2 bg-slate-900 border border-slate-700 rounded-lg text-xs text-slate-200 capitalize focus:outline-none focus:border-blue-500"
            >
              {workflowOptions.map((opt) => (
                <option key={opt.value} value={opt.value} className="capitalize">
                  {opt.label}
                </option>
              ))}
            </select>
          </div>

          <div className="grid grid-cols-2 gap-4">
            <div>
              <label className="block text-xs font-medium text-slate-300 mb-1.5">Order Id</label>
              <input
                type="text"
                value={orderId}
                onChange={(e) => setOrderId(e.target.value)}
                required
                className="w-full px-3 py-2 bg-slate-900 border border-slate-700 rounded-lg text-xs font-mono text-slate-200 focus:outline-none focus:border-blue-500"
              />
            </div>
            <div>
              <label className="block text-xs font-medium text-slate-300 mb-1.5">Amount ($)</label>
              <input
                type="number"
                step="0.01"
                value={amount}
                onChange={(e) => setAmount(e.target.value)}
                required
                className="w-full px-3 py-2 bg-slate-900 border border-slate-700 rounded-lg text-xs font-mono text-slate-200 focus:outline-none focus:border-blue-500"
              />
            </div>
          </div>

          <div>
            <label className="block text-xs font-medium text-slate-300 mb-1.5">Email</label>
            <input
              type="email"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              required
              className="w-full px-3 py-2 bg-slate-900 border border-slate-700 rounded-lg text-xs text-slate-200 focus:outline-none focus:border-blue-500"
            />
          </div>

          {/* Fault Injection */}
          <div className="space-y-3 bg-slate-950/60 p-3.5 rounded-xl border border-slate-800/80">
            <label className="flex items-start gap-2.5 cursor-pointer">
              <input
                type="checkbox"
                checked={simulateFailure}
                disabled={sagaCompensation}
                onChange={(e) => setSimulateFailure(e.target.checked)}
                className="mt-0.5 rounded border-slate-700 text-blue-600 bg-slate-900"
              />
              <div>
                <span className="text-xs font-medium text-slate-200">Simulate Transient Failure</span>
                <p className="text-[11px] text-slate-500 mt-0.5 leading-tight">
                  Tests exponential backoff with jitter and DB-driven retry scheduling.
                </p>
              </div>
            </label>

            <label className="flex items-start gap-2.5 cursor-pointer pt-2 border-t border-slate-800/60">
              <input
                type="checkbox"
                checked={sagaCompensation}
                onChange={(e) => {
                  setSagaCompensation(e.target.checked);
                  if (e.target.checked) setSimulateFailure(false);
                }}
                className="mt-0.5 rounded border-slate-700 text-purple-600 bg-slate-900"
              />
              <div>
                <span className="text-xs font-medium text-purple-300">Trigger Saga backward compensation</span>
                <p className="text-[11px] text-slate-500 mt-0.5 leading-tight">
                  Unrecoverable failure rolls back and refunds previously completed steps in reverse order.
                </p>
              </div>
            </label>
          </div>

          {/* Actions */}
          <div className="flex items-center justify-end gap-3 pt-4 border-t border-slate-800/80">
            <button
              type="button"
              onClick={onClose}
              className="px-4 py-2 text-xs font-medium text-slate-400 hover:text-slate-200 hover:bg-slate-800 rounded-lg transition-colors"
            >
              Close
            </button>
            <button
              type="submit"
              className="flex items-center gap-1.5 px-4 py-2 text-xs font-semibold text-white bg-blue-600 hover:bg-blue-500 active:bg-blue-700 rounded-lg shadow-md shadow-blue-600/30 transition-all"
            >
              <Sparkles className="w-3.5 h-3.5" />
              <span>Launch Execution</span>
            </button>
          </div>
        </form>
      </div>
    </div>
  );
};
