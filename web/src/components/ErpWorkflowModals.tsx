import { useState } from "react";
import { Plus, Trash2, Layers, Scissors, PackagePlus, ShoppingBag, SlidersHorizontal } from "lucide-react";
import { useErpData } from "../context/ErpDataContext";
import { formatNumber, formatPkr } from "../services/erpAccounting";
import {
  getCashBankAccounts,
  getCustomerDropdownOptions,
  getCutterDropdownOptions,
  getSupplierDropdownOptions,
} from "../utils/partyOptions";
import {
  collectOtherSelectedSlabIds,
  computeMultiLineSalePreview,
  getSelectableSlabsForSaleLine,
  hasUnselectedStockLot,
  validateAndBuildMultiLineSale,
  type AdditionalSlabSaleLineInput,
} from "../utils/slabSaleLines";
import { SearchableSelect, type SearchableDropdownOption } from "./SearchableSelect";
import type { ErpCuttingRecord, ErpFinishedSlab, ErpRawBlock, ErpReadSnapshot } from "../types/erp";

const MODAL_BACKDROP_STYLE: React.CSSProperties = {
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
};

interface ModalCardProps {
  readonly width?: string;
  readonly children: React.ReactNode;
}

function ModalCard({ width = "560px", children }: ModalCardProps) {
  return (
    <div
      className="card"
      style={{
        width,
        maxWidth: "95%",
        maxHeight: "92vh",
        overflowY: "auto",
        backgroundColor: "var(--bg-card)",
        padding: "24px",
      }}
    >
      {children}
    </div>
  );
}

// ============================================================================
// 1. Register Raw Block Purchase Modal
// ============================================================================

export function RegisterRawBlockModal({
  snapshot,
  onClose,
}: {
  readonly snapshot: ErpReadSnapshot;
  readonly onClose: () => void;
}) {
  const { recordTransaction } = useErpData();
  const supplierOptions = getSupplierDropdownOptions(snapshot);
  const cashAccounts = getCashBankAccounts(snapshot);
  const defaultCashId = cashAccounts[0]?.id ?? "acc_cash_muhammad";

  const [blockNumber, setBlockNumber] = useState("");
  const [supplierName, setSupplierName] = useState(supplierOptions[0]?.value ?? "");
  const [stoneColor, setStoneColor] = useState(
    snapshot.stoneColors.find((c) => c.isActive)?.name ?? "Ziarat White"
  );
  const [vehicleNumber, setVehicleNumber] = useState("");
  const [weightTons, setWeightTons] = useState("20");
  const [isPendingRate, setIsPendingRate] = useState(false);
  const [ratePerTon, setRatePerTon] = useState("10000");
  const [freightAmount, setFreightAmount] = useState("0");
  const [freightCashId, setFreightCashId] = useState(defaultCashId);
  const [paymentMode, setPaymentMode] = useState<"Credit" | "Cash" | "Partial">("Credit");
  const [paidStone, setPaidStone] = useState("0");
  const [stoneCashId, setStoneCashId] = useState(defaultCashId);
  const [notes, setNotes] = useState("");
  const [error, setError] = useState<string | null>(null);

  const wVal = Math.max(0, Number(weightTons) || 0);
  const rVal = isPendingRate ? 0 : Math.max(0, Number(ratePerTon) || 0);
  const frtVal = Math.max(0, Number(freightAmount) || 0);
  const stoneCost = wVal * rVal;
  const landedCost = stoneCost + frtVal;
  const paidForStone = isPendingRate
    ? 0
    : paymentMode === "Cash"
      ? stoneCost
      : paymentMode === "Partial"
        ? Math.min(stoneCost, Math.max(0, Number(paidStone) || 0))
        : 0;

  const colorOptions: SearchableDropdownOption[] = snapshot.stoneColors
    .filter((c) => c.isActive)
    .map((c) => ({ value: c.name, label: c.name, secondary: c.hexCode }));

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    const trimmedBlk = blockNumber.trim();
    if (!trimmedBlk) {
      setError("Enter a Raw Block #.");
      return;
    }
    if (!supplierName.trim()) {
      setError("Select or enter a Supplier.");
      return;
    }
    if (wVal <= 0) {
      setError("Weight (tons) must be positive.");
      return;
    }
    if (!isPendingRate && rVal <= 0) {
      setError("Enter a valid rate per ton or enable Pending Rate.");
      return;
    }
    const existing = snapshot.rawBlocks.find(
      (b) =>
        b.blockNumber.trim().toLowerCase() === trimmedBlk.toLowerCase() &&
        b.cuttingStatus !== "REVERSED"
    );
    if (existing) {
      setError(`Block #${trimmedBlk} already exists.`);
      return;
    }

    recordTransaction({
      type: "PURCHASE",
      partyName: supplierName.trim(),
      description: `Raw Block #${trimmedBlk} (${stoneColor.trim() || "Stone"}) · ${wVal.toFixed(2)} t`,
      amount: landedCost,
      paidAmount: isPendingRate ? frtVal : paidForStone + frtVal,
      paymentMethod: isPendingRate || paymentMode === "Credit" ? "Credit" : "Cash",
      cashAccountId: paidForStone <= 0.01 && frtVal > 0.01 ? freightCashId : stoneCashId,
      targetCashAccountId: frtVal > 0.01 ? freightCashId : null,
      stoneColor: stoneColor.trim() || "Ziarat White",
      blockNumber: trimmedBlk,
      vehicleNumber: vehicleNumber.trim() || null,
      weightTons: wVal,
      ratePerTon: isPendingRate ? 0 : rVal,
      freightAmount: frtVal,
      notes: notes.trim() || null,
      purchaseStatus: isPendingRate ? "PENDING_RATE" : "FINALIZED",
    });
    onClose();
  };

  return (
    <div style={MODAL_BACKDROP_STYLE}>
      <ModalCard width="580px">
        <div style={{ display: "flex", alignItems: "center", gap: "8px", marginBottom: "14px" }}>
          <PackagePlus size={18} style={{ color: "var(--gold-primary)" }} />
          <h3 style={{ margin: 0 }}>Register Raw Block Purchase</h3>
        </div>
        <form onSubmit={handleSubmit} style={{ display: "flex", flexDirection: "column", gap: "12px" }}>
          <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: "10px" }}>
            <div>
              <label style={{ fontSize: "12px", display: "block", marginBottom: "4px", fontWeight: 600 }}>
                Block # *
              </label>
              <input
                type="text"
                className="erp-input"
                placeholder="e.g. ZW-501"
                value={blockNumber}
                onChange={(e) => setBlockNumber(e.target.value)}
                style={{ width: "100%" }}
                required
              />
            </div>
            <SearchableSelect
              label="Stone Color"
              options={colorOptions}
              value={stoneColor}
              onChange={setStoneColor}
              placeholder="Search stone color..."
              customLabel="Use new color"
              required
            />
          </div>

          <SearchableSelect
            label="Supplier"
            options={supplierOptions}
            value={supplierName}
            onChange={setSupplierName}
            placeholder="Search supplier..."
            customLabel="Use new supplier"
            required
          />

          <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr 1fr", gap: "10px" }}>
            <div>
              <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Vehicle #</label>
              <input
                type="text"
                className="erp-input"
                placeholder="e.g. TKA-882"
                value={vehicleNumber}
                onChange={(e) => setVehicleNumber(e.target.value)}
                style={{ width: "100%" }}
              />
            </div>
            <div>
              <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Weight (Tons) *</label>
              <input
                type="number"
                step="0.01"
                min="0.01"
                className="erp-input"
                value={weightTons}
                onChange={(e) => setWeightTons(e.target.value)}
                style={{ width: "100%" }}
                required
              />
            </div>
            <div>
              <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Freight (PKR)</label>
              <input
                type="number"
                step="1"
                min="0"
                className="erp-input"
                value={freightAmount}
                onChange={(e) => setFreightAmount(e.target.value)}
                style={{ width: "100%" }}
              />
            </div>
          </div>

          <label style={{ display: "inline-flex", alignItems: "center", gap: "8px", fontSize: "12.5px", cursor: "pointer" }}>
            <input
              type="checkbox"
              checked={isPendingRate}
              onChange={(e) => setIsPendingRate(e.target.checked)}
            />
            Rate Pending (Deferred Quarry Settlement — PENDING_RATE)
          </label>

          {!isPendingRate && (
            <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: "10px" }}>
              <div>
                <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Rate / Ton (PKR) *</label>
                <input
                  type="number"
                  min="1"
                  className="erp-input"
                  value={ratePerTon}
                  onChange={(e) => setRatePerTon(e.target.value)}
                  style={{ width: "100%" }}
                  required
                />
              </div>
              <div>
                <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Stone Payment Mode</label>
                <select
                  className="erp-select"
                  value={paymentMode}
                  onChange={(e) => setPaymentMode(e.target.value as "Credit" | "Cash" | "Partial")}
                  style={{ width: "100%" }}
                >
                  <option value="Credit">Credit (Supplier Payable)</option>
                  <option value="Cash">Cash (Paid in Full)</option>
                  <option value="Partial">Partial Stone Payment</option>
                </select>
              </div>
            </div>
          )}

          {(!isPendingRate && paymentMode !== "Credit") || frtVal > 0 ? (
            <div style={{ display: "grid", gridTemplateColumns: paymentMode === "Partial" && !isPendingRate ? "1fr 1fr 1fr" : "1fr 1fr", gap: "10px" }}>
              {paymentMode === "Partial" && !isPendingRate && (
                <div>
                  <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Stone Paid (PKR)</label>
                  <input
                    type="number"
                    min="0"
                    max={stoneCost}
                    className="erp-input"
                    value={paidStone}
                    onChange={(e) => setPaidStone(e.target.value)}
                    style={{ width: "100%" }}
                  />
                </div>
              )}
              {!isPendingRate && paymentMode !== "Credit" && (
                <div>
                  <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Stone Cash Account</label>
                  <select
                    className="erp-select"
                    value={stoneCashId}
                    onChange={(e) => setStoneCashId(e.target.value)}
                    style={{ width: "100%" }}
                  >
                    {cashAccounts.map((acc) => (
                      <option key={acc.id} value={acc.id}>{acc.name}</option>
                    ))}
                  </select>
                </div>
              )}
              {frtVal > 0 && (
                <div>
                  <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Freight Cash Account</label>
                  <select
                    className="erp-select"
                    value={freightCashId}
                    onChange={(e) => setFreightCashId(e.target.value)}
                    style={{ width: "100%" }}
                  >
                    {cashAccounts.map((acc) => (
                      <option key={acc.id} value={acc.id}>{acc.name}</option>
                    ))}
                  </select>
                </div>
              )}
            </div>
          ) : null}

          <div>
            <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Notes (optional)</label>
            <input
              type="text"
              className="erp-input"
              value={notes}
              onChange={(e) => setNotes(e.target.value)}
              style={{ width: "100%" }}
            />
          </div>

          <div
            style={{
              padding: "10px 12px",
              borderRadius: "8px",
              border: "1px solid var(--border-subtle, #333)",
              fontSize: "12px",
              display: "flex",
              justifyContent: "space-between",
            }}
          >
            <span>Landed Cost Preview:</span>
            <strong className="mono" style={{ color: "var(--gold-primary)" }}>{formatPkr(landedCost)}</strong>
          </div>

          {error && <div style={{ color: "#e74c3c", fontSize: "12px", fontWeight: 600 }}>{error}</div>}

          <div style={{ display: "flex", justifyContent: "flex-end", gap: "10px", marginTop: "6px" }}>
            <button type="button" className="btn" onClick={onClose}>Cancel</button>
            <button type="submit" className="btn btn-primary">Save Block & Post Voucher</button>
          </div>
        </form>
      </ModalCard>
    </div>
  );
}

