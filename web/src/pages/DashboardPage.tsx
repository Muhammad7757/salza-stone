import {
  AlertTriangle,
  ArrowUpRight,
  Boxes,
  Landmark,
  Layers,
  ReceiptText,
  TrendingUp,
  Wallet,
} from "lucide-react";
import { DataStateGuard, ModuleToolbar } from "../components/DataStateGuard";
import { useErpData } from "../context/ErpDataContext";
import { formatNumber, formatPkr, isActiveTransaction } from "../services/erpAccounting";
import type { ErpRouteId } from "../types/erp";

interface DashboardPageProps {
  readonly onNavigate: (route: ErpRouteId) => void;
}

export function DashboardPage({ onNavigate }: DashboardPageProps) {
  const { dashboardSummary, stoneBreakdown, monthlyTrends } = useErpData();

  return (
    <DataStateGuard route="dashboard" moduleLabel="Dashboard" onNavigate={onNavigate}>
      {({ snapshot, showFinancials }) => {
        const s = dashboardSummary;
        const recentTxns = snapshot.transactions.filter(isActiveTransaction).slice(0, 6);
        const isEmptyOrg =
          snapshot.accounts.length === 0 &&
          snapshot.transactions.length === 0 &&
          snapshot.rawBlocks.length === 0 &&
          snapshot.finishedSlabs.length === 0;

        return (
          <div style={{ display: "flex", flexDirection: "column", gap: "20px" }}>
            <ModuleToolbar
              title="Executive Financial & Inventory Overview"
              subtitle={`Organization: ${snapshot.orgId} · Named DB: ${snapshot.databaseId}`}
              showFinancials={showFinancials}
            />

            {isEmptyOrg && (
              <div className="card" style={{ borderColor: "rgba(56, 189, 248, 0.4)" }}>
                <div style={{ fontWeight: 700, fontSize: "14px", marginBottom: "6px" }}>
                  Connected to Cloud Firestore (Empty Organization Snapshot)
                </div>
                <p style={{ margin: 0, fontSize: "13px", color: "var(--text-secondary)", lineHeight: 1.55 }}>
                  No synced ERP records exist yet in{" "}
                  <span className="mono">organizations/{snapshot.orgId}</span>. Android Room v6
                  remains the active source of truth until historical migration runs.
                </p>
              </div>
            )}

            {s && s.pendingRateBlocksCount > 0 && (
              <div
                className="card"
                style={{
                  backgroundColor: "var(--amber-pending-subtle)",
                  borderColor: "rgba(245, 158, 11, 0.4)",
                  display: "flex",
                  alignItems: "center",
                  justifyContent: "space-between",
                  gap: "12px",
                  flexWrap: "wrap",
                  padding: "14px 18px",
                }}
              >
                <div style={{ display: "flex", alignItems: "center", gap: "10px", fontSize: "13px" }}>
                  <AlertTriangle size={18} style={{ color: "var(--amber-pending)", flexShrink: 0 }} />
                  <span>
                    <strong>{s.pendingRateBlocksCount} Pending-Rate Block(s)</strong> (Freight recorded:{" "}
                    <span className="mono">{formatPkr(s.pendingRateFreightTotal)}</span>)
                    {s.hasProvisionalValuation || s.hasProvisionalProfitLoss
                      ? " · Inventory valuation & trading P&L include provisional basis."
                      : ""}
                  </span>
                </div>
                <button
                  type="button"
                  className="btn"
                  onClick={() => onNavigate("raw_blocks")}
                >
                  Inspect Raw Blocks
                </button>
              </div>
            )}

            <div className="kpi-grid">
              <div className="card">
                <div className="kpi-label">
                  <span>Cash &amp; Bank Liquidity</span>
                  <Landmark size={16} style={{ color: "var(--gold-primary)" }} />
                </div>
                <div className="kpi-value mono">{formatPkr(s?.cashInHand ?? 0)}</div>
                <div className="kpi-meta">
                  Muhammad: {formatPkr(s?.muhammadCash ?? 0)} · Salman: {formatPkr(s?.salmanCash ?? 0)}
                </div>
              </div>

              <div className="card">
                <div className="kpi-label">
                  <span>Total Sales Revenue</span>
                  <TrendingUp size={16} style={{ color: "var(--profit-green)" }} />
                </div>
                <div className="kpi-value mono">{formatPkr(s?.totalSales ?? 0)}</div>
                <div className="kpi-meta">
                  Gross Profit: {formatPkr(s?.grossProfit ?? 0)} · Net: {formatPkr(s?.netProfit ?? 0)}
                </div>
              </div>

              <div className="card">
                <div className="kpi-label">
                  <span>Raw Block Stock (RAW)</span>
                  <Boxes size={16} style={{ color: "var(--sky-blue)" }} />
                </div>
                <div className="kpi-value mono">{formatPkr(s?.rawBlockStockValue ?? 0)}</div>
                <div className="kpi-meta">
                  {s?.rawBlockCount ?? 0} RAW ({formatNumber(s?.rawBlockWeightTons ?? 0)} t) ·{" "}
                  {s?.rawBlocksInCuttingCount ?? 0} In Cutting
                </div>
              </div>

              <div className="card">
                <div className="kpi-label">
                  <span>Finished Slab Inventory</span>
                  <Layers size={16} style={{ color: "var(--gold-primary)" }} />
                </div>
                <div className="kpi-value mono">{formatPkr(s?.finishedSlabStockValue ?? 0)}</div>
                <div className="kpi-meta">
                  Available: {formatNumber(s?.availableSlabsSqft ?? 0, 1)} sqft · Active Txns:{" "}
                  {s?.activeTransactionCount ?? 0}
                </div>
              </div>
            </div>

            <div className="split-grid-3">
              <div className="card">
                <div className="kpi-label">
                  <span>Accounts Receivable</span>
                  <Wallet size={15} style={{ color: "var(--profit-green)" }} />
                </div>
                <div className="kpi-value mono" style={{ fontSize: "20px" }}>
                  {formatPkr(s?.totalReceivables ?? 0)}
                </div>
                <div className="kpi-meta">Customer receivable net balances</div>
              </div>
              <div className="card">
                <div className="kpi-label">
                  <span>Accounts Payable</span>
                  <ReceiptText size={15} style={{ color: "var(--loss-red)" }} />
                </div>
                <div className="kpi-value mono" style={{ fontSize: "20px" }}>
                  {formatPkr(s?.totalPayables ?? 0)}
                </div>
                <div className="kpi-meta">Supplier, cutter &amp; freight payables</div>
              </div>
              <div className="card">
                <div className="kpi-label">
                  <span>Operating Expenses &amp; Cutting</span>
                  <TrendingUp size={15} style={{ color: "var(--amber-pending)" }} />
                </div>
                <div className="kpi-value mono" style={{ fontSize: "20px" }}>
                  {formatPkr(s?.totalExpenses ?? 0)}
                </div>
                <div className="kpi-meta">
                  Cutting Charges Posted: {formatPkr(s?.cuttingChargesTotal ?? 0)}
                </div>
              </div>
            </div>

            <div className="split-grid-2">
              <div className="card">
                <div className="card-header">
                  <div>
                    <h2 className="card-title">Stone Color Stock Breakdown</h2>
                    <p className="card-subtitle">Available RAW blocks &amp; unsold finished slabs</p>
                  </div>
                </div>
                <div className="table-wrap">
                  <table className="erp-table">
                    <thead>
                      <tr>
                        <th>Stone Color</th>
                        <th className="text-right">RAW Tons</th>
                        <th className="text-right">RAW Value</th>
                        <th className="text-right">Slab Sqft</th>
                        <th className="text-right">Slab Value</th>
                      </tr>
                    </thead>
                    <tbody>
                      {stoneBreakdown.length === 0 ? (
                        <tr>
                          <td colSpan={5} className="empty-table-cell">
                            No raw blocks or finished slabs found in Firestore.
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

              <div className="card">
                <div className="card-header">
                  <div>
                    <h2 className="card-title">Monthly Performance Trend (Last 6 Months)</h2>
                    <p className="card-subtitle">Computed from posted journal entries &amp; purchases</p>
                  </div>
                </div>
                <div className="table-wrap">
                  <table className="erp-table">
                    <thead>
                      <tr>
                        <th>Month</th>
                        <th className="text-right">Sales</th>
                        <th className="text-right">Purchases</th>
                        <th className="text-right">Expenses</th>
                        <th className="text-right">Net Profit</th>
                      </tr>
                    </thead>
                    <tbody>
                      {monthlyTrends.length === 0 ? (
                        <tr>
                          <td colSpan={5} className="empty-table-cell">
                            No monthly journal entries posted yet.
                          </td>
                        </tr>
                      ) : (
                        monthlyTrends.map((m) => (
                          <tr key={m.monthName}>
                            <td style={{ fontWeight: 600 }}>{m.monthName}</td>
                            <td className="mono text-right">{formatPkr(m.sales)}</td>
                            <td className="mono text-right">{formatPkr(m.purchases)}</td>
                            <td className="mono text-right">{formatPkr(m.expenses)}</td>
                            <td
                              className="mono text-right"
                              style={{
                                color:
                                  m.netProfit >= 0 ? "var(--profit-green)" : "var(--loss-red)",
                                fontWeight: 600,
                              }}
                            >
                              {formatPkr(m.netProfit)}
                            </td>
                          </tr>
                        ))
                      )}
                    </tbody>
                  </table>
                </div>
              </div>
            </div>

            <div className="split-grid-2">
              <div className="card">
                <div className="card-header">
                  <div>
                    <h2 className="card-title">Recent Active Vouchers</h2>
                    <p className="card-subtitle">Latest non-reversed transactions from Firestore</p>
                  </div>
                  <button
                    type="button"
                    className="btn"
                    onClick={() => onNavigate("transactions")}
                  >
                    View All
                    <ArrowUpRight size={14} />
                  </button>
                </div>
                <div className="table-wrap">
                  <table className="erp-table">
                    <thead>
                      <tr>
                        <th>Date</th>
                        <th>Type</th>
                        <th>Party</th>
                        <th className="text-right">Amount</th>
                      </tr>
                    </thead>
                    <tbody>
                      {recentTxns.length === 0 ? (
                        <tr>
                          <td colSpan={4} className="empty-table-cell">
                            No transactions available.
                          </td>
                        </tr>
                      ) : (
                        recentTxns.map((t) => (
                          <tr key={t.id}>
                            <td className="mono">{t.dateString || "—"}</td>
                            <td>
                              <span className="code-chip">{t.type}</span>
                            </td>
                            <td>{t.partyName ?? t.description}</td>
                            <td className="mono text-right">{formatPkr(t.amount)}</td>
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
                    <h2 className="card-title">Quick Module Jump</h2>
                    <p className="card-subtitle">
                      Read-only desktop parity across all SALZA STONE modules
                    </p>
                  </div>
                </div>
                <div
                  style={{
                    display: "grid",
                    gridTemplateColumns: "repeat(2, minmax(0, 1fr))",
                    gap: "10px",
                  }}
                >
                  {(
                    [
                      ["transactions", "Transactions & Vouchers"],
                      ["raw_blocks", "Raw Blocks (RF Series)"],
                      ["finished_slabs", "Finished Slabs Stock"],
                      ["cutting_production", "Cutting & Production"],
                      ["accounts_ledgers", "Accounts & Ledgers"],
                      ["customers_suppliers", "Customers & Suppliers"],
                      ["reports", "Financial Reports"],
                      ["settings", "Firebase & Spark Settings"],
                    ] as const
                  ).map(([routeId, title]) => (
                    <button
                      key={routeId}
                      type="button"
                      className="btn"
                      style={{ justifyContent: "space-between", padding: "11px 12px" }}
                      onClick={() => onNavigate(routeId)}
                    >
                      <span>{title}</span>
                      <ArrowUpRight size={14} style={{ color: "var(--gold-primary)" }} />
                    </button>
                  ))}
                </div>
              </div>
            </div>
          </div>
        );
      }}
    </DataStateGuard>
  );
}
