import { useState } from "react";
import { ArrowUpRight, Layers, PackagePlus, Plus, Scissors, ShoppingBag } from "lucide-react";
import { DataStateGuard, ModuleToolbar } from "../components/DataStateGuard";
import {
  DispatchCuttingModal,
  ProduceSlabsModal,
  RegisterRawBlockModal,
  SlabSaleModal,
} from "../components/ErpWorkflowModals";
import { useErpData } from "../context/ErpDataContext";
import { formatNumber, formatPkr } from "../services/erpAccounting";
import type { ErpRouteId } from "../types/erp";

interface InventoryPageProps {
  readonly onNavigate: (route: ErpRouteId) => void;
}

export function InventoryPage({ onNavigate }: InventoryPageProps) {
  const {
    stoneBreakdown,
    slabProductionMode,
    slabSaleMode,
    upsertStoneColor,
    upsertSlabWidth,
  } = useErpData();

  const [activeModal, setActiveModal] = useState<
    "add_block" | "dispatch_cutting" | "produce_slabs" | "sell_slabs" | "add_color" | "add_width" | null
  >(null);
  const [newColorName, setNewColorName] = useState("");
  const [newColorHex, setNewColorHex] = useState("#D4AF37");
  const [newWidthInches, setNewWidthInches] = useState("60");

  return (
    <DataStateGuard route="inventory" moduleLabel="Inventory" onNavigate={onNavigate}>
      {({ snapshot, showFinancials }) => {
        const rawBlocksActive = snapshot.rawBlocks.filter((b) => b.purchaseStatus !== "REVERSED");
        const rawAvailable = rawBlocksActive.filter((b) => b.cuttingStatus === "RAW");
        const slabsActive = snapshot.finishedSlabs.filter((s) => s.status !== "REVERSED");

        const totalRawTons = rawAvailable.reduce((s, b) => s + b.weightTons, 0);
        const totalSlabSqft = slabsActive.reduce((s, sl) => s + sl.availableSqft, 0);

        return (
          <div style={{ display: "flex", flexDirection: "column", gap: "18px" }}>
            <ModuleToolbar
              title="Unified Stone Inventory & Master Catalogs"
              subtitle={`${rawAvailable.length} RAW blocks (${formatNumber(totalRawTons)} t) · ${slabsActive.length} slab lots (${formatNumber(totalSlabSqft, 1)} sqft)`}
              showFinancials={showFinancials}
            />

            <div
              className="card"
              style={{
                display: "flex",
                justifyContent: "space-between",
                alignItems: "center",
                flexWrap: "wrap",
                gap: "10px",
              }}
              data-testid="inventory_action_toolbar"
            >
              <div style={{ display: "flex", flexWrap: "wrap", gap: "8px" }}>
                {showFinancials && (
                  <button
                    type="button"
                    className="btn btn-primary"
                    data-testid="inv_add_raw_block_btn"
                    onClick={() => setActiveModal("add_block")}
                  >
                    <PackagePlus size={14} />
                    + Add Raw Block
                  </button>
                )}
                <button
                  type="button"
                  className="btn"
                  data-testid="inv_send_to_cutting_btn"
                  onClick={() => setActiveModal("dispatch_cutting")}
                >
                  <Scissors size={14} />
                  Send to Cutting
                </button>
                <button
                  type="button"
                  className="btn btn-gold"
                  data-testid="inv_produce_slabs_btn"
                  onClick={() => setActiveModal("produce_slabs")}
                >
                  <Layers size={14} />
                  + Produce Slabs ({slabProductionMode === "AGGREGATE" ? "Aggregate" : "Dimension"})
                </button>
                {showFinancials && (
                  <button
                    type="button"
                    className="btn btn-primary"
                    data-testid="inv_sell_slabs_btn"
                    onClick={() => setActiveModal("sell_slabs")}
                  >
                    <ShoppingBag size={14} />
                    Record Slab Sale ({slabSaleMode === "AGGREGATE" ? "Aggregate" : "Multi-Lot"})
                  </button>
                )}
              </div>

              <div style={{ display: "flex", gap: "8px", flexWrap: "wrap" }}>
                <button type="button" className="btn" onClick={() => onNavigate("raw_blocks")}>
                  Raw Blocks <ArrowUpRight size={14} />
                </button>
                <button type="button" className="btn" onClick={() => onNavigate("cutting_production")}>
                  Cutting Yard <ArrowUpRight size={14} />
                </button>
                <button type="button" className="btn" onClick={() => onNavigate("finished_slabs")}>
                  Finished Slabs <ArrowUpRight size={14} />
                </button>
              </div>
            </div>

            {activeModal === "add_block" && (
              <RegisterRawBlockModal snapshot={snapshot} onClose={() => setActiveModal(null)} />
            )}
            {activeModal === "dispatch_cutting" && (
              <DispatchCuttingModal snapshot={snapshot} onClose={() => setActiveModal(null)} />
            )}
            {activeModal === "produce_slabs" && (
              <ProduceSlabsModal snapshot={snapshot} onClose={() => setActiveModal(null)} />
            )}
            {activeModal === "sell_slabs" && (
              <SlabSaleModal snapshot={snapshot} onClose={() => setActiveModal(null)} />
            )}

            {activeModal === "add_color" && (
              <div
                style={{
                  position: "fixed",
                  inset: 0,
                  backgroundColor: "rgba(0,0,0,0.65)",
                  display: "flex",
                  alignItems: "center",
                  justifyContent: "center",
                  zIndex: 1000,
                }}
              >
                <div className="card" style={{ width: "400px", maxWidth: "92%", padding: "22px" }}>
                  <h3 style={{ marginTop: 0 }}>Add / Update Stone Color</h3>
                  <form
                    onSubmit={(e) => {
                      e.preventDefault();
                      if (newColorName.trim()) {
                        upsertStoneColor(newColorName.trim(), newColorHex);
                        setNewColorName("");
                        setActiveModal(null);
                      }
                    }}
                    style={{ display: "flex", flexDirection: "column", gap: "12px" }}
                  >
                    <div>
                      <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Color Name</label>
                      <input
                        type="text"
                        className="erp-input"
                        placeholder="e.g. Black & Gold"
                        value={newColorName}
                        onChange={(e) => setNewColorName(e.target.value)}
                        style={{ width: "100%" }}
                        required
                      />
                    </div>
                    <div>
                      <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Swatch Color</label>
                      <input
                        type="color"
                        value={newColorHex}
                        onChange={(e) => setNewColorHex(e.target.value)}
                        style={{ width: "60px", height: "34px", padding: "2px" }}
                      />
                    </div>
                    <div style={{ display: "flex", justifyContent: "flex-end", gap: "8px" }}>
                      <button type="button" className="btn" onClick={() => setActiveModal(null)}>Cancel</button>
                      <button type="submit" className="btn btn-primary">Save Color</button>
                    </div>
                  </form>
                </div>
              </div>
            )}

            {activeModal === "add_width" && (
              <div
                style={{
                  position: "fixed",
                  inset: 0,
                  backgroundColor: "rgba(0,0,0,0.65)",
                  display: "flex",
                  alignItems: "center",
                  justifyContent: "center",
                  zIndex: 1000,
                }}
              >
                <div className="card" style={{ width: "400px", maxWidth: "92%", padding: "22px" }}>
                  <h3 style={{ marginTop: 0 }}>Add Standard Slab Width</h3>
                  <form
                    onSubmit={(e) => {
                      e.preventDefault();
                      const val = Number(newWidthInches);
                      if (Number.isFinite(val) && val > 0) {
                        upsertSlabWidth(val, true);
                        setActiveModal(null);
                      }
                    }}
                    style={{ display: "flex", flexDirection: "column", gap: "12px" }}
                  >
                    <div>
                      <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Width (Inches)</label>
                      <input
                        type="number"
                        step="0.5"
                        min="1"
                        className="erp-input"
                        value={newWidthInches}
                        onChange={(e) => setNewWidthInches(e.target.value)}
                        style={{ width: "100%" }}
                        required
                      />
                    </div>
                    <div style={{ display: "flex", justifyContent: "flex-end", gap: "8px" }}>
                      <button type="button" className="btn" onClick={() => setActiveModal(null)}>Cancel</button>
                      <button type="submit" className="btn btn-primary">Save Width</button>
                    </div>
                  </form>
                </div>
              </div>
            )}

            <div className="split-grid-2">
              <div className="card">
                <div className="card-header">
                  <div>
                    <h2 className="card-title">Inventory Breakdown by Stone Color</h2>
                    <p className="card-subtitle">Active raw yard tonnage &amp; available slab sqft</p>
                  </div>
                </div>
                <div className="table-wrap">
                  <table className="erp-table">
                    <thead>
                      <tr>
                        <th>Stone Color</th>
                        <th className="text-right">RAW Tons</th>
                        {showFinancials && <th className="text-right">RAW Value</th>}
                        <th className="text-right">Slab Sqft</th>
                        {showFinancials && <th className="text-right">Slab Value</th>}
                      </tr>
                    </thead>
                    <tbody>
                      {stoneBreakdown.length === 0 ? (
                        <tr>
                          <td colSpan={showFinancials ? 5 : 3} className="empty-table-cell">
                            No inventory items present in Firestore.
                          </td>
                        </tr>
                      ) : (
                        stoneBreakdown.map((item) => (
                          <tr key={item.color}>
                            <td style={{ fontWeight: 600 }}>{item.color}</td>
                            <td className="mono text-right">{formatNumber(item.rawTons)}</td>
                            {showFinancials && (
                              <td className="mono text-right">{formatPkr(item.rawValue)}</td>
                            )}
                            <td className="mono text-right">{formatNumber(item.slabSqft, 1)}</td>
                            {showFinancials && (
                              <td className="mono text-right">{formatPkr(item.slabValue)}</td>
                            )}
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
                    <h2 className="card-title">Stone Colors &amp; Slab Width Catalogs</h2>
                    <p className="card-subtitle">
                      {snapshot.stoneColors.length} colors · {snapshot.slabWidths.length} width presets
                    </p>
                  </div>
                  {showFinancials && (
                    <div className="action-bar">
                      <button
                        type="button"
                        className="btn"
                        style={{ padding: "5px 10px", fontSize: "11.5px" }}
                        onClick={() => setActiveModal("add_color")}
                      >
                        <Plus size={13} /> Color
                      </button>
                      <button
                        type="button"
                        className="btn"
                        style={{ padding: "5px 10px", fontSize: "11.5px" }}
                        onClick={() => setActiveModal("add_width")}
                      >
                        <Plus size={13} /> Width
                      </button>
                    </div>
                  )}
                </div>
                <div style={{ display: "grid", gap: "14px" }}>
                  <div>
                    <div style={{ fontSize: "12px", fontWeight: 700, marginBottom: "8px", color: "var(--text-secondary)" }}>
                      Stone Colors
                    </div>
                    {snapshot.stoneColors.length === 0 ? (
                      <div style={{ fontSize: "12.5px", color: "var(--text-muted)" }}>
                        No stone colors cataloged in Firestore.
                      </div>
                    ) : (
                      <div style={{ display: "flex", flexWrap: "wrap", gap: "8px" }}>
                        {snapshot.stoneColors.map((sc) => (
                          <span key={sc.id} className="status-pill">
                            <span
                              style={{
                                width: "10px",
                                height: "10px",
                                borderRadius: "999px",
                                backgroundColor: sc.hexCode || "#D4AF37",
                              }}
                            />
                            {sc.name}
                          </span>
                        ))}
                      </div>
                    )}
                  </div>

                  <div>
                    <div style={{ fontSize: "12px", fontWeight: 700, marginBottom: "8px", color: "var(--text-secondary)" }}>
                      Slab Width Presets (inches)
                    </div>
                    {snapshot.slabWidths.length === 0 ? (
                      <div style={{ fontSize: "12.5px", color: "var(--text-muted)" }}>
                        No slab widths configured in Firestore.
                      </div>
                    ) : (
                      <div style={{ display: "flex", flexWrap: "wrap", gap: "8px" }}>
                        {snapshot.slabWidths.map((sw) => (
                          <span key={sw.id} className="code-chip">
                            {sw.widthInches}&quot; {sw.isCustom ? "(Custom)" : ""}
                          </span>
                        ))}
                      </div>
                    )}
                  </div>
                </div>
              </div>
            </div>
          </div>
        );
      }}
    </DataStateGuard>
  );
}