// ============================================================================
// 2. Dispatch Raw Block to Cutting Modal
// ============================================================================

export function DispatchCuttingModal({
  snapshot,
  initialBlock,
  onClose,
}: {
  readonly snapshot: ErpReadSnapshot;
  readonly initialBlock?: ErpRawBlock | null;
  readonly onClose: () => void;
}) {
  const { dispatchBlockForCutting } = useErpData();
  const cutterOptions = getCutterDropdownOptions(snapshot);
  const cashAccounts = getCashBankAccounts(snapshot);

  const rawBlocksEligible = snapshot.rawBlocks.filter((b) => {
    const cs = b.cuttingStatus.trim().toUpperCase();
    const ps = b.purchaseStatus.trim().toUpperCase();
    return ps !== "REVERSED" && cs !== "SLICED" && cs !== "SOLD_RAW" && cs !== "REVERSED";
  });

  const [selectedBlockNum, setSelectedBlockNum] = useState(
    initialBlock?.blockNumber ?? rawBlocksEligible.find((b) => b.cuttingStatus === "RAW")?.blockNumber ?? rawBlocksEligible[0]?.blockNumber ?? ""
  );
  const activeBlock =
    rawBlocksEligible.find((b) => b.blockNumber === selectedBlockNum) ?? initialBlock ?? null;

  const [cutterName, setCutterName] = useState(cutterOptions[0]?.value ?? "");
  const [dispatchWeight, setDispatchWeight] = useState(
    activeBlock ? String(activeBlock.weightTons) : "20"
  );
  const [cuttingRatePerTon, setCuttingRatePerTon] = useState("1500");
  const [bladeCharges, setBladeCharges] = useState("0");
  const [laborCharges, setLaborCharges] = useState("0");
  const [loadingCharges, setLoadingCharges] = useState("0");
  const [transportCharges, setTransportCharges] = useState("0");
  const [paidNowAmount, setPaidNowAmount] = useState("0");
  const [cashAccountId, setCashAccountId] = useState(cashAccounts[0]?.id ?? "acc_cash_muhammad");
  const [notes, setNotes] = useState("");
  const [error, setError] = useState<string | null>(null);

  const wVal = Math.max(0, Number(dispatchWeight) || activeBlock?.weightTons || 0);
  const rVal = Math.max(0, Number(cuttingRatePerTon) || 0);
  const totalCutting =
    wVal * rVal +
    (Math.max(0, Number(bladeCharges) || 0) +
      Math.max(0, Number(laborCharges) || 0) +
      Math.max(0, Number(loadingCharges) || 0) +
      Math.max(0, Number(transportCharges) || 0));

  const blockOptions: SearchableDropdownOption[] = rawBlocksEligible.map((b) => ({
    value: b.blockNumber,
    label: `Block #${b.blockNumber} (${b.stoneColor})`,
    secondary: `${formatNumber(b.weightTons)}t · ${b.cuttingStatus}`,
  }));

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    if (!selectedBlockNum.trim()) {
      setError("Select a Raw Block to dispatch.");
      return;
    }
    if (!cutterName.trim()) {
      setError("Select or enter a Cutting Company.");
      return;
    }
    if (wVal <= 0) {
      setError("Dispatch weight must be positive.");
      return;
    }
    dispatchBlockForCutting({
      blockNumber: selectedBlockNum.trim(),
      cutterName: cutterName.trim(),
      dispatchWeightTons: wVal,
      cuttingRatePerTon: rVal,
      bladeCharges: Math.max(0, Number(bladeCharges) || 0),
      laborCharges: Math.max(0, Number(laborCharges) || 0),
      loadingUnloadingCharges: Math.max(0, Number(loadingCharges) || 0),
      transportCharges: Math.max(0, Number(transportCharges) || 0),
      paidNowAmount: Math.max(0, Number(paidNowAmount) || 0),
      cashAccountId,
      notes: notes.trim() || undefined,
    });
    onClose();
  };

  return (
    <div style={MODAL_BACKDROP_STYLE}>
      <ModalCard width="560px">
        <div style={{ display: "flex", alignItems: "center", gap: "8px", marginBottom: "14px" }}>
          <Scissors size={18} style={{ color: "var(--gold-primary)" }} />
          <h3 style={{ margin: 0 }}>
            Send Raw Block to Cutting{selectedBlockNum ? ` · #${selectedBlockNum}` : ""}
          </h3>
        </div>
        <form onSubmit={handleSubmit} style={{ display: "flex", flexDirection: "column", gap: "12px" }}>
          {!initialBlock && (
            <SearchableSelect
              label="Select Raw Block"
              options={blockOptions}
              value={selectedBlockNum}
              onChange={(blk) => {
                setSelectedBlockNum(blk);
                const match = rawBlocksEligible.find((b) => b.blockNumber === blk);
                if (match) setDispatchWeight(String(match.weightTons));
              }}
              placeholder="Search raw block..."
              allowCustom={false}
              required
            />
          )}

          <SearchableSelect
            label="Cutting Company / Gangsaw"
            options={cutterOptions}
            value={cutterName}
            onChange={setCutterName}
            placeholder="Search cutting company..."
            customLabel="Use new cutter"
            required
          />

          <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: "10px" }}>
            <div>
              <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Dispatch Weight (Tons)</label>
              <input
                type="number"
                step="0.01"
                min="0.01"
                className="erp-input"
                value={dispatchWeight}
                onChange={(e) => setDispatchWeight(e.target.value)}
                style={{ width: "100%" }}
                required
              />
            </div>
            <div>
              <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Cutting Rate / Ton (PKR)</label>
              <input
                type="number"
                min="0"
                className="erp-input"
                value={cuttingRatePerTon}
                onChange={(e) => setCuttingRatePerTon(e.target.value)}
                style={{ width: "100%" }}
              />
            </div>
          </div>

          <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr 1fr 1fr", gap: "8px" }}>
            <div>
              <label style={{ fontSize: "11px", display: "block", marginBottom: "4px" }}>Blade</label>
              <input type="number" min="0" className="erp-input" value={bladeCharges} onChange={(e) => setBladeCharges(e.target.value)} style={{ width: "100%" }} />
            </div>
            <div>
              <label style={{ fontSize: "11px", display: "block", marginBottom: "4px" }}>Labor</label>
              <input type="number" min="0" className="erp-input" value={laborCharges} onChange={(e) => setLaborCharges(e.target.value)} style={{ width: "100%" }} />
            </div>
            <div>
              <label style={{ fontSize: "11px", display: "block", marginBottom: "4px" }}>Loading</label>
              <input type="number" min="0" className="erp-input" value={loadingCharges} onChange={(e) => setLoadingCharges(e.target.value)} style={{ width: "100%" }} />
            </div>
            <div>
              <label style={{ fontSize: "11px", display: "block", marginBottom: "4px" }}>Transport</label>
              <input type="number" min="0" className="erp-input" value={transportCharges} onChange={(e) => setTransportCharges(e.target.value)} style={{ width: "100%" }} />
            </div>
          </div>

          <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: "10px" }}>
            <div>
              <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Immediate Cash Paid (PKR)</label>
              <input
                type="number"
                min="0"
                max={totalCutting}
                className="erp-input"
                value={paidNowAmount}
                onChange={(e) => setPaidNowAmount(e.target.value)}
                style={{ width: "100%" }}
              />
            </div>
            <div>
              <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Cash / Bank Account</label>
              <select
                className="erp-select"
                value={cashAccountId}
                onChange={(e) => setCashAccountId(e.target.value)}
                style={{ width: "100%" }}
              >
                {cashAccounts.map((acc) => (
                  <option key={acc.id} value={acc.id}>{acc.name}</option>
                ))}
              </select>
            </div>
          </div>

          <div>
            <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Dispatch Notes</label>
            <input type="text" className="erp-input" value={notes} onChange={(e) => setNotes(e.target.value)} style={{ width: "100%" }} />
          </div>

          <div
            style={{
              padding: "10px 12px",
              borderRadius: "8px",
              border: "1px solid var(--border-subtle, #333)",
              fontSize: "12px",
              display: "flex",
              justifyContent: "space-between",
            }}
          >
            <span>Total Cutting Cost (Cutter + Charges):</span>
            <strong className="mono" style={{ color: "var(--gold-primary)" }}>{formatPkr(totalCutting)}</strong>
          </div>

          {error && <div style={{ color: "#e74c3c", fontSize: "12px", fontWeight: 600 }}>{error}</div>}

          <div style={{ display: "flex", justifyContent: "flex-end", gap: "10px", marginTop: "6px" }}>
            <button type="button" className="btn" onClick={onClose}>Cancel</button>
            <button type="submit" className="btn btn-primary">Dispatch to Cutting</button>
          </div>
        </form>
      </ModalCard>
    </div>
  );
}

