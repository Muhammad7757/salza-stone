import { ArrowUpRight } from "lucide-react";
import { DataStateGuard, ModuleToolbar } from "../components/DataStateGuard";
import { useErpData } from "../context/ErpDataContext";
import { formatNumber, formatPkr } from "../services/erpAccounting";
import type { ErpRouteId } from "../types/erp";

interface InventoryPageProps {
  readonly onNavigate: (route: ErpRouteId) => void;
}

export function InventoryPage({ onNavigate }: InventoryPageProps) {
  const { stoneBreakdown } = useErpData();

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

            <div className="split-grid-2">
              <div className="card">
                <div className="card-header">
                  <div>
                    <h2 className="card-title">Inventory Breakdown by Stone Color</h2>
                    <p className="card-subtitle">Active raw yard tonnage &amp; available slab sqft</p>
                  </div>
                  <div className="action-bar">
                    <button type="button" className="btn" onClick={() => onNavigate("raw_blocks")}>
                      Raw Blocks
                      <ArrowUpRight size={14} />
                    </button>
                    <button
                      type="button"
                      className="btn"
                      onClick={() => onNavigate("finished_slabs")}
                    >
                      Slabs
                      <ArrowUpRight size={14} />
                    </button>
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
