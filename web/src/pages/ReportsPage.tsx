import { useState } from "react";
import { AlertTriangle, CheckCircle2 } from "lucide-react";
import { DataStateGuard, ModuleToolbar } from "../components/DataStateGuard";
import { useErpData } from "../context/ErpDataContext";
import { formatEpochDate, formatNumber, formatPkr } from "../services/erpAccounting";
import type { ErpRouteId } from "../types/erp";

interface ReportsPageProps {
  readonly onNavigate: (route: ErpRouteId) => void;
}

type ReportTab = "PNL" | "BALANCE_SHEET" | "TRIAL_BALANCE" | "STOCK_VALUATION" | "AUDIT_LOGS";

export function ReportsPage({ onNavigate }: ReportsPageProps) {
  const { profitAndLoss, balanceSheet, trialBalance, stoneBreakdown } = useErpData();
  const [activeTab, setActiveTab] = useState<ReportTab>("PNL");

  return (
    <DataStateGuard route="reports" moduleLabel="Reports" onNavigate={onNavigate}>
      {({ snapshot, showFinancials }) => {
        const tbTotalDebit = trialBalance.reduce((s, r) => s + r.debit, 0);
        const tbTotalCredit = trialBalance.reduce((s, r) => s + r.credit, 0);
        const isTbBalanced = Math.abs(tbTotalDebit - tbTotalCredit) < 0.01;

        return (
          <div style={{ display: "flex", flexDirection: "column", gap: "18px" }}>
            <ModuleToolbar
              title="Financial Statements & Audit Explorer"
              subtitle="Computed directly from Cloud Firestore using Android Room v6 accounting rules"
              showFinancials={showFinancials}
            />

            <div className="tab-bar">
              {(
                [
                  ["PNL", "Profit & Loss"],
                  ["BALANCE_SHEET", "Balance Sheet"],
                  ["TRIAL_BALANCE", "Trial Balance"],
                  ["STOCK_VALUATION", "Stock Valuation"],
                  ["AUDIT_LOGS", `Audit Logs (${snapshot.auditLogs.length})`],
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
          </div>
        );
      }}
    </DataStateGuard>
  );
}