// ============================================================================
// 3. Produce Slabs / Multi-Lot or Aggregate Cutting Completion Modal
// ============================================================================

interface DraftLotRow {
  readonly id: number;
  readonly lengthInches: string;
  readonly widthInches: string;
  readonly quantityPieces: string;
  readonly estimatedSellingRate: string;
  readonly notes: string;
}

export function ProduceSlabsModal({
  snapshot,
  initialRecord,
  initialBlockNumber,
  onClose,
}: {
  readonly snapshot: ErpReadSnapshot;
  readonly initialRecord?: ErpCuttingRecord | null;
  readonly initialBlockNumber?: string | null;
  readonly onClose: () => void;
}) {
  const { slabProductionMode, setSlabProductionMode, completeCuttingMultiLot } = useErpData();
  const activeWidths = snapshot.slabWidths.filter((w) => w.isActive);
  const defaultWidth = activeWidths[0]?.widthInches ?? 60;

  const eligibleBlocks = snapshot.rawBlocks.filter((b) => {
    const cs = b.cuttingStatus.trim().toUpperCase();
    return b.purchaseStatus !== "REVERSED" && cs !== "SOLD_RAW" && cs !== "REVERSED";
  });

  const [blockNumber, setBlockNumber] = useState(
    initialRecord?.blockNumber ??
      initialBlockNumber ??
      eligibleBlocks.find((b) => b.cuttingStatus === "IN_CUTTING" || b.cuttingStatus === "PROCESSING")?.blockNumber ??
      eligibleBlocks[0]?.blockNumber ??
      ""
  );

  // Dimension Mode multi-lot rows
  const [lots, setLots] = useState<DraftLotRow[]>([
    { id: 1, lengthInches: "96", widthInches: String(defaultWidth), quantityPieces: "10", estimatedSellingRate: "220", notes: "" },
  ]);

  // Aggregate Sqft Mode fields
  const [aggPieces, setAggPieces] = useState("25");
  const [aggSqft, setAggSqft] = useState("1000");
  const [aggRate, setAggRate] = useState("220");
  const [aggNotes, setAggNotes] = useState("");

  // Shared waste & completion flags
  const [wasteTons, setWasteTons] = useState("1.0");
  const [wasteSqft, setWasteSqft] = useState("0");
  const [isPartial, setIsPartial] = useState(false);
  const [notes, setNotes] = useState("");
  const [error, setError] = useState<string | null>(null);

  const selectedBlock = eligibleBlocks.find((b) => b.blockNumber === blockNumber) ?? null;

  const dimensionTotalSqft = lots.reduce((sum, lot) => {
    const l = Math.max(0, Number(lot.lengthInches) || 0);
    const w = Math.max(0, Number(lot.widthInches) || 0);
    const pcs = Math.max(0, Math.floor(Number(lot.quantityPieces) || 0));
    return sum + ((l * w) / 144) * pcs;
  }, 0);

  const batchSqft =
    slabProductionMode === "AGGREGATE"
      ? Math.max(0, Number(aggSqft) || 0)
      : dimensionTotalSqft;

  const existingBlockSqft = snapshot.finishedSlabs
    .filter((s) => s.blockNumber === blockNumber && s.status !== "REVERSED")
    .reduce((s, sl) => s + sl.totalSqft, 0);
  const totalProdCost =
    (selectedBlock?.totalLandedCost ?? 0) + (selectedBlock?.cuttingCost ?? 0);
  const estCostPerSqft =
    existingBlockSqft + batchSqft > 0 ? totalProdCost / (existingBlockSqft + batchSqft) : 0;

  const blockOptions: SearchableDropdownOption[] = eligibleBlocks.map((b) => ({
    value: b.blockNumber,
    label: `Block #${b.blockNumber} (${b.stoneColor})`,
    secondary: `${formatNumber(b.weightTons)}t · ${b.cuttingStatus}`,
  }));

  const handleAddLot = () => {
    setLots((prev) => [
      ...prev,
      {
        id: Date.now(),
        lengthInches: "96",
        widthInches: String(defaultWidth),
        quantityPieces: "5",
        estimatedSellingRate: "220",
        notes: "",
      },
    ]);
  };

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    if (!blockNumber.trim()) {
      setError("Select a block to produce finished slabs from.");
      return;
    }
    if (slabProductionMode === "AGGREGATE") {
      const pcs = Math.floor(Number(aggPieces) || 0);
      const sqft = Number(aggSqft) || 0;
      if (pcs <= 0 || sqft <= 0) {
        setError("Enter valid total pieces and total produced sqft.");
        return;
      }
      completeCuttingMultiLot({
        recordId: initialRecord?.id,
        blockNumber: blockNumber.trim(),
        aggregateLot: {
          totalPieces: pcs,
          producedSqft: sqft,
          estimatedSellingRate: Math.max(0, Number(aggRate) || 0),
          notes: aggNotes.trim() || undefined,
        },
        wasteTons: Math.max(0, Number(wasteTons) || 0),
        wasteSqft: Math.max(0, Number(wasteSqft) || 0),
        isPartial,
        notes: notes.trim() || undefined,
      });
    } else {
      const validLots = lots
        .map((l) => ({
          lengthInches: Number(l.lengthInches) || 0,
          widthInches: Number(l.widthInches) || 0,
          quantityPieces: Math.floor(Number(l.quantityPieces) || 0),
          estimatedSellingRate: Math.max(0, Number(l.estimatedSellingRate) || 0),
          notes: l.notes.trim() || undefined,
        }))
        .filter((l) => l.lengthInches > 0 && l.widthInches > 0 && l.quantityPieces > 0);
      if (validLots.length === 0) {
        setError("Add at least one valid slab lot (length, width, pieces > 0).");
        return;
      }
      completeCuttingMultiLot({
        recordId: initialRecord?.id,
        blockNumber: blockNumber.trim(),
        lots: validLots,
        wasteTons: Math.max(0, Number(wasteTons) || 0),
        wasteSqft: Math.max(0, Number(wasteSqft) || 0),
        isPartial,
        notes: notes.trim() || undefined,
      });
    }
    onClose();
  };

  return (
    <div style={MODAL_BACKDROP_STYLE}>
      <ModalCard width="660px">
        <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", gap: "10px", marginBottom: "12px", flexWrap: "wrap" }}>
          <div style={{ display: "flex", alignItems: "center", gap: "8px" }}>
            <Layers size={18} style={{ color: "var(--gold-primary)" }} />
            <h3 style={{ margin: 0 }}>Produce Finished Slabs</h3>
          </div>
          <div style={{ display: "inline-flex", gap: "6px" }}>
            <button
              type="button"
              className={slabProductionMode === "DIMENSION" ? "btn btn-primary" : "btn"}
              style={{ padding: "5px 10px", fontSize: "11.5px" }}
              onClick={() => setSlabProductionMode("DIMENSION")}
            >
              Dimension Mode (Multi-Lot)
            </button>
            <button
              type="button"
              className={slabProductionMode === "AGGREGATE" ? "btn btn-primary" : "btn"}
              style={{ padding: "5px 10px", fontSize: "11.5px" }}
              onClick={() => setSlabProductionMode("AGGREGATE")}
            >
              Aggregate Sqft Mode
            </button>
          </div>
        </div>

        <form onSubmit={handleSubmit} style={{ display: "flex", flexDirection: "column", gap: "12px" }}>
          <SearchableSelect
            label="Source Block"
            options={blockOptions}
            value={blockNumber}
            onChange={setBlockNumber}
            placeholder="Search raw/cutting block..."
            allowCustom={false}
            disabled={Boolean(initialRecord)}
            required
          />

          {slabProductionMode === "DIMENSION" ? (
            <div style={{ display: "flex", flexDirection: "column", gap: "10px" }}>
              <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center" }}>
                <strong style={{ fontSize: "12.5px" }}>Finished Slab Lots (L × W × Pieces)</strong>
                <button type="button" className="btn" style={{ padding: "4px 10px", fontSize: "11.5px" }} onClick={handleAddLot}>
                  <Plus size={13} /> Add Lot
                </button>
              </div>
              {lots.map((lot, idx) => {
                const l = Math.max(0, Number(lot.lengthInches) || 0);
                const w = Math.max(0, Number(lot.widthInches) || 0);
                const p = Math.max(0, Math.floor(Number(lot.quantityPieces) || 0));
                const sqft = ((l * w) / 144) * p;
                return (
                  <div
                    key={lot.id}
                    style={{
                      border: "1px solid var(--border-subtle, #333)",
                      borderRadius: "8px",
                      padding: "10px",
                      display: "grid",
                      gridTemplateColumns: "1fr 1fr 0.8fr 1fr auto",
                      gap: "8px",
                      alignItems: "end",
                    }}
                  >
                    <div>
                      <label style={{ fontSize: "11px", display: "block", marginBottom: "3px" }}>
                        Length (in) · Lot #{idx + 1}
                      </label>
                      <input
                        type="number"
                        step="0.5"
                        min="1"
                        className="erp-input"
                        value={lot.lengthInches}
                        onChange={(e) =>
                          setLots((prev) =>
                            prev.map((row) => (row.id === lot.id ? { ...row, lengthInches: e.target.value } : row))
                          )
                        }
                        style={{ width: "100%" }}
                      />
                    </div>
                    <div>
                      <label style={{ fontSize: "11px", display: "block", marginBottom: "3px" }}>Width (in)</label>
                      {activeWidths.length > 0 ? (
                        <select
                          className="erp-select"
                          value={lot.widthInches}
                          onChange={(e) =>
                            setLots((prev) =>
                              prev.map((row) => (row.id === lot.id ? { ...row, widthInches: e.target.value } : row))
                            )
                          }
                          style={{ width: "100%" }}
                        >
                          {activeWidths.map((sw) => (
                            <option key={sw.id} value={String(sw.widthInches)}>
                              {sw.widthInches}&quot;
                            </option>
                          ))}
                        </select>
                      ) : (
                        <input
                          type="number"
                          step="0.5"
                          min="1"
                          className="erp-input"
                          value={lot.widthInches}
                          onChange={(e) =>
                            setLots((prev) =>
                              prev.map((row) => (row.id === lot.id ? { ...row, widthInches: e.target.value } : row))
                            )
                          }
                          style={{ width: "100%" }}
                        />
                      )}
                    </div>
                    <div>
                      <label style={{ fontSize: "11px", display: "block", marginBottom: "3px" }}>Pieces</label>
                      <input
                        type="number"
                        min="1"
                        className="erp-input"
                        value={lot.quantityPieces}
                        onChange={(e) =>
                          setLots((prev) =>
                            prev.map((row) => (row.id === lot.id ? { ...row, quantityPieces: e.target.value } : row))
                          )
                        }
                        style={{ width: "100%" }}
                      />
                    </div>
                    <div>
                      <label style={{ fontSize: "11px", display: "block", marginBottom: "3px" }}>
                        Est. Rate ({formatNumber(sqft, 1)} sqft)
                      </label>
                      <input
                        type="number"
                        min="0"
                        className="erp-input"
                        value={lot.estimatedSellingRate}
                        onChange={(e) =>
                          setLots((prev) =>
                            prev.map((row) =>
                              row.id === lot.id ? { ...row, estimatedSellingRate: e.target.value } : row
                            )
                          )
                        }
                        style={{ width: "100%" }}
                      />
                    </div>
                    {lots.length > 1 && (
                      <button
                        type="button"
                        className="btn"
                        style={{ padding: "8px", color: "#e74c3c" }}
                        onClick={() => setLots((prev) => prev.filter((row) => row.id !== lot.id))}
                        aria-label="Remove lot"
                      >
                        <Trash2 size={14} />
                      </button>
                    )}
                  </div>
                );
              })}
            </div>
          ) : (
            <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr 1fr", gap: "10px" }}>
              <div>
                <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Total Number of Slabs *</label>
                <input
                  type="number"
                  min="1"
                  className="erp-input"
                  value={aggPieces}
                  onChange={(e) => setAggPieces(e.target.value)}
                  style={{ width: "100%" }}
                  required
                />
              </div>
              <div>
                <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Total Produced Sqft *</label>
                <input
                  type="number"
                  step="0.01"
                  min="0.01"
                  className="erp-input"
                  value={aggSqft}
                  onChange={(e) => setAggSqft(e.target.value)}
                  style={{ width: "100%" }}
                  required
                />
              </div>
              <div>
                <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Est. Selling Rate / Sqft</label>
                <input
                  type="number"
                  min="0"
                  className="erp-input"
                  value={aggRate}
                  onChange={(e) => setAggRate(e.target.value)}
                  style={{ width: "100%" }}
                />
              </div>
            </div>
          )}

          <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr 1fr", gap: "10px" }}>
            <div>
              <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Waste (Tons)</label>
              <input type="number" step="0.1" min="0" className="erp-input" value={wasteTons} onChange={(e) => setWasteTons(e.target.value)} style={{ width: "100%" }} />
            </div>
            <div>
              <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Wastage (Sqft)</label>
              <input type="number" step="0.5" min="0" className="erp-input" value={wasteSqft} onChange={(e) => setWasteSqft(e.target.value)} style={{ width: "100%" }} />
            </div>
            <div>
              <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Notes</label>
              <input
                type="text"
                className="erp-input"
                value={slabProductionMode === "AGGREGATE" ? aggNotes : notes}
                onChange={(e) =>
                  slabProductionMode === "AGGREGATE" ? setAggNotes(e.target.value) : setNotes(e.target.value)
                }
                style={{ width: "100%" }}
              />
            </div>
          </div>

          <label style={{ display: "inline-flex", alignItems: "center", gap: "8px", fontSize: "12.5px", cursor: "pointer" }}>
            <input type="checkbox" checked={isPartial} onChange={(e) => setIsPartial(e.target.checked)} />
            Partial Cutting Batch (keep block in PROCESSING for additional slab lots later)
          </label>

          <div
            style={{
              padding: "10px 12px",
              borderRadius: "8px",
              border: "1px solid var(--border-subtle, #333)",
              fontSize: "12px",
              display: "flex",
              justifyContent: "space-between",
            }}
          >
            <span>
              Output: <strong className="mono">{formatNumber(batchSqft, 1)} sqft</strong>
            </span>
            <span>
              Est. Cost/Sqft: <strong className="mono" style={{ color: "var(--gold-primary)" }}>{formatPkr(estCostPerSqft)}</strong>
            </span>
          </div>

          {error && <div style={{ color: "#e74c3c", fontSize: "12px", fontWeight: 600 }}>{error}</div>}

          <div style={{ display: "flex", justifyContent: "flex-end", gap: "10px", marginTop: "6px" }}>
            <button type="button" className="btn" onClick={onClose}>Cancel</button>
            <button type="submit" className="btn btn-primary">
              {isPartial ? "Save Partial Slab Batch" : "Complete Cutting & Add to Stock"}
            </button>
          </div>
        </form>
      </ModalCard>
    </div>
  );
}

