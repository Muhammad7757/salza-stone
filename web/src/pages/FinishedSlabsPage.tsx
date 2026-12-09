import { useState } from "react";
import { Layers, ShoppingBag, SlidersHorizontal } from "lucide-react";
import { DataStateGuard, ModuleToolbar } from "../components/DataStateGuard";
import {
  AdjustSlabStockModal,
  ProduceSlabsModal,
  SlabSaleModal,
} from "../components/ErpWorkflowModals";
import { useErpData } from "../context/ErpDataContext";
import { formatNumber, formatPkr } from "../services/erpAccounting";
import type { ErpFinishedSlab, ErpRouteId } from "../types/erp";

interface FinishedSlabsPageProps {
  readonly onNavigate: (route: ErpRouteId) => void;
}

export function FinishedSlabsPage({ onNavigate }: FinishedSlabsPageProps) {
  const { slabProductionMode, slabSaleMode } = useErpData();
  const [search, setSearch] = useState("");
  const [statusFilter, setStatusFilter] = useState("ALL");
  const [colorFilter, setColorFilter] = useState("ALL");

  const [showProduceModal, setShowProduceModal] = useState(false);
  const [sellingSlab, setSellingSlab] = useState<ErpFinishedSlab | "ANY" | null>(null);
  const [adjustingSlab, setAdjustingSlab] = useState<ErpFinishedSlab | null>(null);

  return (
    <DataStateGuard route="finished_slabs" moduleLabel="Finished Slabs" onNavigate={onNavigate}>
      {({ snapshot, showFinancials }) => {
        const colorsMap = new Map<string, string>();
        for (const s of snapshot.finishedSlabs) {
          const trimmed = s.stoneColor.trim();
          if (trimmed.length > 0) {
            const norm = trimmed.toLowerCase();
            if (!colorsMap.has(norm)) colorsMap.set(norm, trimmed);
          }
        }
        const colors = Array.from(colorsMap.entries()).sort((a, b) => a[1].localeCompare(b[1]));

        const filtered = snapshot.finishedSlabs.filter((s) => {
          if (statusFilter !== "ALL" && s.status !== statusFilter) return false;
          if (colorFilter !== "ALL" && s.stoneColor.trim().toLowerCase() !== colorFilter) return false;
          if (search.trim().length > 0) {
            const q = search.trim().toLowerCase();
            const hay = `${s.slabId} ${s.blockNumber} ${s.stoneColor} ${s.notes}`.toLowerCase();
            if (!hay.includes(q)) return false;
          }
          return true;
        });

        const totalAvailSqft = filtered.reduce((sum, s) => sum + s.availableSqft, 0);
        const totalPieces = filtered.reduce((sum, s) => sum + s.quantityPieces, 0);
        const totalValuation = filtered.reduce(
          (sum, s) => sum + s.availableSqft * (s.costPerSqft ?? 0),
          0
        );

        return (
          <div style={{ display: "flex", flexDirection: "column", gap: "18px" }}>
            <ModuleToolbar
              title="Finished Slabs Lot Inventory"
              subtitle={`${filtered.length} lots · ${totalPieces} pcs · ${formatNumber(totalAvailSqft, 1)} available sqft${showFinancials ? ` · Value ${formatPkr(totalValuation)}` : ""}`}
              showFinancials={showFinancials}
            />

            <div style={{ display: "flex", justifyContent: "flex-end", gap: "10px", flexWrap: "wrap" }}>
              <button
                type="button"
                className="btn btn-gold"
                data-testid="slabs_produce_btn"
                onClick={() => setShowProduceModal(true)}
              >
                <Layers size={14} />
                + Produce Slabs ({slabProductionMode === "AGGREGATE" ? "Aggregate" : "Dimension"})
              </button>
              {showFinancials && (
                <button
                  type="button"
                  className="btn btn-primary"
                  data-testid="slabs_sell_btn"
                  onClick={() => setSellingSlab("ANY")}
                >
                  <ShoppingBag size={14} />
                  Sell Slabs ({slabSaleMode === "AGGREGATE" ? "Aggregate" : "Multi-Lot"})
                </button>
              )}
            </div>

            {showProduceModal && (
              <ProduceSlabsModal snapshot={snapshot} onClose={() => setShowProduceModal(false)} />
            )}
            {sellingSlab && (
              <SlabSaleModal
                snapshot={snapshot}
                initialSlab={sellingSlab === "ANY" ? null : sellingSlab}
                onClose={() => setSellingSlab(null)}
              />
            )}
            {adjustingSlab && (
              <AdjustSlabStockModal slab={adjustingSlab} onClose={() => setAdjustingSlab(null)} />
            )}

            <div className="card">
              <div className="filter-bar">
                <div className="filter-controls">
                  <input
                    type="search"
                    className="erp-input"
                    placeholder="Search slab ID, block #, notes..."
                    value={search}
                    onChange={(e) => setSearch(e.target.value)}
                    style={{ minWidth: "240px" }}
                  />
                  <select
                    className="erp-select"
                    value={statusFilter}
                    onChange={(e) => setStatusFilter(e.target.value)}
                    aria-label="Filter slabs by status"
                  >
                    <option value="ALL">All Statuses ({snapshot.finishedSlabs.length})</option>
                    <option value="IN_STOCK">IN_STOCK</option>
                    <option value="PARTIALLY_SOLD">PARTIALLY_SOLD</option>
                    <option value="SOLD_OUT">SOLD_OUT</option>
                  </select>
                  <select
                    className="erp-select"
                    value={colorFilter}
                    onChange={(e) => setColorFilter(e.target.value)}
                    aria-label="Filter slabs by stone color"
                  >
                    <option value="ALL">All Stone Colors</option>
                    {colors.map(([normColor, displayColor]) => (
                      <option key={normColor} value={normColor}>
                        {displayColor}
                      </option>
                    ))}
                  </select>
                </div>
              </div>

              <div className="table-wrap">
                <table className="erp-table">
                  <thead>
                    <tr>
                      <th>Slab ID</th>
                      <th>Block #</th>
                      <th>Stone Color</th>
                      <th>Dimensions (L × W in)</th>
                      <th className="text-right">Pieces</th>
                      <th className="text-right">Total Sqft</th>
                      <th className="text-right">Sold Sqft</th>
                      <th className="text-right">Available Sqft</th>
                      {showFinancials && <th className="text-right">Cost / Sqft</th>}
                      {showFinancials && <th className="text-right">Selling Rate</th>}
                      {showFinancials && <th className="text-right">Stock Value</th>}
                      <th>Status</th>
                      <th className="text-right">Actions</th>
                    </tr>
                  </thead>
                  <tbody>
                    {filtered.length === 0 ? (
                      <tr>
                        <td colSpan={showFinancials ? 13 : 10} className="empty-table-cell">
                          No finished slab lots match your current filter.
                        </td>
                      </tr>
                    ) : (
                      filtered.map((s) => (
                        <tr key={s.slabId}>
                          <td className="mono" style={{ fontWeight: 700 }}>
                            {s.slabId}
                          </td>
                          <td className="mono">{s.blockNumber}</td>
                          <td>{s.stoneColor}</td>
                          <td className="mono">
                            {s.lengthInches > 0 && s.widthInches > 0
                              ? `${formatNumber(s.lengthInches, 0)} × ${formatNumber(s.widthInches, 0)}`
                              : "Aggregate Lot"}
                          </td>
                          <td className="mono text-right">{s.quantityPieces}</td>
                          <td className="mono text-right">{formatNumber(s.totalSqft, 1)}</td>
                          <td className="mono text-right">{formatNumber(s.soldSqft, 1)}</td>
                          <td className="mono text-right" style={{ fontWeight: 600 }}>
                            {formatNumber(s.availableSqft, 1)}
                          </td>
                          {showFinancials && (
                            <td className="mono text-right">
                              {s.costPerSqft !== null ? formatPkr(s.costPerSqft) : "—"}
                            </td>
                          )}
                          {showFinancials && (
                            <td className="mono text-right">
                              {s.sellingRatePerSqft !== null ? formatPkr(s.sellingRatePerSqft) : "—"}
                            </td>
                          )}
                          {showFinancials && (
                            <td className="mono text-right" style={{ fontWeight: 600 }}>
                              {s.costPerSqft !== null
                                ? formatPkr(s.availableSqft * s.costPerSqft)
                                : "—"}
                            </td>
                          )}
                          <td>
                            <span
                              className={`status-pill ${
                                s.status === "IN_STOCK"
                                  ? "spark"
                                  : s.status === "PARTIALLY_SOLD"
                                    ? "amber"
                                    : "sky"
                              }`}
                            >
                              {s.status}
                            </span>
                          </td>
                          <td className="text-right">
                            <div style={{ display: "flex", gap: "6px", justifyContent: "flex-end" }}>
                              {showFinancials && s.availableSqft > 0.01 && s.status !== "SOLD_OUT" && (
                                <button
                                  type="button"
                                  className="btn btn-primary"
                                  style={{ padding: "4px 8px", fontSize: "11px" }}
                                  onClick={() => setSellingSlab(s)}
                                >
                                  Sell
                                </button>
                              )}
                              <button
                                type="button"
                                className="btn"
                                style={{ padding: "4px 8px", fontSize: "11px" }}
                                onClick={() => setAdjustingSlab(s)}
                              >
                                <SlidersHorizontal size={11} /> Adjust
                              </button>
                            </div>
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
