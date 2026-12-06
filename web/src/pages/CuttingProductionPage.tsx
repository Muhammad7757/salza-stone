import { useState } from "react";
import { DataStateGuard, ModuleToolbar } from "../components/DataStateGuard";
import { useErpData } from "../context/ErpDataContext";
import { formatNumber, formatPkr, formatEpochDate } from "../services/erpAccounting";
import type { ErpRouteId } from "../types/erp";

interface CuttingProductionPageProps {
  readonly onNavigate: (route: ErpRouteId) => void;
}

export function CuttingProductionPage({ onNavigate }: CuttingProductionPageProps) {
  const { cutterSummaries, completeCuttingRecord } = useErpData();
  const [search, setSearch] = useState("");
  const [statusFilter, setStatusFilter] = useState("ALL");
  const [completingRecordId, setCompletingRecordId] = useState<string | null>(null);
  const [producedSqftInput, setProducedSqftInput] = useState(1200);
  const [wasteTonsInput, setWasteTonsInput] = useState(1.5);
  const [costInput, setCostInput] = useState(150000);

  const handleCompleteSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!completingRecordId) return;
    completeCuttingRecord(
      completingRecordId,
      Number(producedSqftInput),
      Number(wasteTonsInput),
      Number(costInput)
    );
    setCompletingRecordId(null);
  };

  return (
    <DataStateGuard
      route="cutting_production"
      moduleLabel="Cutting & Production"
      onNavigate={onNavigate}
    >
      {({ snapshot, showFinancials }) => {
        const filtered = snapshot.cuttingRecords.filter((r) => {
          if (statusFilter !== "ALL" && r.status !== statusFilter) return false;
          if (search.trim().length > 0) {
            const q = search.trim().toLowerCase();
            const hay = `${r.id} ${r.blockNumber} ${r.cutterName} ${r.notes}`.toLowerCase();
            if (!hay.includes(q)) return false;
          }
          return true;
        });

        const totalProduced = filtered.reduce((s, r) => s + r.producedSqft, 0);
        const totalCost = filtered.reduce((s, r) => s + (r.totalCuttingCost ?? 0), 0);

        return (
          <div style={{ display: "flex", flexDirection: "column", gap: "18px" }}>
            <ModuleToolbar
              title="Gang Saw Cutting & Production Dispatches"
              subtitle={`${filtered.length} cutting records · ${formatNumber(totalProduced, 1)} sqft produced${showFinancials ? ` · Total Cutting Cost ${formatPkr(totalCost)}` : ""}`}
              showFinancials={showFinancials}
            />

            {completingRecordId && (
              <div
                style={{
                  position: "fixed",
                  top: 0,
                  left: 0,
                  right: 0,
                  bottom: 0,
                  backgroundColor: "rgba(0,0,0,0.6)",
                  display: "flex",
                  alignItems: "center",
                  justifyContent: "center",
                  zIndex: 1000,
                }}
              >
                <div
                  className="card"
                  style={{ width: "460px", maxWidth: "90%", backgroundColor: "var(--bg-card)", padding: "24px" }}
                >
                  <h3 style={{ marginTop: 0, marginBottom: "16px" }}>Complete Cutting Yield & Generate Slabs</h3>
                  <form onSubmit={handleCompleteSubmit} style={{ display: "flex", flexDirection: "column", gap: "12px" }}>
                    <div>
                      <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Record ID</label>
                      <input type="text" className="erp-input" value={completingRecordId} disabled style={{ width: "100%" }} />
                    </div>
                    <div>
                      <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Produced Finished Slabs (Sqft)</label>
                      <input
                        type="number"
                        className="erp-input"
                        value={producedSqftInput}
                        onChange={(e) => setProducedSqftInput(Number(e.target.value))}
                        style={{ width: "100%" }}
                        required
                      />
                    </div>
                    <div>
                      <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Waste / Sawdust (Tons)</label>
                      <input
                        type="number"
                        className="erp-input"
                        step="0.1"
                        value={wasteTonsInput}
                        onChange={(e) => setWasteTonsInput(Number(e.target.value))}
                        style={{ width: "100%" }}
                      />
                    </div>
                    {showFinancials && (
                      <div>
                        <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Total Cutting Cost (PKR)</label>
                        <input
                          type="number"
                          className="erp-input"
                          value={costInput}
                          onChange={(e) => setCostInput(Number(e.target.value))}
                          style={{ width: "100%" }}
                        />
                      </div>
                    )}
                    <div style={{ display: "flex", justifyContent: "flex-end", gap: "10px", marginTop: "12px" }}>
                      <button type="button" className="btn" onClick={() => setCompletingRecordId(null)}>
                        Cancel
                      </button>
                      <button type="submit" className="btn btn-primary">
                        Record Yield & Generate Slab Lots
                      </button>
                    </div>
                  </form>
                </div>
              </div>
            )}

            {showFinancials && cutterSummaries.length > 0 && (
              <div className="card">
                <div className="card-header">
                  <div>
                    <h2 className="card-title">Cutting Company Payable Summaries</h2>
                    <p className="card-subtitle">
                      Derived from cutting dispatches and posted cutter ledger lines
                    </p>
                  </div>
                </div>
                <div className="table-wrap">
                  <table className="erp-table">
                    <thead>
                      <tr>
                        <th>Cutting Company</th>
                        <th className="text-right">Blocks Dispatched</th>
                        <th className="text-right">Dispatched Tons</th>
                        <th className="text-right">Default Rate / Ton</th>
                        <th className="text-right">Total Charges</th>
                        <th className="text-right">Paid</th>
                        <th className="text-right">Outstanding Payable</th>
                      </tr>
                    </thead>
                    <tbody>
                      {cutterSummaries.map((c) => (
                        <tr key={c.accountId}>
                          <td style={{ fontWeight: 600 }}>{c.cutterName}</td>
                          <td className="mono text-right">{c.totalBlocksDispatched}</td>
                          <td className="mono text-right">{formatNumber(c.totalTonsDispatched)}</td>
                          <td className="mono text-right">{formatPkr(c.defaultRatePerTon)}</td>
                          <td className="mono text-right">{formatPkr(c.totalCuttingCharges)}</td>
                          <td className="mono text-right">{formatPkr(c.totalPaid)}</td>
                          <td
                            className="mono text-right"
                            style={{
                              fontWeight: 700,
                              color:
                                c.outstandingBalance > 0
                                  ? "var(--amber-pending)"
                                  : "var(--profit-green)",
                            }}
                          >
                            {formatPkr(c.outstandingBalance)}
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              </div>
            )}

            <div className="card">
              <div className="filter-bar">
                <div className="filter-controls">
                  <input
                    type="search"
                    className="erp-input"
                    placeholder="Search record ID, block #, cutter..."
                    value={search}
                    onChange={(e) => setSearch(e.target.value)}
                    style={{ minWidth: "240px" }}
                  />
                  <select
                    className="erp-select"
                    value={statusFilter}
                    onChange={(e) => setStatusFilter(e.target.value)}
                    aria-label="Filter cutting records by status"
                  >
                    <option value="ALL">All Statuses ({snapshot.cuttingRecords.length})</option>
                    <option value="DISPATCHED">DISPATCHED</option>
                    <option value="PROCESSING">PROCESSING</option>
                    <option value="PARTIAL">PARTIAL</option>
                    <option value="COMPLETED">COMPLETED</option>
                  </select>
                </div>
              </div>

              <div className="table-wrap">
                <table className="erp-table">
                  <thead>
                    <tr>
                      <th>Record ID</th>
                      <th>Block #</th>
                      <th>Cutter</th>
                      <th>Dispatch Date</th>
                      <th className="text-right">Dispatch Tons</th>
                      <th className="text-right">Produced Sqft</th>
                      <th className="text-right">Waste (t / sqft)</th>
                      {showFinancials && <th className="text-right">Cutting Cost</th>}
                      {showFinancials && <th className="text-right">Paid</th>}
                      <th>Status</th>
                      <th className="text-right">Actions</th>
                    </tr>
                  </thead>
                  <tbody>
                    {filtered.length === 0 ? (
                      <tr>
                        <td colSpan={showFinancials ? 11 : 9} className="empty-table-cell">
                          No cutting records found matching your filter.
                        </td>
                      </tr>
                    ) : (
                      filtered.map((r) => (
                        <tr key={r.id}>
                          <td className="mono" style={{ fontSize: "12px" }}>
                            {r.id}
                          </td>
                          <td className="mono" style={{ fontWeight: 600 }}>
                            {r.blockNumber}
                          </td>
                          <td>{r.cutterName}</td>
                          <td className="mono" style={{ whiteSpace: "nowrap" }}>
                            {r.cuttingDateString || formatEpochDate(r.cuttingDate)}
                          </td>
                          <td className="mono text-right">{formatNumber(r.dispatchWeightTons)} t</td>
                          <td className="mono text-right" style={{ fontWeight: 600 }}>
                            {formatNumber(r.producedSqft, 1)} sqft
                          </td>
                          <td className="mono text-right">
                            {formatNumber(r.wasteTons, 1)} t
                          </td>
                          {showFinancials && (
                            <td className="mono text-right">
                              {r.totalCuttingCost !== null ? formatPkr(r.totalCuttingCost) : "—"}
                            </td>
                          )}
                          {showFinancials && (
                            <td className="mono text-right">
                              {r.paidAmount !== null ? formatPkr(r.paidAmount) : "—"}
                            </td>
                          )}
                          <td>
                            <span
                              className={`status-pill ${
                                r.status === "COMPLETED"
                                  ? "spark"
                                  : r.status === "PARTIAL"
                                    ? "amber"
                                    : "blue"
                              }`}
                            >
                              {r.status}
                            </span>
                          </td>
                          <td className="text-right">
                            {r.status !== "COMPLETED" && (
                              <button
                                type="button"
                                className="btn btn-primary"
                                style={{ padding: "4px 8px", fontSize: "11px" }}
                                onClick={() => setCompletingRecordId(r.id)}
                              >
                                Complete Yield
                              </button>
                            )}
                          </td>
                        </tr>
                      ))
                    )}
                  </tbody>
                </table>
              </div>
            </div>
          </div>
        );
      }}
    </DataStateGuard>
  );
}