// ============================================================================
// 4. Finished Slab Sale Modal (Existing Dimension Multi-Lot vs Aggregate Mode)
// ============================================================================

export function SlabSaleModal({
  snapshot,
  initialSlab,
  onClose,
}: {
  readonly snapshot: ErpReadSnapshot;
  readonly initialSlab?: ErpFinishedSlab | null;
  readonly onClose: () => void;
}) {
  const { slabSaleMode, setSlabSaleMode, recordTransaction } = useErpData();
  const customerOptions = getCustomerDropdownOptions(snapshot);
  const cashAccounts = getCashBankAccounts(snapshot);
  const inStockSlabs = snapshot.finishedSlabs.filter(
    (s) => s.availableSqft > 0.01 && s.status !== "SOLD_OUT" && s.status !== "REVERSED"
  );

  const [customerName, setCustomerName] = useState(customerOptions[0]?.value ?? "");
  const [paymentMode, setPaymentMode] = useState<"Cash" | "Credit" | "Partial">("Cash");
  const [cashAccountId, setCashAccountId] = useState(cashAccounts[0]?.id ?? "acc_cash_muhammad");
  const [partialPaid, setPartialPaid] = useState("0");
  const [notes, setNotes] = useState("");
  const [error, setError] = useState<string | null>(null);

  // Dimension Mode: per-slab sold sqft & selling rate
  const [selectedMap, setSelectedMap] = useState<Record<string, { sqft: string; rate: string }>>(() => {
    if (initialSlab) {
      return {
        [initialSlab.slabId]: {
          sqft: String(initialSlab.availableSqft),
          rate: String(initialSlab.sellingRatePerSqft ?? 220),
        },
      };
    }
    return {};
  });

  // Aggregate Sale Mode fields (Line 1 preserved + optional additional lines)
  const [aggSlabId, setAggSlabId] = useState(initialSlab?.slabId ?? inStockSlabs[0]?.slabId ?? "");
  const [aggSqft, setAggSqft] = useState(initialSlab ? String(initialSlab.availableSqft) : "100");
  const [aggRate, setAggRate] = useState(
    initialSlab ? String(initialSlab.sellingRatePerSqft ?? 220) : "220"
  );
  const [extraSaleLines, setExtraSaleLines] = useState<AdditionalSlabSaleLineInput[]>([]);

  const dimSelections = Object.entries(selectedMap)
    .map(([slabId, entry]) => {
      const slab = inStockSlabs.find((s) => s.slabId === slabId);
      if (!slab) return null;
      const sqft = Math.min(slab.availableSqft, Math.max(0, Number(entry.sqft) || 0));
      const rate = Math.max(0, Number(entry.rate) || 0);
      return { slab, sqft, rate, amount: sqft * rate, cogs: sqft * (slab.costPerSqft ?? 0) };
    })
    .filter((x): x is NonNullable<typeof x> => x !== null && x.sqft > 0.001);

  const aggPreview = computeMultiLineSalePreview({
    primarySlabId: aggSlabId,
    primarySqft: aggSqft,
    primaryRate: aggRate,
    extraLines: extraSaleLines,
    inStockSlabs,
  });
  const aggSlab = aggPreview.line1.slab;

  const totalSqftSold =
    slabSaleMode === "AGGREGATE"
      ? aggPreview.totalSqft
      : dimSelections.reduce((s, d) => s + d.sqft, 0);
  const totalSaleAmount =
    slabSaleMode === "AGGREGATE"
      ? aggPreview.totalAmount
      : dimSelections.reduce((s, d) => s + d.amount, 0);
  const totalCogs =
    slabSaleMode === "AGGREGATE"
      ? aggPreview.totalCogs
      : dimSelections.reduce((s, d) => s + d.cogs, 0);

  const slabOptions: SearchableDropdownOption[] = getSelectableSlabsForSaleLine(
    inStockSlabs,
    aggSlabId,
    collectOtherSelectedSlabIds(aggSlabId, extraSaleLines, "line_1")
  ).map((s) => ({
    value: s.slabId,
    label: `${s.slabId} (${s.stoneColor} · Blk #${s.blockNumber})`,
    secondary: `${formatNumber(s.availableSqft, 1)} sqft avail`,
  }));

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    if (!customerName.trim()) {
      setError("Select or enter a Customer.");
      return;
    }
    if (totalSqftSold <= 0.001 || totalSaleAmount <= 0) {
      setError("Select slabs and enter a positive sold sqft and rate.");
      return;
    }
    const paid =
      paymentMode === "Cash"
        ? totalSaleAmount
        : paymentMode === "Partial"
          ? Math.min(totalSaleAmount, Math.max(0, Number(partialPaid) || 0))
          : 0;

    if (slabSaleMode === "AGGREGATE") {
      const validation = validateAndBuildMultiLineSale({
        primarySlabId: aggSlabId,
        primarySqft: aggSqft,
        primaryRate: aggRate,
        extraLines: extraSaleLines,
        inStockSlabs,
      });
      if (!validation.ok) {
        setError(validation.error);
        return;
      }
      const firstSlab = validation.selectedSlabs[0]!;
      const isMultiLine = validation.allocations.length > 1;
      const uniqueColors = Array.from(new Set(validation.selectedSlabs.map((s) => s.stoneColor)));
      const uniqueBlocks = Array.from(new Set(validation.selectedSlabs.map((s) => s.blockNumber)));
      const aggPaid =
        paymentMode === "Cash"
          ? validation.totalAmount
          : paymentMode === "Partial"
            ? Math.min(validation.totalAmount, Math.max(0, Number(partialPaid) || 0))
            : 0;
      recordTransaction({
        type: "SALE",
        saleCategory: "SLAB_SALE",
        partyName: customerName.trim(),
        description: isMultiLine
          ? `Aggregate Slab Sale (${validation.allocations.length} lots · ${formatNumber(validation.totalSqft, 1)} sqft)`
          : `Aggregate Slab Sale (${firstSlab.slabId} · ${formatNumber(validation.totalSqft, 1)} sqft @ Rs. ${validation.allocations[0]!.ratePerSqft})`,
        amount: validation.totalAmount,
        paidAmount: aggPaid,
        paymentMethod: paymentMode === "Credit" ? "Credit" : "Cash",
        cashAccountId,
        stoneColor: uniqueColors.length === 1 ? uniqueColors[0]! : firstSlab.stoneColor,
        blockNumber: uniqueBlocks.length === 1 ? uniqueBlocks[0]! : firstSlab.blockNumber,
        slabId: firstSlab.slabId,
        slabAllocations: validation.allocations,
        squareFeet: validation.totalSqft,
        ratePerSqft: validation.weightedRatePerSqft,
        notes: notes.trim() || null,
      });
    } else {
      recordTransaction({
        type: "SALE",
        saleCategory: "SLAB_SALE",
        partyName: customerName.trim(),
        description: `Finished Slab Sale (${dimSelections.length} lot(s) · ${formatNumber(totalSqftSold, 1)} sqft)`,
        amount: totalSaleAmount,
        paidAmount: paid,
        paymentMethod: paymentMode === "Credit" ? "Credit" : "Cash",
        cashAccountId,
        stoneColor: dimSelections[0]?.slab.stoneColor ?? null,
        blockNumber: dimSelections[0]?.slab.blockNumber ?? null,
        slabId: dimSelections[0]?.slab.slabId ?? null,
        slabAllocations: dimSelections.map((d) => ({
          slabId: d.slab.slabId,
          sqft: d.sqft,
          ratePerSqft: d.rate,
        })),
        squareFeet: totalSqftSold,
        ratePerSqft: totalSqftSold > 0 ? totalSaleAmount / totalSqftSold : 0,
        notes: notes.trim() || null,
      });
    }
    onClose();
  };

  return (
    <div style={MODAL_BACKDROP_STYLE}>
      <ModalCard width="640px">
        <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", gap: "10px", marginBottom: "12px", flexWrap: "wrap" }}>
          <div style={{ display: "flex", alignItems: "center", gap: "8px" }}>
            <ShoppingBag size={18} style={{ color: "var(--gold-primary)" }} />
            <h3 style={{ margin: 0 }}>Record Finished Slab Sale</h3>
          </div>
          <div style={{ display: "inline-flex", gap: "6px" }}>
            <button
              type="button"
              className={slabSaleMode === "DIMENSION" ? "btn btn-primary" : "btn"}
              style={{ padding: "5px 10px", fontSize: "11.5px" }}
              onClick={() => setSlabSaleMode("DIMENSION")}
            >
              Existing (Multi-Lot)
            </button>
            <button
              type="button"
              className={slabSaleMode === "AGGREGATE" ? "btn btn-primary" : "btn"}
              style={{ padding: "5px 10px", fontSize: "11.5px" }}
              onClick={() => setSlabSaleMode("AGGREGATE")}
            >
              Aggregate Sqft Mode
            </button>
          </div>
        </div>

        <form onSubmit={handleSubmit} style={{ display: "flex", flexDirection: "column", gap: "12px" }}>
          <SearchableSelect
            label="Customer"
            options={customerOptions}
            value={customerName}
            onChange={setCustomerName}
            placeholder="Search customer..."
            customLabel="Use new customer"
            required
          />

          {slabSaleMode === "AGGREGATE" ? (
            <>
              <SearchableSelect
                label="Finished Stock Lot"
                options={slabOptions}
                value={aggSlabId}
                onChange={(id) => {
                  setAggSlabId(id);
                  const found = inStockSlabs.find((s) => s.slabId === id);
                  if (found) {
                    setAggRate(String(found.sellingRatePerSqft ?? 220));
                  }
                }}
                placeholder="Search finished stock..."
                allowCustom={false}
                required
              />
              <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: "10px" }}>
                <div>
                  <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>
                    Total Sqft Sold {aggSlab ? `(Max ${formatNumber(aggSlab.availableSqft, 1)})` : ""}
                  </label>
                  <input
                    type="number"
                    step="0.01"
                    min="0.01"
                    max={aggSlab?.availableSqft}
                    className="erp-input"
                    value={aggSqft}
                    onChange={(e) => setAggSqft(e.target.value)}
                    style={{ width: "100%" }}
                    required
                  />
                </div>
                <div>
                  <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Rate per Sqft (PKR)</label>
                  <input
                    type="number"
                    min="1"
                    className="erp-input"
                    value={aggRate}
                    onChange={(e) => setAggRate(e.target.value)}
                    style={{ width: "100%" }}
                    required
                  />
                </div>
              </div>
              {aggPreview.line1.exceedsAvailable && aggSlab && (
                <div style={{ color: "#e74c3c", fontSize: "11.5px", fontWeight: 600 }}>
                  Entered sqft exceeds available stock ({formatNumber(aggSlab.availableSqft, 1)} sqft) for {aggSlab.slabId}.
                </div>
              )}

              {extraSaleLines.map((line, idx) => {
                const lineEval = aggPreview.extraLines[idx]!;
                const lineOptions: SearchableDropdownOption[] = getSelectableSlabsForSaleLine(
                  inStockSlabs,
                  line.slabId,
                  collectOtherSelectedSlabIds(aggSlabId, extraSaleLines, line.id)
                ).map((s) => ({
                  value: s.slabId,
                  label: `${s.slabId} (${s.stoneColor} · Blk #${s.blockNumber})`,
                  secondary: `${formatNumber(s.availableSqft, 1)} sqft avail`,
                }));
                return (
                  <div
                    key={line.id}
                    data-testid={`modal_extra_sale_line_${idx}`}
                    style={{
                      border: "1px solid var(--border-subtle, #333)",
                      borderRadius: "8px",
                      padding: "10px 12px",
                      display: "flex",
                      flexDirection: "column",
                      gap: "8px",
                    }}
                  >
                    <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", gap: "8px", flexWrap: "wrap" }}>
                      <div style={{ fontSize: "12px", fontWeight: 600 }}>
                        Line #{idx + 2}
                        {lineEval.slab ? (
                          <span style={{ color: "var(--text-secondary)", fontWeight: 400, marginLeft: "8px" }}>
                            Avail: <strong className="mono">{formatNumber(lineEval.slab.availableSqft, 1)} sqft</strong>
                          </span>
                        ) : (
                          <span style={{ color: "var(--text-muted)", fontWeight: 400, marginLeft: "8px" }}>
                            Select finished stock lot
                          </span>
                        )}
                      </div>
                      <button
                        type="button"
                        className="btn"
                        data-testid={`modal_remove_sale_line_${idx}`}
                        style={{ padding: "3px 8px", fontSize: "11px", color: "#e74c3c", display: "inline-flex", alignItems: "center", gap: "4px" }}
                        onClick={() =>
                          setExtraSaleLines((prev) => prev.filter((item) => item.id !== line.id))
                        }
                      >
                        <Trash2 size={12} /> Remove Line
                      </button>
                    </div>

                    <SearchableSelect
                      label="Finished Stock Lot"
                      options={lineOptions}
                      value={line.slabId}
                      onChange={(id) => {
                        const found = inStockSlabs.find((s) => s.slabId === id);
                        setExtraSaleLines((prev) =>
                          prev.map((item) =>
                            item.id === line.id
                              ? {
                                  ...item,
                                  slabId: id,
                                  rate: found ? String(found.sellingRatePerSqft ?? 220) : item.rate,
                                }
                              : item
                          )
                        );
                      }}
                      placeholder="Search finished stock..."
                      allowCustom={false}
                      testId={`modal_sale_line_stock_${idx}`}
                      required
                    />

                    <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr 1fr", gap: "8px", alignItems: "end" }}>
                      <div>
                        <label style={{ fontSize: "11.5px", display: "block", marginBottom: "4px" }}>
                          Sale Sqft {lineEval.slab ? `(Max ${formatNumber(lineEval.slab.availableSqft, 1)})` : ""}
                        </label>
                        <input
                          type="number"
                          step="0.01"
                          min="0.01"
                          max={lineEval.slab?.availableSqft}
                          className="erp-input"
                          data-testid={`modal_sale_line_sqft_${idx}`}
                          value={line.sqft}
                          onChange={(e) =>
                            setExtraSaleLines((prev) =>
                              prev.map((item) =>
                                item.id === line.id ? { ...item, sqft: e.target.value } : item
                              )
                            )
                          }
                          style={{ width: "100%" }}
                          required
                        />
                      </div>
                      <div>
                        <label style={{ fontSize: "11.5px", display: "block", marginBottom: "4px" }}>Rate per Sqft (PKR)</label>
                        <input
                          type="number"
                          min="1"
                          className="erp-input"
                          data-testid={`modal_sale_line_rate_${idx}`}
                          value={line.rate}
                          onChange={(e) =>
                            setExtraSaleLines((prev) =>
                              prev.map((item) =>
                                item.id === line.id ? { ...item, rate: e.target.value } : item
                              )
                            )
                          }
                          style={{ width: "100%" }}
                          required
                        />
                      </div>
                      <div
                        style={{
                          padding: "8px 10px",
                          borderRadius: "8px",
                          border: "1px solid var(--border-subtle, #333)",
                          fontSize: "11.5px",
                          display: "flex",
                          flexDirection: "column",
                          gap: "2px",
                        }}
                      >
                        <span style={{ color: "var(--text-secondary)" }}>Line Amount</span>
                        <strong className="mono" style={{ color: "var(--gold-primary)" }}>
                          {formatPkr(lineEval.amount)}
                        </strong>
                      </div>
                    </div>

                    {lineEval.exceedsAvailable && lineEval.slab && (
                      <div style={{ color: "#e74c3c", fontSize: "11.5px", fontWeight: 600 }}>
                        Entered sqft exceeds available stock ({formatNumber(lineEval.slab.availableSqft, 1)} sqft) for {lineEval.slab.slabId}.
                      </div>
                    )}
                  </div>
                );
              })}

              <div style={{ display: "flex", justifyContent: "flex-start" }}>
                <button
                  type="button"
                  className="btn"
                  data-testid="modal_add_sale_line_btn"
                  style={{ fontSize: "12px", padding: "6px 12px", display: "inline-flex", alignItems: "center", gap: "6px" }}
                  onClick={() => {
                    if (!hasUnselectedStockLot(inStockSlabs, aggSlabId, extraSaleLines)) {
                      setError("All available finished stock lots are already selected.");
                      return;
                    }
                    setError(null);
                    setExtraSaleLines((prev) => [
                      ...prev,
                      {
                        id: `line_${Date.now()}_${Math.random().toString(36).slice(2, 6)}`,
                        slabId: "",
                        sqft: "",
                        rate: "220",
                      },
                    ]);
                  }}
                >
                  <Plus size={14} /> + Add Line
                </button>
              </div>
            </>
          ) : (
            <div style={{ display: "flex", flexDirection: "column", gap: "8px", maxHeight: "220px", overflowY: "auto" }}>
              {inStockSlabs.length === 0 ? (
                <div style={{ fontSize: "12px", color: "var(--text-muted)" }}>No finished slabs currently in stock.</div>
              ) : (
                inStockSlabs.map((slab) => {
                  const sel = selectedMap[slab.slabId];
                  const isChecked = Boolean(sel);
                  return (
                    <div
                      key={slab.slabId}
                      style={{
                        border: `1px solid ${isChecked ? "var(--gold-primary)" : "var(--border-subtle, #333)"}`,
                        borderRadius: "8px",
                        padding: "8px 10px",
                        display: "grid",
                        gridTemplateColumns: "auto 1.5fr 1fr 1fr",
                        gap: "8px",
                        alignItems: "center",
                      }}
                    >
                      <input
                        type="checkbox"
                        checked={isChecked}
                        onChange={(e) => {
                          if (e.target.checked) {
                            setSelectedMap((prev) => ({
                              ...prev,
                              [slab.slabId]: {
                                sqft: String(slab.availableSqft),
                                rate: String(slab.sellingRatePerSqft ?? 220),
                              },
                            }));
                          } else {
                            setSelectedMap((prev) => {
                              const copy = { ...prev };
                              delete copy[slab.slabId];
                              return copy;
                            });
                          }
                        }}
                      />
                      <div style={{ fontSize: "12px" }}>
                        <div className="mono" style={{ fontWeight: 700 }}>{slab.slabId}</div>
                        <div style={{ fontSize: "11px", color: "var(--text-secondary)" }}>
                          {slab.stoneColor} · Avail {formatNumber(slab.availableSqft, 1)} sqft
                        </div>
                      </div>
                      <div>
                        <input
                          type="number"
                          step="0.01"
                          min="0"
                          max={slab.availableSqft}
                          disabled={!isChecked}
                          className="erp-input"
                          placeholder="Sqft"
                          value={sel?.sqft ?? ""}
                          onChange={(e) =>
                            setSelectedMap((prev) => ({
                              ...prev,
                              [slab.slabId]: { sqft: e.target.value, rate: sel?.rate ?? "220" },
                            }))
                          }
                          style={{ width: "100%" }}
                        />
                      </div>
                      <div>
                        <input
                          type="number"
                          min="0"
                          disabled={!isChecked}
                          className="erp-input"
                          placeholder="Rate/sqft"
                          value={sel?.rate ?? ""}
                          onChange={(e) =>
                            setSelectedMap((prev) => ({
                              ...prev,
                              [slab.slabId]: { sqft: sel?.sqft ?? String(slab.availableSqft), rate: e.target.value },
                            }))
                          }
                          style={{ width: "100%" }}
                        />
                      </div>
                    </div>
                  );
                })
              )}
            </div>
          )}

          <div style={{ display: "grid", gridTemplateColumns: paymentMode === "Partial" ? "1fr 1fr 1fr" : "1fr 1fr", gap: "10px" }}>
            <div>
              <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Payment Mode</label>
              <select
                className="erp-select"
                value={paymentMode}
                onChange={(e) => setPaymentMode(e.target.value as "Cash" | "Credit" | "Partial")}
                style={{ width: "100%" }}
              >
                <option value="Cash">Cash / Bank Receipt</option>
                <option value="Credit">Credit (Customer Receivable)</option>
                <option value="Partial">Partial Payment</option>
              </select>
            </div>
            {paymentMode === "Partial" && (
              <div>
                <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Paid Now (PKR)</label>
                <input
                  type="number"
                  min="0"
                  max={totalSaleAmount}
                  className="erp-input"
                  value={partialPaid}
                  onChange={(e) => setPartialPaid(e.target.value)}
                  style={{ width: "100%" }}
                />
              </div>
            )}
            <div>
              <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Cash / Bank Account</label>
              <select
                className="erp-select"
                value={cashAccountId}
                onChange={(e) => setCashAccountId(e.target.value)}
                disabled={paymentMode === "Credit"}
                style={{ width: "100%" }}
              >
                {cashAccounts.map((acc) => (
                  <option key={acc.id} value={acc.id}>{acc.name}</option>
                ))}
              </select>
            </div>
          </div>

          <div>
            <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Notes (optional)</label>
            <input type="text" className="erp-input" value={notes} onChange={(e) => setNotes(e.target.value)} style={{ width: "100%" }} />
          </div>

          <div
            style={{
              padding: "10px 12px",
              borderRadius: "8px",
              border: "1px solid var(--border-subtle, #333)",
              fontSize: "12px",
              display: "flex",
              justifyContent: "space-between",
              flexWrap: "wrap",
              gap: "8px",
            }}
          >
            <span>Sold: <strong className="mono">{formatNumber(totalSqftSold, 1)} sqft</strong></span>
            <span>COGS: <strong className="mono">{formatPkr(totalCogs)}</strong></span>
            <span>Sale Total: <strong className="mono" style={{ color: "var(--gold-primary)" }}>{formatPkr(totalSaleAmount)}</strong></span>
          </div>

          {error && <div style={{ color: "#e74c3c", fontSize: "12px", fontWeight: 600 }}>{error}</div>}

          <div style={{ display: "flex", justifyContent: "flex-end", gap: "10px", marginTop: "6px" }}>
            <button type="button" className="btn" onClick={onClose}>Cancel</button>
            <button type="submit" className="btn btn-primary">Confirm Slab Sale & Post Ledger</button>
          </div>
        </form>
      </ModalCard>
    </div>
  );
}

