import { useState } from "react";
import { Layers, Scissors } from "lucide-react";
import { DataStateGuard, ModuleToolbar } from "../components/DataStateGuard";
import { DispatchCuttingModal, ProduceSlabsModal } from "../components/ErpWorkflowModals";
import { useErpData } from "../context/ErpDataContext";
import { formatEpochDate, formatNumber, formatPkr } from "../services/erpAccounting";
import type { ErpCuttingRecord, ErpRouteId } from "../types/erp";

interface CuttingProductionPageProps {
  readonly onNavigate: (route: ErpRouteId) => void;
}

export function CuttingProductionPage({ onNavigate }: CuttingProductionPageProps) {
  const { cutterSummaries, slabProductionMode } = useErpData();
  const [search, setSearch] = useState("");
  const [statusFilter, setStatusFilter] = useState("ALL");
  const [completingRecord, setCompletingRecord] = useState<ErpCuttingRecord | null>(null);
  const [showDispatchModal, setShowDispatchModal] = useState(false);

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
              subtitle={`${filtered.length} cutting records · ${formatNumber(totalProduced, 1)} sqft produced · Mode: ${slabProductionMode}${showFinancials ? ` · Total Cutting Cost ${formatPkr(totalCost)}` : ""}`}
              showFinancials={showFinancials}
            />

            <div style={{ display: "flex", justifyContent: "flex-end", gap: "10px", flexWrap: "wrap" }}>
              {showFinancials && (
                <button
                  type="button"
                  className="btn btn-primary"
                  data-testid="cutting_dispatch_btn"
                  onClick={() => setShowDispatchModal(true)}
                >
                  <Scissors size={14} />
                  + Dispatch Block to Cutting
                </button>
              )}
            </div>

            {showDispatchModal && (
              <DispatchCuttingModal
                snapshot={snapshot}
                onClose={() => setShowDispatchModal(false)}
              />
            )}

            {completingRecord && (
              <ProduceSlabsModal
                snapshot={snapshot}
                initialRecord={completingRecord}
                onClose={() => setCompletingRecord(null)}
              />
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
                      <th className="text-right">Waste (t)</th>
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
                                onClick={() => setCompletingRecord(r)}
                              >
                                <Layers size={12} /> Add Slabs / Complete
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
