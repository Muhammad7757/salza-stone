import { useState } from "react";
import { DataStateGuard, ModuleToolbar } from "../components/DataStateGuard";
import { useErpData } from "../context/ErpDataContext";
import { formatNumber, formatPkr } from "../services/erpAccounting";
import type { ErpRawBlock, ErpRouteId } from "../types/erp";

interface RawBlocksPageProps {
  readonly onNavigate: (route: ErpRouteId) => void;
}

export function RawBlocksPage({ onNavigate }: RawBlocksPageProps) {
  const { editRawBlockWeightAndFreight, recordTransaction } = useErpData();
  const [search, setSearch] = useState("");
  const [statusFilter, setStatusFilter] = useState("ALL");
  const [editingBlock, setEditingBlock] = useState<ErpRawBlock | null>(null);
  const [editWeight, setEditWeight] = useState("");
  const [editFreight, setEditFreight] = useState("");
  const [editReason, setEditReason] = useState("");
  const [editError, setEditError] = useState<string | null>(null);

  // Finalize Rate Modal State
  const [finalizingBlock, setFinalizingBlock] = useState<ErpRawBlock | null>(null);
  const [finalizeRateInput, setFinalizeRateInput] = useState(12000);

  // Dispatch Cutting Modal State
  const [dispatchingBlock, setDispatchingBlock] = useState<ErpRawBlock | null>(null);
  const [cutterNameInput, setCutterNameInput] = useState("Al-Madina Gangsaw");
  const [cuttingRateInput, setCuttingRateInput] = useState(1500);
  const [bladeChargesInput, setBladeChargesInput] = useState(10000);
  const [laborChargesInput, setLaborChargesInput] = useState(5000);
  const [transportChargesInput, setTransportChargesInput] = useState(8000);

  // Sell Raw Block Modal State
  const [sellingBlock, setSellingBlock] = useState<ErpRawBlock | null>(null);
  const [rawSaleAmountInput, setRawSaleAmountInput] = useState(350000);
  const [buyerNameInput, setBuyerNameInput] = useState("Marble Trader Inc.");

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

  const handleFinalizeRateSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!finalizingBlock) return;
    const rate = Number(finalizeRateInput);
    if (rate <= 0) return;
    recordTransaction({
      type: "PURCHASE",
      partyName: finalizingBlock.supplierName || "Supplier",
      description: `Finalized purchase rate for Block #${finalizingBlock.blockNumber} @ Rs. ${rate}/Ton`,
      amount: finalizingBlock.weightTons * rate,
      paidAmount: 0,
      paymentMethod: "Credit",
      blockNumber: finalizingBlock.blockNumber,
      weightTons: finalizingBlock.weightTons,
      ratePerTon: rate,
      purchaseStatus: "FINALIZED",
    });
    setFinalizingBlock(null);
  };

  const handleDispatchCuttingSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!dispatchingBlock) return;
    const rate = Number(cuttingRateInput) || 0;
    const blades = Number(bladeChargesInput) || 0;
    const labor = Number(laborChargesInput) || 0;
    const transport = Number(transportChargesInput) || 0;
    const cuttingCost = dispatchingBlock.weightTons * rate + blades + labor + transport;

    recordTransaction({
      type: "CUTTING_CHARGES",
      partyName: cutterNameInput.trim() || "Cutter",
      description: `Dispatch Block #${dispatchingBlock.blockNumber} for cutting to ${cutterNameInput}`,
      amount: cuttingCost,
      paidAmount: 0,
      paymentMethod: "Credit",
      blockNumber: dispatchingBlock.blockNumber,
      weightTons: dispatchingBlock.weightTons,
      ratePerTon: rate,
    });
    setDispatchingBlock(null);
  };

  const handleSellRawBlockSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!sellingBlock) return;
    const amt = Number(rawSaleAmountInput) || 0;
    recordTransaction({
      type: "SALE",
      partyName: buyerNameInput.trim() || "Buyer",
      description: `Raw Block Sale for #${sellingBlock.blockNumber}`,
      amount: amt,
      paidAmount: amt,
      paymentMethod: "Cash",
      blockNumber: sellingBlock.blockNumber,
      saleCategory: "RAW_BLOCK_SALE",
    });
    setSellingBlock(null);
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

            {/* Edit Weight/Freight Modal */}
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
                        Freight Amount (PKR)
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
                      <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Reason</label>
                      <input
                        type="text"
                        className="erp-input"
                        value={editReason}
                        onChange={(e) => setEditReason(e.target.value)}
                        placeholder="e.g. Weighbridge correction"
                        style={{ width: "100%" }}
                      />
                    </div>
                    {editError && <div style={{ color: "#e74c3c", fontSize: "12px" }}>{editError}</div>}
                    <div style={{ display: "flex", justifyContent: "flex-end", gap: "10px", marginTop: "6px" }}>
                      <button type="button" className="btn" onClick={() => setEditingBlock(null)}>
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

            {/* Finalize Rate Modal */}
            {finalizingBlock && (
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
                  style={{ width: "440px", maxWidth: "90%", backgroundColor: "var(--bg-card)", padding: "24px" }}
                >
                  <h3 style={{ marginTop: 0, marginBottom: "8px" }}>Finalize Rate · Block #{finalizingBlock.blockNumber}</h3>
                  <p style={{ fontSize: "12.5px", color: "var(--text-secondary)" }}>
                    Weight: {formatNumber(finalizingBlock.weightTons)} tons · Freight recorded: {formatPkr(finalizingBlock.freightCost ?? 0)}
                  </p>
                  <form onSubmit={handleFinalizeRateSubmit} style={{ display: "flex", flexDirection: "column", gap: "12px" }}>
                    <div>
                      <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Per Ton Rate (PKR)</label>
                      <input
                        type="number"
                        className="erp-input"
                        value={finalizeRateInput}
                        onChange={(e) => setFinalizeRateInput(Number(e.target.value))}
                        style={{ width: "100%" }}
                        required
                      />
                    </div>
                    <div style={{ display: "flex", justifyContent: "flex-end", gap: "10px", marginTop: "10px" }}>
                      <button type="button" className="btn" onClick={() => setFinalizingBlock(null)}>
                        Cancel
                      </button>
                      <button type="submit" className="btn btn-primary">
                        Finalize &amp; Post Purchase
                      </button>
                    </div>
                  </form>
                </div>
              </div>
            )}

            {/* Dispatch Cutting Modal */}
            {dispatchingBlock && (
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
                  style={{ width: "460px", maxWidth: "90%", backgroundColor: "var(--bg-card)", padding: "24px" }}
                >
                  <h3 style={{ marginTop: 0, marginBottom: "8px" }}>Dispatch to Cutting · Block #{dispatchingBlock.blockNumber}</h3>
                  <form onSubmit={handleDispatchCuttingSubmit} style={{ display: "flex", flexDirection: "column", gap: "12px" }}>
                    <div>
                      <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Cutting Company / Cutter</label>
                      <input
                        type="text"
                        className="erp-input"
                        value={cutterNameInput}
                        onChange={(e) => setCutterNameInput(e.target.value)}
                        style={{ width: "100%" }}
                        required
                      />
                    </div>
                    <div>
                      <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Cutting Rate per Ton (PKR)</label>
                      <input
                        type="number"
                        className="erp-input"
                        value={cuttingRateInput}
                        onChange={(e) => setCuttingRateInput(Number(e.target.value))}
                        style={{ width: "100%" }}
                        required
                      />
                    </div>
                    <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: "10px" }}>
                      <div>
                        <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Blade Charges</label>
                        <input
                          type="number"
                          className="erp-input"
                          value={bladeChargesInput}
                          onChange={(e) => setBladeChargesInput(Number(e.target.value))}
                          style={{ width: "100%" }}
                        />
                      </div>
                      <div>
                        <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Labor Charges</label>
                        <input
                          type="number"
                          className="erp-input"
                          value={laborChargesInput}
                          onChange={(e) => setLaborChargesInput(Number(e.target.value))}
                          style={{ width: "100%" }}
                        />
                      </div>
                    </div>
                    <div>
                      <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Transport / Other Charges</label>
                      <input
                        type="number"
                        className="erp-input"
                        value={transportChargesInput}
                        onChange={(e) => setTransportChargesInput(Number(e.target.value))}
                        style={{ width: "100%" }}
                      />
                    </div>
                    <div style={{ display: "flex", justifyContent: "flex-end", gap: "10px", marginTop: "10px" }}>
                      <button type="button" className="btn" onClick={() => setDispatchingBlock(null)}>
                        Cancel
                      </button>
                      <button type="submit" className="btn btn-primary">
                        Dispatch Block to Cutting
                      </button>
                    </div>
                  </form>
                </div>
              </div>
            )}

            {/* Sell Raw Block Modal */}
            {sellingBlock && (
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
                  style={{ width: "440px", maxWidth: "90%", backgroundColor: "var(--bg-card)", padding: "24px" }}
                >
                  <h3 style={{ marginTop: 0, marginBottom: "8px" }}>Sell Raw Block #{sellingBlock.blockNumber}</h3>
                  <form onSubmit={handleSellRawBlockSubmit} style={{ display: "flex", flexDirection: "column", gap: "12px" }}>
                    <div>
                      <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Buyer Name</label>
                      <input
                        type="text"
                        className="erp-input"
                        value={buyerNameInput}
                        onChange={(e) => setBuyerNameInput(e.target.value)}
                        style={{ width: "100%" }}
                        required
                      />
                    </div>
                    <div>
                      <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Sale Amount (PKR)</label>
                      <input
                        type="number"
                        className="erp-input"
                        value={rawSaleAmountInput}
                        onChange={(e) => setRawSaleAmountInput(Number(e.target.value))}
                        style={{ width: "100%" }}
                        required
                      />
                    </div>
                    <div style={{ display: "flex", justifyContent: "flex-end", gap: "10px", marginTop: "10px" }}>
                      <button type="button" className="btn" onClick={() => setSellingBlock(null)}>
                        Cancel
                      </button>
                      <button type="submit" className="btn btn-primary">
                        Confirm Raw Block Sale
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
                                <div style={{ display: "flex", gap: "6px", justifyContent: "flex-end" }}>
                                  {normPs === "PENDING_RATE" && (
                                    <button
                                      type="button"
                                      className="btn btn-gold"
                                      style={{ padding: "4px 8px", fontSize: "11px" }}
                                      onClick={() => setFinalizingBlock(b)}
                                    >
                                      Finalize Rate
                                    </button>
                                  )}
                                  {normCs === "RAW" && (
                                    <>
                                      <button
                                        type="button"
                                        className="btn btn-primary"
                                        style={{ padding: "4px 8px", fontSize: "11px" }}
                                        onClick={() => setDispatchingBlock(b)}
                                      >
                                        Send to Cutting
                                      </button>
                                      <button
                                        type="button"
                                        className="btn"
                                        style={{ padding: "4px 8px", fontSize: "11px" }}
                                        onClick={() => setSellingBlock(b)}
                                      >
                                        Sell Raw
                                      </button>
                                    </>
                                  )}
                                  {canEdit && (
                                    <button
                                      type="button"
                                      className="btn"
                                      style={{ padding: "4px 8px", fontSize: "11px" }}
                                      onClick={() => openEditModal(b)}
                                    >
                                      Edit Wt/Frt
                                    </button>
                                  )}
                                </div>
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