// ============================================================================
// 5. Adjust Slab Stock Modal
// ============================================================================

export function AdjustSlabStockModal({
  slab,
  onClose,
}: {
  readonly slab: ErpFinishedSlab;
  readonly onClose: () => void;
}) {
  const { adjustSlabInventory } = useErpData();
  const [newAvailSqft, setNewAvailSqft] = useState(slab.availableSqft.toFixed(2));
  const [reason, setReason] = useState("");
  const [error, setError] = useState<string | null>(null);

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    const num = Number(newAvailSqft);
    if (!Number.isFinite(num) || num < 0) {
      setError("Enter a valid non-negative sqft value.");
      return;
    }
    adjustSlabInventory(slab.slabId, num, reason.trim() || "Physical stock audit");
    onClose();
  };

  return (
    <div style={MODAL_BACKDROP_STYLE}>
      <ModalCard width="460px">
        <div style={{ display: "flex", alignItems: "center", gap: "8px", marginBottom: "10px" }}>
          <SlidersHorizontal size={18} style={{ color: "var(--gold-primary)" }} />
          <h3 style={{ margin: 0 }}>Adjust Slab Stock · {slab.slabId}</h3>
        </div>
        <p style={{ fontSize: "12px", color: "var(--text-secondary)", marginTop: 0 }}>
          Block #{slab.blockNumber} · {slab.stoneColor} · Current Available:{" "}
          <strong className="mono">{formatNumber(slab.availableSqft, 1)} sqft</strong>
        </p>
        <form onSubmit={handleSubmit} style={{ display: "flex", flexDirection: "column", gap: "12px" }}>
          <div>
            <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>New Available Sqft *</label>
            <input
              type="number"
              step="0.01"
              min="0"
              className="erp-input"
              value={newAvailSqft}
              onChange={(e) => setNewAvailSqft(e.target.value)}
              style={{ width: "100%" }}
              required
            />
          </div>
          <div>
            <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Audit Reason *</label>
            <input
              type="text"
              className="erp-input"
              placeholder="e.g. Breakage during handling"
              value={reason}
              onChange={(e) => setReason(e.target.value)}
              style={{ width: "100%" }}
              required
            />
          </div>
          {error && <div style={{ color: "#e74c3c", fontSize: "12px" }}>{error}</div>}
          <div style={{ display: "flex", justifyContent: "flex-end", gap: "10px", marginTop: "6px" }}>
            <button type="button" className="btn" onClick={onClose}>Cancel</button>
            <button type="submit" className="btn btn-primary">Save Stock Adjustment</button>
          </div>
        </form>
      </ModalCard>
    </div>
  );
}
