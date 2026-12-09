import { useState } from "react";
import { AlertTriangle, Bot, CheckCircle2, Download, Send, ShieldCheck } from "lucide-react";
import { DataStateGuard, ModuleToolbar } from "../components/DataStateGuard";
import { useErpData } from "../context/ErpDataContext";
import {
  formatEpochDate,
  formatNumber,
  formatPkr,
  performIntegrityAudit,
  processErpAssistantQuery,
} from "../services/erpAccounting";
import type { ErpAssistantMessage, ErpRouteId } from "../types/erp";

interface ReportsPageProps {
  readonly onNavigate: (route: ErpRouteId) => void;
}

type ReportTab =
  | "PNL"
  | "BALANCE_SHEET"
  | "TRIAL_BALANCE"
  | "STOCK_VALUATION"
  | "AUDIT_LOGS"
  | "INTEGRITY_AUDIT"
  | "AI_ASSISTANT";

export function ReportsPage({ onNavigate }: ReportsPageProps) {
  const { profitAndLoss, balanceSheet, trialBalance, stoneBreakdown } = useErpData();
  const [activeTab, setActiveTab] = useState<ReportTab>("PNL");

  // AI Assistant Chat State
  const [chatInput, setChatInput] = useState("");
  const [messages, setMessages] = useState<readonly ErpAssistantMessage[]>([
    {
      id: "msg_intro",
      sender: "assistant",
      text: "Hello! I am your SALZA STONE ERP Assistant. Ask me anything about liquidity, raw blocks inventory, P&L, stock valuation, or pending-rate blocks.",
      timestamp: Date.now(),
    },
  ]);

  return (
    <DataStateGuard route="reports" moduleLabel="Reports" onNavigate={onNavigate}>
      {({ snapshot, showFinancials }) => {
        const tbTotalDebit = trialBalance.reduce((s, r) => s + r.debit, 0);
        const tbTotalCredit = trialBalance.reduce((s, r) => s + r.credit, 0);
        const isTbBalanced = Math.abs(tbTotalDebit - tbTotalCredit) < 0.01;
        const integrity = performIntegrityAudit(
          snapshot.accounts,
          snapshot.transactions,
          snapshot.journalEntries,
          snapshot.journalLines,
          snapshot.rawBlocks,
          snapshot.finishedSlabs
        );

        const handleSendChat = (e: React.FormEvent) => {
          e.preventDefault();
          if (!chatInput.trim()) return;
          const userMsg: ErpAssistantMessage = {
            id: `usr_${Date.now()}`,
            sender: "user",
            text: chatInput.trim(),
            timestamp: Date.now(),
          };
          const replyText = processErpAssistantQuery(chatInput, snapshot);
          const asstMsg: ErpAssistantMessage = {
            id: `ast_${Date.now()}`,
            sender: "assistant",
            text: replyText,
            timestamp: Date.now(),
          };
          setMessages((prev) => [...prev, userMsg, asstMsg]);
          setChatInput("");
        };

        const exportJsonBackup = () => {
          const blob = new Blob([JSON.stringify(snapshot, null, 2)], { type: "application/json" });
          const url = URL.createObjectURL(blob);
          const a = document.createElement("a");
          a.href = url;
          a.download = `salza_stone_erp_backup_${snapshot.orgId}_${Date.now()}.json`;
          a.click();
          URL.revokeObjectURL(url);
        };

        const exportTransactionsCsv = () => {
          const headers = ["TxnId", "Date", "Type", "Party", "Description", "Amount", "Paid", "Status", "Block"];
          const rows = snapshot.transactions.map((t) => [
            t.id,
            t.dateString,
            t.type,
            `"${(t.partyName ?? "").replace(/"/g, '""')}"`,
            `"${t.description.replace(/"/g, '""')}"`,
            t.amount,
            t.paidAmount ?? 0,
            t.paymentStatus ?? t.purchaseStatus,
            t.blockNumber ?? "",
          ]);
          const csv = [headers.join(","), ...rows.map((r) => r.join(","))].join("\n");
          const blob = new Blob([csv], { type: "text/csv;charset=utf-8;" });
          const url = URL.createObjectURL(blob);
          const a = document.createElement("a");
          a.href = url;
          a.download = `salza_stone_transactions_${snapshot.orgId}_${Date.now()}.csv`;
          a.click();
          URL.revokeObjectURL(url);
        };

        return (
          <div style={{ display: "flex", flexDirection: "column", gap: "18px" }}>
            <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", flexWrap: "wrap", gap: "12px" }}>
              <ModuleToolbar
                title="Financial Statements, AI Assistant & Integrity Audit"
                subtitle="Computed directly from Cloud Firestore using Android Room v6 accounting rules"
                showFinancials={showFinancials}
              />
              <div className="action-bar">
                <button type="button" className="btn" onClick={exportJsonBackup}>
                  <Download size={14} />
                  Export Backup JSON
                </button>
                <button type="button" className="btn" onClick={exportTransactionsCsv}>
                  <Download size={14} />
                  Export Transactions CSV
                </button>
              </div>
            </div>

            <div className="tab-bar">
              {(
                [
                  ["PNL", "Profit & Loss"],
                  ["BALANCE_SHEET", "Balance Sheet"],
                  ["TRIAL_BALANCE", "Trial Balance"],
                  ["STOCK_VALUATION", "Stock Valuation"],
                  ["AUDIT_LOGS", `Audit Logs (${snapshot.auditLogs.length})`],
                  ["INTEGRITY_AUDIT", "Integrity & Audit"],
                  ["AI_ASSISTANT", "ERP Assistant"],
                ] as const
              ).map(([tabId, label]) => (
                <button
                  key={tabId}
                  type="button"
                  className={`tab-btn ${activeTab === tabId ? "active" : ""}`}
                  onClick={() => setActiveTab(tabId)}
                >
                  {label}
                </button>
              ))}
            </div>

            {activeTab === "PNL" && profitAndLoss && (
              <div className="card">
                <div className="card-header">
                  <div>
                    <h2 className="card-title">Profit &amp; Loss Statement</h2>
                    <p className="card-subtitle">Revenue, Cost of Goods Sold &amp; Operating Expenses</p>
                  </div>
                  {profitAndLoss.hasProvisionalCosts && (
                    <span className="status-pill amber">
                      <AlertTriangle size={13} />
                      Provisional COGS ({profitAndLoss.pendingRateBlocksCount} pending blocks)
                    </span>
                  )}
                </div>

                <div className="table-wrap">
                  <table className="erp-table">
                    <tbody>
                      <tr>
                        <td>Finished Slab Sales Revenue</td>
                        <td className="mono text-right">
                          {formatPkr(profitAndLoss.finishedSlabSalesRevenue)}
                        </td>
                      </tr>
                      <tr>
                        <td>Raw Block Sales Revenue</td>
                        <td className="mono text-right">
                          {formatPkr(profitAndLoss.rawBlockSalesRevenue)}
                        </td>
                      </tr>
                      <tr>
                        <td>Other Income</td>
                        <td className="mono text-right">{formatPkr(profitAndLoss.otherIncome)}</td>
                      </tr>
                      <tr style={{ backgroundColor: "var(--bg-elevated)", fontWeight: 700 }}>
                        <td>Total Revenue</td>
                        <td className="mono text-right">{formatPkr(profitAndLoss.totalRevenue)}</td>
                      </tr>
                      <tr>
                        <td>Finished Slab COGS</td>
                        <td className="mono text-right">
                          {formatPkr(profitAndLoss.finishedSlabCOGS)}
                        </td>
                      </tr>
                      <tr>
                        <td>Raw Block COGS</td>
                        <td className="mono text-right">
                          {formatPkr(profitAndLoss.rawBlockTradingCOGS)}
                        </td>
                      </tr>
                      <tr>
                        <td>Cutting Costs Recorded (Info)</td>
                        <td className="mono text-right">{formatPkr(profitAndLoss.cuttingCosts)}</td>
                      </tr>
                      <tr style={{ backgroundColor: "var(--bg-elevated)", fontWeight: 700 }}>
                        <td>Gross Profit</td>
                        <td className="mono text-right">{formatPkr(profitAndLoss.grossProfit)}</td>
                      </tr>
                      {profitAndLoss.operatingExpenses.map((exp) => (
                        <tr key={exp.categoryName}>
                          <td style={{ paddingLeft: "28px", color: "var(--text-secondary)" }}>
                            {exp.categoryName}
                          </td>
                          <td className="mono text-right">{formatPkr(exp.amount)}</td>
                        </tr>
                      ))}
                      <tr>
                        <td style={{ fontWeight: 600 }}>Total Operating Expenses</td>
                        <td className="mono text-right" style={{ fontWeight: 600 }}>
                          {formatPkr(profitAndLoss.totalOperatingExpenses)}
                        </td>
                      </tr>
                      <tr style={{ backgroundColor: "var(--bg-elevated)", fontWeight: 700 }}>
                        <td>Net Profit</td>
                        <td
                          className="mono text-right"
                          style={{
                            color:
                              profitAndLoss.netProfit >= 0
                                ? "var(--profit-green)"
                                : "var(--loss-red)",
                            fontSize: "15px",
                          }}
                        >
                          {formatPkr(profitAndLoss.netProfit)}
                        </td>
                      </tr>
                    </tbody>
                  </table>
                </div>
              </div>
            )}

            {activeTab === "BALANCE_SHEET" && balanceSheet && (
              <div className="split-grid-2">
                <div className="card">
                  <div className="card-header">
                    <div>
                      <h2 className="card-title">Assets</h2>
                      <p className="card-subtitle">
                        Total Assets: <strong className="mono">{formatPkr(balanceSheet.totalAssets)}</strong>
                      </p>
                    </div>
                    {balanceSheet.hasProvisionalValuation && (
                      <span className="status-pill amber">Provisional Stock</span>
                    )}
                  </div>
                  <div className="table-wrap">
                    <table className="erp-table">
                      <tbody>
                        {balanceSheet.currentAssets.length === 0 ? (
                          <tr>
                            <td colSpan={2} className="empty-table-cell">
                              No non-zero asset accounts.
                            </td>
                          </tr>
                        ) : (
                          balanceSheet.currentAssets.map((a) => (
                            <tr key={a.name}>
                              <td>{a.name}</td>
                              <td className="mono text-right">{formatPkr(a.amount)}</td>
                            </tr>
                          ))
                        )}
                      </tbody>
                    </table>
                  </div>
                </div>

                <div className="card">
                  <div className="card-header">
                    <div>
                      <h2 className="card-title">Liabilities &amp; Equity</h2>
                      <p className="card-subtitle">
                        Total L + E:{" "}
                        <strong className="mono">
                          {formatPkr(balanceSheet.totalLiabilitiesAndEquity)}
                        </strong>
                      </p>
                    </div>
                  </div>
                  <div className="table-wrap">
                    <table className="erp-table">
                      <tbody>
                        {balanceSheet.currentLiabilities.map((l) => (
                          <tr key={l.name}>
                            <td>{l.name} (Liability)</td>
                            <td className="mono text-right">{formatPkr(l.amount)}</td>
                          </tr>
                        ))}
                        {balanceSheet.equityItems.map((e) => (
                          <tr key={e.name}>
                            <td>{e.name} (Equity)</td>
                            <td className="mono text-right">{formatPkr(e.amount)}</td>
                          </tr>
                        ))}
                        <tr>
                          <td style={{ fontWeight: 600 }}>Current Retained Earnings (Net Profit)</td>
                          <td className="mono text-right" style={{ fontWeight: 600 }}>
                            {formatPkr(balanceSheet.retainedEarnings)}
                          </td>
                        </tr>
                      </tbody>
                    </table>
                  </div>
                </div>
              </div>
            )}

            {activeTab === "TRIAL_BALANCE" && (
              <div className="card">
                <div className="card-header">
                  <div>
                    <h2 className="card-title">Trial Balance</h2>
                    <p className="card-subtitle">
                      Debits: <span className="mono">{formatPkr(tbTotalDebit)}</span> · Credits:{" "}
                      <span className="mono">{formatPkr(tbTotalCredit)}</span>
                    </p>
                  </div>
                  <span className={`status-pill ${isTbBalanced ? "spark" : "red"}`}>
                    {isTbBalanced ? <CheckCircle2 size={13} /> : <AlertTriangle size={13} />}
                    {isTbBalanced ? "Balanced (Delta 0.00)" : "Out of Balance"}
                  </span>
                </div>

                <div className="table-wrap">
                  <table className="erp-table">
                    <thead>
                      <tr>
                        <th>Code</th>
                        <th>Account Name</th>
                        <th>Category</th>
                        <th className="text-right">Debit</th>
                        <th className="text-right">Credit</th>
                      </tr>
                    </thead>
                    <tbody>
                      {trialBalance.length === 0 ? (
                        <tr>
                          <td colSpan={5} className="empty-table-cell">
                            No non-zero trial balance entries.
                          </td>
                        </tr>
                      ) : (
                        trialBalance.map((row) => (
                          <tr key={`${row.code}-${row.accountName}`}>
                            <td className="mono">{row.code}</td>
                            <td>{row.accountName}</td>
                            <td>
                              <span className="code-chip">{row.category}</span>
                            </td>
                            <td className="mono text-right">
                              {row.debit > 0.001 ? formatPkr(row.debit) : "—"}
                            </td>
                            <td className="mono text-right">
                              {row.credit > 0.001 ? formatPkr(row.credit) : "—"}
                            </td>
                          </tr>
                        ))
                      )}
                    </tbody>
                  </table>
                </div>
              </div>
            )}

            {activeTab === "STOCK_VALUATION" && (
              <div className="card">
                <div className="card-header">
                  <div>
                    <h2 className="card-title">Stone Color Valuation Breakdown</h2>
                    <p className="card-subtitle">Raw yard blocks + finished slab stock by color</p>
                  </div>
                </div>
                <div className="table-wrap">
                  <table className="erp-table">
                    <thead>
                      <tr>
                        <th>Stone Color</th>
                        <th className="text-right">RAW Weight (Tons)</th>
                        <th className="text-right">RAW Landed Value</th>
                        <th className="text-right">Available Slabs (Sqft)</th>
                        <th className="text-right">Slab Cost Value</th>
                      </tr>
                    </thead>
                    <tbody>
                      {stoneBreakdown.length === 0 ? (
                        <tr>
                          <td colSpan={5} className="empty-table-cell">
                            No stock items found.
                          </td>
                        </tr>
                      ) : (
                        stoneBreakdown.map((item) => (
                          <tr key={item.color}>
                            <td style={{ fontWeight: 600 }}>{item.color}</td>
                            <td className="mono text-right">{formatNumber(item.rawTons)}</td>
                            <td className="mono text-right">{formatPkr(item.rawValue)}</td>
                            <td className="mono text-right">{formatNumber(item.slabSqft, 1)}</td>
                            <td className="mono text-right">{formatPkr(item.slabValue)}</td>
                          </tr>
                        ))
                      )}
                    </tbody>
                  </table>
                </div>
              </div>
            )}

            {activeTab === "AUDIT_LOGS" && (
              <div className="card">
                <div className="card-header">
                  <div>
                    <h2 className="card-title">Immutable Organization Audit Logs</h2>
                    <p className="card-subtitle">Read-only trail from /organizations/salza_hq/audit_logs</p>
                  </div>
                </div>
                <div className="table-wrap">
                  <table className="erp-table">
                    <thead>
                      <tr>
                        <th>Date</th>
                        <th>Action</th>
                        <th>Details</th>
                        <th>Actor</th>
                      </tr>
                    </thead>
                    <tbody>
                      {snapshot.auditLogs.length === 0 ? (
                        <tr>
                          <td colSpan={4} className="empty-table-cell">
                            No audit logs recorded in Firestore.
                          </td>
                        </tr>
                      ) : (
                        snapshot.auditLogs.map((log) => (
                          <tr key={log.id}>
                            <td className="mono" style={{ whiteSpace: "nowrap" }}>
                              {formatEpochDate(log.timestamp)}
                            </td>
                            <td>
                              <span className="code-chip">{log.action}</span>
                            </td>
                            <td>{log.details}</td>
                            <td className="mono" style={{ fontSize: "12px" }}>
                              {log.authorEmail ?? log.authorUid ?? "Android/System"}
                            </td>
                          </tr>
                        ))
                      )}
                    </tbody>
                  </table>
                </div>
              </div>
            )}

            {activeTab === "INTEGRITY_AUDIT" && (
              <div className="card" style={{ display: "flex", flexDirection: "column", gap: "16px" }}>
                <div className="card-header">
                  <div>
                    <h2 className="card-title">Live Backup &amp; Accounting Integrity Audit</h2>
                    <p className="card-subtitle">Ported from Android BackupManager parity rules</p>
                  </div>
                  <span className={`status-pill ${integrity.isAccountingBalanced ? "spark" : "red"}`}>
                    <ShieldCheck size={14} />
                    {integrity.isAccountingBalanced ? "Audit Passed (Balanced)" : "Anomaly Detected"}
                  </span>
                </div>

                <div className="split-grid-3">
                  <div className="card" style={{ padding: "16px" }}>
                    <div className="kpi-label">Balanced Journal Entries</div>
                    <div className="kpi-value mono" style={{ fontSize: "20px" }}>
                      {integrity.balancedEntries} / {integrity.totalJournalEntries}
                    </div>
                    <div className="kpi-meta">Unbalanced: {integrity.unbalancedEntries.length}</div>
                  </div>
                  <div className="card" style={{ padding: "16px" }}>
                    <div className="kpi-label">Slab Stock Matching</div>
                    <div className="kpi-value mono" style={{ fontSize: "20px", color: integrity.mismatchedSlabStocks.length === 0 ? "var(--profit-green)" : "var(--loss-red)" }}>
                      {integrity.mismatchedSlabStocks.length === 0 ? "100% Valid" : `${integrity.mismatchedSlabStocks.length} Mismatches`}
                    </div>
                    <div className="kpi-meta">availableSqft + soldSqft == totalSqft</div>
                  </div>
                  <div className="card" style={{ padding: "16px" }}>
                    <div className="kpi-label">Trial Balance Delta</div>
                    <div className="kpi-value mono" style={{ fontSize: "20px" }}>
                      {formatPkr(integrity.trialBalanceDelta)}
                    </div>
                    <div className="kpi-meta">Assets vs L+E Balance</div>
                  </div>
                </div>

                <div style={{ padding: "16px", borderRadius: "10px", backgroundColor: "var(--bg-elevated)", border: "1px solid var(--border-subtle)" }}>
                  <h4 style={{ margin: "0 0 8px", fontSize: "14px" }}>Audit Summary Report</h4>
                  <p style={{ margin: 0, fontSize: "13px", color: "var(--text-secondary)", lineHeight: 1.6 }}>
                    {integrity.summaryText}
                  </p>
                </div>
              </div>
            )}

            {activeTab === "AI_ASSISTANT" && (
              <div className="card" style={{ display: "flex", flexDirection: "column", height: "600px" }}>
                <div className="card-header" style={{ borderBottom: "1px solid var(--border-subtle)", paddingBottom: "12px" }}>
                  <div>
                    <h2 className="card-title" style={{ display: "flex", alignItems: "center", gap: "8px" }}>
                      <Bot size={18} style={{ color: "var(--gold-primary)" }} />
                      SALZA STONE ERP Assistant
                    </h2>
                    <p className="card-subtitle">Live Q&amp;A on ledger accounts, inventory, and profit &amp; loss</p>
                  </div>
                </div>

                <div style={{ flex: 1, overflowY: "auto", padding: "16px", display: "flex", flexDirection: "column", gap: "12px" }}>
                  {messages.map((m) => (
                    <div
                      key={m.id}
                      style={{
                        alignSelf: m.sender === "user" ? "flex-end" : "flex-start",
                        maxWidth: "75%",
                        padding: "12px 16px",
                        borderRadius: "12px",
                        backgroundColor: m.sender === "user" ? "var(--gold-primary)" : "var(--bg-elevated)",
                        color: m.sender === "user" ? "var(--on-gold)" : "var(--text-primary)",
                        fontSize: "13.5px",
                        lineHeight: 1.5,
                        boxShadow: "var(--shadow-card)",
                      }}
                    >
                      <div style={{ fontSize: "11px", opacity: 0.8, marginBottom: "4px" }}>
                        {m.sender === "user" ? "You" : "ERP Assistant"} · {new Date(m.timestamp).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" })}
                      </div>
                      <div>{m.text}</div>
                    </div>
                  ))}
                </div>

                <div style={{ padding: "12px 16px", borderTop: "1px solid var(--border-subtle)", backgroundColor: "var(--bg-surface)" }}>
                  <div style={{ display: "flex", gap: "8px", marginBottom: "8px", flexWrap: "wrap" }}>
                    {[
                      "What is our cash balance?",
                      "How many raw blocks in yard?",
                      "Summarize Profit and Loss",
                      "Check pending-rate blocks",
                    ].map((prompt) => (
                      <button
                        key={prompt}
                        type="button"
                        className="btn"
                        style={{ fontSize: "11.5px", padding: "4px 10px" }}
                        onClick={() => {
                          setChatInput(prompt);
                        }}
                      >
                        {prompt}
                      </button>
                    ))}
                  </div>
                  <form onSubmit={handleSendChat} style={{ display: "flex", gap: "10px" }}>
                    <input
                      type="text"
                      className="erp-input"
                      placeholder="Ask ERP Assistant about sales, inventory, liquidity..."
                      value={chatInput}
                      onChange={(e) => setChatInput(e.target.value)}
                      style={{ flex: 1 }}
                    />
                    <button type="submit" className="btn btn-gold">
                      <Send size={15} />
                      Send
                    </button>
                  </form>
                </div>
              </div>
            )}
          </div>
        );
      }}
    </DataStateGuard>
  );
}
