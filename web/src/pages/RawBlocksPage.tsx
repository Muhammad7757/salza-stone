import { useState } from "react";
import { DataStateGuard, ModuleToolbar } from "../components/DataStateGuard";
import { useErpData } from "../context/ErpDataContext";
import { formatNumber, formatPkr } from "../services/erpAccounting";
import type { ErpRawBlock, ErpRouteId } from "../types/erp";

interface RawBlocksPageProps {
  readonly onNavigate: (route: ErpRouteId) => void;
}

export function RawBlocksPage({ onNavigate }: RawBlocksPageProps) {
  const { editRawBlockWeightAndFreight } = useErpData();
  const [search, setSearch] = useState("");
  const [statusFilter, setStatusFilter] = useState("ALL");
  const [editingBlock, setEditingBlock] = useState<ErpRawBlock | null>(null);
  const [editWeight, setEditWeight] = useState("");
  const [editFreight, setEditFreight] = useState("");
  const [editReason, setEditReason] = useState("");
  const [editError, setEditError] = useState<string | null>(null);

  const openEditModal = (block: ErpRawBlock) => {
    setEditingBlock(block);
    setEditWeight(block.weightTons.toFixed(2));
    setEditFreight((block.freightCost ?? 0).toFixed(2));
    setEditReason("");
    setEditError(null);
  };

  const handleConfirmEdit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!editingBlock) return;
    const w = Number(editWeight);
    const f = Number(editFreight);
    if (!Number.isFinite(w) || w <= 0) {
      setEditError("Enter a valid positive weight (tons).");
      return;
    }
    if (!Number.isFinite(f) || f < 0) {
      setEditError("Enter a valid non-negative freight amount (PKR).");
      return;
    }
    editRawBlockWeightAndFreight(
      editingBlock.blockNumber,
      w,
      f,
      editReason.trim() || "Weight & Freight Correction"
    );
    setEditingBlock(null);
  };

  return (
    <DataStateGuard route="raw_blocks" moduleLabel="Raw Blocks" onNavigate={onNavigate}>
      {({ snapshot, showFinancials }) => {
        const filtered = snapshot.rawBlocks.filter((b) => {
          if (statusFilter === "PENDING_RATE") {
            if (b.purchaseStatus !== "PENDING_RATE") return false;
          } else if (statusFilter !== "ALL") {
            if (b.cuttingStatus !== statusFilter) return false;
          }
          if (search.trim().length > 0) {
            const q = search.trim().toLowerCase();
            const hay = `${b.blockNumber} ${b.stoneColor} ${b.vehicleNumber} ${showFinancials ? (b.supplierName ?? "") : ""} ${b.cuttingCompany ?? ""}`.toLowerCase();
            if (!hay.includes(q)) return false;
          }
          return true;
        });

        const totalTons = filtered.reduce((s, b) => s + b.weightTons, 0);
        const totalLanded = filtered.reduce((s, b) => s + (b.totalLandedCost ?? 0), 0);

        return (
          <div style={{ display: "flex", flexDirection: "column", gap: "18px" }}>
            <ModuleToolbar
              title="Quarry Raw Blocks Inventory"
              subtitle={`${filtered.length} blocks · ${formatNumber(totalTons)} tons${showFinancials ? ` · Landed Value ${formatPkr(totalLanded)}` : ""}`}
              showFinancials={showFinancials}
            />

            {editingBlock && (
              <div
                style={{
                  position: "fixed",
                  top: 0,
                  left: 0,
                  right: 0,
                  bottom: 0,
                  backgroundColor: "rgba(0,0,0,0.65)",
                  display: "flex",
                  alignItems: "center",
                  justifyContent: "center",
                  zIndex: 1000,
                }}
              >
                <div
                  className="card"
                  style={{ width: "480px", maxWidth: "92%", backgroundColor: "var(--bg-card)", padding: "24px" }}
                >
                  <h3 style={{ marginTop: 0, marginBottom: "6px" }}>
                    Edit Weight &amp; Freight · Block #{editingBlock.blockNumber}
                  </h3>
                  <p style={{ marginTop: 0, fontSize: "12.5px", color: "var(--text-secondary)" }}>
                    Current: {formatNumber(editingBlock.weightTons)} tons · Freight{" "}
                    {formatPkr(editingBlock.freightCost ?? 0)}
                  </p>
                  {(editingBlock.cuttingStatus === "PROCESSING" ||
                    editingBlock.cuttingStatus === "IN_CUTTING") && (
                    <div
                      style={{
                        padding: "8px 10px",
                        borderRadius: "8px",
                        backgroundColor: "rgba(245, 158, 11, 0.14)",
                        color: "var(--amber-pending)",
                        fontSize: "12px",
                        marginBottom: "12px",
                      }}
                    >
                      Block is currently in cutting ({editingBlock.cuttingStatus}). Dispatched cutting
                      weight, cutter payable, Cutting WIP &amp; partial slab costs will recalculate automatically.
                    </div>
                  )}
                  <form onSubmit={handleConfirmEdit} style={{ display: "flex", flexDirection: "column", gap: "12px" }}>
                    <div>
                      <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>
                        Weight (Tons)
                      </label>
                      <input
                        type="number"
                        step="0.01"
                        className="erp-input"
                        value={editWeight}
                        onChange={(e) => {
                          setEditWeight(e.target.value);
                          setEditError(null);
                        }}
                        style={{ width: "100%" }}
                        required
                      />
                    </div>
                    <div>
                      <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>
                        Freight / Carriage Amount (PKR)
                      </label>
                      <input
                        type="number"
                        step="0.01"
                        className="erp-input"
                        value={editFreight}
                        onChange={(e) => {
                          setEditFreight(e.target.value);
                          setEditError(null);
                        }}
                        style={{ width: "100%" }}
                        required
                      />
                    </div>
                    <div>
                      <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>
                        Reason for Adjustment
                      </label>
                      <input
                        type="text"
                        className="erp-input"
                        value={editReason}
                        onChange={(e) => setEditReason(e.target.value)}
                        placeholder="e.g. Weighbridge slip correction"
                        style={{ width: "100%" }}
                      />
                    </div>

                    {editError && (
                      <div style={{ color: "#e74c3c", fontSize: "12px" }}>{editError}</div>
                    )}

                    {(() => {
                      const w = Number(editWeight) || 0;
                      const f = Number(editFreight) || 0;
                      const isPending = editingBlock.purchaseStatus === "PENDING_RATE";
                      const newStone = isPending ? 0 : w * (editingBlock.ratePerTon ?? 0);
                      const newLanded = newStone + f;
                      const newCostPerTon = w > 0 ? newLanded / w : 0;
                      return (
                        <div
                          style={{
                            padding: "10px 12px",
                            borderRadius: "8px",
                            backgroundColor: "var(--bg-elevated)",
                            fontSize: "12.5px",
                            display: "flex",
                            flexDirection: "column",
                            gap: "4px",
                          }}
                        >
                          <div style={{ display: "flex", justifyContent: "space-between" }}>
                            <span>{isPending ? "New Stone Purchase (Rate Pending):" : "New Stone Purchase:"}</span>
                            <strong className="mono">{formatPkr(newStone)}</strong>
                          </div>
                          <div style={{ display: "flex", justifyContent: "space-between" }}>
                            <span>New Total Landed Cost:</span>
                            <strong className="mono" style={{ color: "var(--gold-primary)" }}>
                              {formatPkr(newLanded)}
                            </strong>
                          </div>
                          <div style={{ display: "flex", justifyContent: "space-between" }}>
                            <span>New Cost / Ton:</span>
                            <strong className="mono">{formatPkr(newCostPerTon)}</strong>
                          </div>
                          <div style={{ fontSize: "11px", color: "var(--text-secondary)", marginTop: "4px" }}>
                            Freight is included in Landed Cost and excluded from stone supplier payable.
                          </div>
                        </div>
                      );
                    })()}

                    <div style={{ display: "flex", justifyContent: "flex-end", gap: "10px", marginTop: "6px" }}>
                      <button
                        type="button"
                        className="btn"
                        onClick={() => setEditingBlock(null)}
                      >
                        Cancel
                      </button>
                      <button type="submit" className="btn btn-primary">
                        Save &amp; Reconcile
                      </button>
                    </div>
                  </form>
                </div>
              </div>
            )}

            <div className="card">
              <div className="filter-bar">
                <div className="filter-controls">
                  <input
                    type="search"
                    className="erp-input"
                    placeholder="Search block #, color, vehicle..."
                    value={search}
                    onChange={(e) => setSearch(e.target.value)}
                    style={{ minWidth: "240px" }}
                  />
                  <select
                    className="erp-select"
                    value={statusFilter}
                    onChange={(e) => setStatusFilter(e.target.value)}
                    aria-label="Filter raw blocks by status"
                  >
                    <option value="ALL">All Statuses ({snapshot.rawBlocks.length})</option>
                    <option value="RAW">RAW (In Yard)</option>
                    <option value="IN_CUTTING">IN_CUTTING</option>
                    <option value="PROCESSING">PROCESSING</option>
                    <option value="SLICED">SLICED</option>
                    <option value="SOLD_RAW">SOLD_RAW</option>
                    <option value="PENDING_RATE">PENDING_RATE</option>
                  </select>
                </div>
              </div>

              <div className="table-wrap">
                <table className="erp-table">
                  <thead>
                    <tr>
                      <th>Block #</th>
                      <th>Purchase Date</th>
                      {showFinancials && <th>Supplier</th>}
                      <th>Stone Color</th>
                      <th>Vehicle</th>
                      <th className="text-right">Weight (Tons)</th>
                      {showFinancials && <th className="text-right">Rate / Ton</th>}
                      {showFinancials && <th className="text-right">Freight</th>}
                      {showFinancials && <th className="text-right">Landed Cost</th>}
                      {showFinancials && <th className="text-right">Cost / Ton</th>}
                      <th>Cutting Status</th>
                      <th>Purchase Status</th>
                      {showFinancials && <th className="text-right">Actions</th>}
                    </tr>
                  </thead>
                  <tbody>
                    {filtered.length === 0 ? (
                      <tr>
                        <td colSpan={showFinancials ? 13 : 7} className="empty-table-cell">
                          No raw blocks found matching the current filter.
                        </td>
                      </tr>
                    ) : (
                      filtered.map((b) => {
                        const normCs = b.cuttingStatus.trim().toUpperCase();
                        const normPs = b.purchaseStatus.trim().toUpperCase();
                        const canEdit =
                          showFinancials &&
                          normCs !== "SLICED" &&
                          normCs !== "SOLD_RAW" &&
                          normCs !== "REVERSED" &&
                          normPs !== "REVERSED";
                        const costPerTon =
                          b.weightTons > 0 && b.totalLandedCost !== null
                            ? b.totalLandedCost / b.weightTons
                            : null;
                        return (
                          <tr key={b.blockNumber}>
                            <td className="mono" style={{ fontWeight: 700 }}>
                              {b.blockNumber}
                            </td>
                            <td className="mono">{b.purchaseDateString || "—"}</td>
                            {showFinancials && <td>{b.supplierName ?? "—"}</td>}
                            <td>{b.stoneColor}</td>
                            <td className="mono">{b.vehicleNumber || "—"}</td>
                            <td className="mono text-right">{formatNumber(b.weightTons)}</td>
                            {showFinancials && (
                              <td className="mono text-right">
                                {b.ratePerTon !== null ? formatPkr(b.ratePerTon) : "—"}
                              </td>
                            )}
                            {showFinancials && (
                              <td className="mono text-right">
                                {b.freightCost !== null ? formatPkr(b.freightCost) : "—"}
                              </td>
                            )}
                            {showFinancials && (
                              <td className="mono text-right" style={{ fontWeight: 600 }}>
                                {b.totalLandedCost !== null ? formatPkr(b.totalLandedCost) : "—"}
                              </td>
                            )}
                            {showFinancials && (
                              <td className="mono text-right">
                                {costPerTon !== null ? formatPkr(costPerTon) : "—"}
                              </td>
                            )}
                            <td>
                              <span
                                className={`status-pill ${
                                  b.cuttingStatus === "RAW"
                                    ? "spark"
                                    : b.cuttingStatus === "SLICED"
                                      ? "sky"
                                      : b.cuttingStatus === "REVERSED"
                                        ? "red"
                                        : "amber"
                                }`}
                              >
                                {b.cuttingStatus}
                              </span>
                            </td>
                            <td>
                              <span
                                className={`code-chip`}
                                style={{
                                  color:
                                    b.purchaseStatus === "PENDING_RATE"
                                      ? "var(--amber-pending)"
                                      : "var(--text-primary)",
                                }}
                              >
                                {b.purchaseStatus}
                              </span>
                            </td>
                            {showFinancials && (
                              <td className="text-right">
                                {canEdit ? (
                                  <button
                                    type="button"
                                    className="btn"
                                    style={{ padding: "4px 8px", fontSize: "11px" }}
                                    onClick={() => openEditModal(b)}
                                  >
                                    Edit Wt/Frt
                                  </button>
                                ) : (
                                  <span style={{ fontSize: "11px", color: "var(--text-secondary)" }}>
                                    Locked
                                  </span>
                                )}
                              </td>
                            )}
                          </tr>
                        );
                      })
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

