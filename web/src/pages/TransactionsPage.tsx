import { Fragment, useState } from "react";
import { Plus, Trash2 } from "lucide-react";
import { DataStateGuard, ModuleToolbar } from "../components/DataStateGuard";
import { SearchableSelect, type SearchableDropdownOption } from "../components/SearchableSelect";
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
import { printTransactionInvoice } from "../utils/erpPrint";
import type { ErpRouteId } from "../types/erp";

interface TransactionsPageProps {
  readonly onNavigate: (route: ErpRouteId) => void;
}

const ALL_ANDROID_VOUCHER_TYPES: ReadonlyArray<{ readonly value: string; readonly label: string }> = [
  { value: "PURCHASE", label: "PURCHASE — Raw Block Quarry Purchase" },
  { value: "SALE", label: "SALE — Finished Slab Sale" },
  { value: "RAW_BLOCK_SALE", label: "RAW_BLOCK_SALE — Direct Raw Block Sale" },
  { value: "CUSTOMER_PAYMENT", label: "CUSTOMER_PAYMENT — Customer Receipt" },
  { value: "SUPPLIER_PAYMENT", label: "SUPPLIER_PAYMENT — Supplier / Cutter Settlement" },
  { value: "CASH_RECEIVED", label: "CASH_RECEIVED — Direct Cash Receipt" },
  { value: "CASH_EXPENSE", label: "CASH_EXPENSE — Operating Cash Expense" },
  { value: "FREIGHT", label: "FREIGHT — Quarry / Yard Freight" },
  { value: "CUTTING_CHARGES", label: "CUTTING_CHARGES — Gangsaw Cutting Bill" },
  { value: "STOCK_ADJUSTMENT", label: "STOCK_ADJUSTMENT — Inventory Audit Adjustment" },
  { value: "OWNER_INVESTMENT", label: "OWNER_INVESTMENT — Owner Capital Injection" },
  { value: "OWNER_WITHDRAWAL", label: "OWNER_WITHDRAWAL — Owner Drawings" },
  { value: "OTHER_INCOME", label: "OTHER_INCOME — Miscellaneous Income" },
  { value: "OTHER_EXPENSE", label: "OTHER_EXPENSE — Miscellaneous Expense" },
  { value: "CASH_TRANSFER", label: "CASH_TRANSFER — Inter-Account Cash Transfer" },
];

export function TransactionsPage({ onNavigate }: TransactionsPageProps) {
  const { recordTransaction, reverseTransaction, slabSaleMode, setSlabSaleMode } = useErpData();
  const [search, setSearch] = useState("");
  const [typeFilter, setTypeFilter] = useState("ALL");
  const [showReversed, setShowReversed] = useState(false);
  const [expandedTxnId, setExpandedTxnId] = useState<string | null>(null);
  const [showModal, setShowModal] = useState(false);

  // Shared Voucher Form State
  const [formType, setFormType] = useState("PURCHASE");
  const [formParty, setFormParty] = useState("");
  const [paymentTargetKind, setPaymentTargetKind] = useState<"SUPPLIER" | "CUTTER">("SUPPLIER");
  const [formDescription, setFormDescription] = useState("");
  const [formAmount, setFormAmount] = useState("50000");
  const [formPaid, setFormPaid] = useState("50000");
  const [formCashAccountId, setFormCashAccountId] = useState("");
  const [formTargetCashAccountId, setFormTargetCashAccountId] = useState("");
  const [formNotes, setFormNotes] = useState("");
  const [formError, setFormError] = useState<string | null>(null);

  // Purchase Specific State
  const [formBlock, setFormBlock] = useState("");
  const [formStoneColor, setFormStoneColor] = useState("Ziarat White");
  const [formVehicle, setFormVehicle] = useState("");
  const [formWeightTons, setFormWeightTons] = useState("15");
  const [formPendingRate, setFormPendingRate] = useState(false);
  const [formRatePerTon, setFormRatePerTon] = useState("10000");
  const [formFreightAmount, setFormFreightAmount] = useState("0");
  const [formStonePaymentMode, setFormStonePaymentMode] = useState<"Credit" | "Cash" | "Partial">("Credit");
  const [formStonePaid, setFormStonePaid] = useState("0");
  const [formFreightCashAccountId, setFormFreightCashAccountId] = useState("");

  // Slab Sale State (Dimension Multi-Lot vs Aggregate)
  const [selectedSlabsMap, setSelectedSlabsMap] = useState<Record<string, { sqft: string; rate: string }>>({});
  const [aggSlabId, setAggSlabId] = useState("");
  const [aggSqft, setAggSqft] = useState("100");
  const [aggRate, setAggRate] = useState("220");
  const [extraSaleLines, setExtraSaleLines] = useState<AdditionalSlabSaleLineInput[]>([]);
  const [salePaymentMode, setSalePaymentMode] = useState<"Cash" | "Credit" | "Partial">("Cash");

  // Raw Block Sale State
  const [saleRawBlockNumber, setSaleRawBlockNumber] = useState("");

  return (
    <DataStateGuard route="transactions" moduleLabel="Transactions" onNavigate={onNavigate}>
      {({ snapshot, showFinancials }) => {
        const types = Array.from(new Set(snapshot.transactions.map((t) => t.type))).sort();
        const cashAccounts = getCashBankAccounts(snapshot);
        const supplierOptions = getSupplierDropdownOptions(snapshot);
        const customerOptions = getCustomerDropdownOptions(snapshot);
        const cutterOptions = getCutterDropdownOptions(snapshot);
        const rawBlocksForSale = snapshot.rawBlocks.filter(
          (b) => b.cuttingStatus === "RAW" && b.purchaseStatus !== "REVERSED"
        );
        const inStockSlabs = snapshot.finishedSlabs.filter(
          (s) => s.availableSqft > 0.01 && s.status !== "SOLD_OUT" && s.status !== "REVERSED"
        );
        const colorOptions: SearchableDropdownOption[] = snapshot.stoneColors
          .filter((c) => c.isActive)
          .map((c) => ({ value: c.name, label: c.name, secondary: c.hexCode }));

        const defaultCashAccId = cashAccounts[0]?.id ?? "acc_cash_muhammad";
        const effectiveCashAccId =
          formCashAccountId && cashAccounts.some((a) => a.id === formCashAccountId)
            ? formCashAccountId
            : defaultCashAccId;
        const effectiveTargetCashAccId =
          formTargetCashAccountId && cashAccounts.some((a) => a.id === formTargetCashAccountId)
            ? formTargetCashAccountId
            : cashAccounts.find((a) => a.id !== effectiveCashAccId)?.id ?? defaultCashAccId;
        const effectiveFreightCashAccId =
          formFreightCashAccountId && cashAccounts.some((a) => a.id === formFreightCashAccountId)
            ? formFreightCashAccountId
            : defaultCashAccId;

        const resetFormForType = (nextType: string) => {
          setFormType(nextType);
          setFormError(null);
          if (nextType === "PURCHASE") {
            setFormParty(supplierOptions[0]?.value ?? "");
            setFormDescription("Raw block quarry purchase");
            setFormBlock(`ZW-${Math.floor(200 + Math.random() * 790)}`);
            setFormStoneColor(snapshot.stoneColors.find((c) => c.isActive)?.name ?? "Ziarat White");
          } else if (nextType === "SALE") {
            setFormParty(customerOptions[0]?.value ?? "");
            setFormDescription("Finished slab sale");
            setExtraSaleLines([]);
            const firstSlab = inStockSlabs[0];
            if (firstSlab) {
              setAggSlabId(firstSlab.slabId);
              setAggSqft(String(firstSlab.availableSqft));
              setAggRate(String(firstSlab.sellingRatePerSqft ?? 220));
            }
          } else if (nextType === "RAW_BLOCK_SALE") {
            setFormParty(customerOptions[0]?.value ?? "");
            setFormDescription("Direct raw block sale");
            setSaleRawBlockNumber(rawBlocksForSale[0]?.blockNumber ?? "");
            setFormAmount("350000");
            setFormPaid("350000");
          } else if (nextType === "CUSTOMER_PAYMENT") {
            setFormParty(customerOptions[0]?.value ?? "");
            setFormDescription("Customer payment receipt");
          } else if (nextType === "SUPPLIER_PAYMENT") {
            setPaymentTargetKind("SUPPLIER");
            setFormParty(supplierOptions[0]?.value ?? "");
            setFormDescription("Supplier balance payment");
          } else if (nextType === "CUTTING_CHARGES") {
            setFormParty(cutterOptions[0]?.value ?? "");
            setFormDescription("Cutting charges bill");
          } else {
            setFormParty("");
            setFormDescription(nextType.replace(/_/g, " "));
          }
        };

        // Purchase live preview math
        const wVal = Math.max(0, Number(formWeightTons) || 0);
        const rVal = formPendingRate ? 0 : Math.max(0, Number(formRatePerTon) || 0);
        const frtVal = Math.max(0, Number(formFreightAmount) || 0);
        const computedStoneAmt = wVal * rVal;
        const computedLandedCost = computedStoneAmt + frtVal;
        const computedStonePaid = formPendingRate
          ? 0
          : formStonePaymentMode === "Cash"
            ? computedStoneAmt
            : formStonePaymentMode === "Partial"
              ? Math.min(computedStoneAmt, Math.max(0, Number(formStonePaid) || 0))
              : 0;
        const computedSupplierPayable = Math.max(0, computedStoneAmt - computedStonePaid);

        // Slab Sale live preview math
        const dimSelections = Object.entries(selectedSlabsMap)
          .map(([slabId, entry]) => {
            const slab = inStockSlabs.find((s) => s.slabId === slabId);
            if (!slab) return null;
            const sqft = Math.min(slab.availableSqft, Math.max(0, Number(entry.sqft) || 0));
            const rate = Math.max(0, Number(entry.rate) || 0);
            return { slab, sqft, rate, amount: sqft * rate };
          })
          .filter((x): x is NonNullable<typeof x> => x !== null && x.sqft > 0.001);

        const aggPreview = computeMultiLineSalePreview({
          primarySlabId: aggSlabId,
          primarySqft: aggSqft,
          primaryRate: aggRate,
          extraLines: extraSaleLines,
          inStockSlabs,
        });
        const activeAggSlab = aggPreview.line1.slab;
        const totalSlabSaleSqft =
          slabSaleMode === "AGGREGATE"
            ? aggPreview.totalSqft
            : dimSelections.reduce((s, d) => s + d.sqft, 0);
        const totalSlabSaleAmt =
          slabSaleMode === "AGGREGATE"
            ? aggPreview.totalAmount
            : dimSelections.reduce((s, d) => s + d.amount, 0);

        const handleCreateVoucher = (e: React.FormEvent) => {
          e.preventDefault();
          setFormError(null);

          if (formType === "PURCHASE") {
            if (!formParty.trim()) {
              setFormError("Select or enter a Supplier from the dropdown.");
              return;
            }
            if (!formBlock.trim()) {
              setFormError("Enter a Block #.");
              return;
            }
            if (wVal <= 0 || (!formPendingRate && rVal <= 0)) {
              setFormError("Enter positive Weight (Tons) and Rate per Ton (or check Pending Rate).");
              return;
            }
            recordTransaction({
              type: "PURCHASE",
              partyName: formParty.trim(),
              description: formDescription.trim() || `Raw block purchase #${formBlock.trim()}`,
              amount: computedLandedCost,
              paidAmount: formPendingRate ? frtVal : computedStonePaid + frtVal,
              paymentMethod: formPendingRate || formStonePaymentMode === "Credit" ? "Credit" : "Cash",
              cashAccountId:
                computedStonePaid <= 0.01 && frtVal > 0.01
                  ? effectiveFreightCashAccId
                  : effectiveCashAccId,
              targetCashAccountId: frtVal > 0.01 ? effectiveFreightCashAccId : null,
              stoneColor: formStoneColor.trim() || "Ziarat White",
              blockNumber: formBlock.trim(),
              vehicleNumber: formVehicle.trim() || null,
              weightTons: wVal,
              ratePerTon: formPendingRate ? 0 : rVal,
              freightAmount: frtVal,
              notes: formNotes.trim() || null,
              purchaseStatus: formPendingRate ? "PENDING_RATE" : "FINALIZED",
            });
          } else if (formType === "SALE") {
            if (!formParty.trim()) {
              setFormError("Select or enter a Customer from the dropdown.");
              return;
            }
            if (totalSlabSaleAmt <= 0) {
              setFormError("Select finished slabs and enter a positive sqft and selling rate.");
              return;
            }
            const paid =
              salePaymentMode === "Cash"
                ? totalSlabSaleAmt
                : salePaymentMode === "Partial"
                  ? Math.min(totalSlabSaleAmt, Math.max(0, Number(formPaid) || 0))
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
                setFormError(validation.error);
                return;
              }
              const firstSlab = validation.selectedSlabs[0]!;
              const isMultiLine = validation.allocations.length > 1;
              const uniqueColors = Array.from(new Set(validation.selectedSlabs.map((s) => s.stoneColor)));
              const uniqueBlocks = Array.from(new Set(validation.selectedSlabs.map((s) => s.blockNumber)));
              const aggPaid =
                salePaymentMode === "Cash"
                  ? validation.totalAmount
                  : salePaymentMode === "Partial"
                    ? Math.min(validation.totalAmount, Math.max(0, Number(formPaid) || 0))
                    : 0;
              recordTransaction({
                type: "SALE",
                saleCategory: "SLAB_SALE",
                partyName: formParty.trim(),
                description:
                  formDescription.trim() ||
                  (isMultiLine
                    ? `Slab Sale (${validation.allocations.length} lots · ${formatNumber(validation.totalSqft, 1)} sqft)`
                    : `Slab Sale (${firstSlab.slabId})`),
                amount: validation.totalAmount,
                paidAmount: aggPaid,
                paymentMethod: salePaymentMode === "Credit" ? "Credit" : "Cash",
                cashAccountId: effectiveCashAccId,
                stoneColor: uniqueColors.length === 1 ? uniqueColors[0]! : firstSlab.stoneColor,
                blockNumber: uniqueBlocks.length === 1 ? uniqueBlocks[0]! : firstSlab.blockNumber,
                slabId: firstSlab.slabId,
                slabAllocations: validation.allocations,
                squareFeet: validation.totalSqft,
                ratePerSqft: validation.weightedRatePerSqft,
                notes: formNotes.trim() || null,
              });
              setExtraSaleLines([]);
            } else {
              const totalSqft = dimSelections.reduce((s, d) => s + d.sqft, 0);
              recordTransaction({
                type: "SALE",
                saleCategory: "SLAB_SALE",
                partyName: formParty.trim(),
                description: formDescription.trim() || `Slab Sale (${dimSelections.length} lot(s))`,
                amount: totalSlabSaleAmt,
                paidAmount: paid,
                paymentMethod: salePaymentMode === "Credit" ? "Credit" : "Cash",
                cashAccountId: effectiveCashAccId,
                stoneColor: dimSelections[0]?.slab.stoneColor ?? null,
                blockNumber: dimSelections[0]?.slab.blockNumber ?? null,
                slabId: dimSelections[0]?.slab.slabId ?? null,
                slabAllocations: dimSelections.map((d) => ({
                  slabId: d.slab.slabId,
                  sqft: d.sqft,
                  ratePerSqft: d.rate,
                })),
                squareFeet: totalSqft,
                ratePerSqft: totalSqft > 0 ? totalSlabSaleAmt / totalSqft : 0,
                notes: formNotes.trim() || null,
              });
            }
          } else if (formType === "RAW_BLOCK_SALE") {
            const amt = Math.max(0, Number(formAmount) || 0);
            if (!formParty.trim() || !saleRawBlockNumber.trim() || amt <= 0) {
              setFormError("Select Customer, Raw Block, and enter positive Sale Amount.");
              return;
            }
            const paid =
              salePaymentMode === "Cash"
                ? amt
                : salePaymentMode === "Partial"
                  ? Math.min(amt, Math.max(0, Number(formPaid) || 0))
                  : 0;
            const blk = rawBlocksForSale.find((b) => b.blockNumber === saleRawBlockNumber.trim());
            recordTransaction({
              type: "SALE",
              saleCategory: "RAW_BLOCK_SALE",
              partyName: formParty.trim(),
              description: formDescription.trim() || `Raw Block Sale #${saleRawBlockNumber.trim()}`,
              amount: amt,
              paidAmount: paid,
              paymentMethod: salePaymentMode === "Credit" ? "Credit" : "Cash",
              cashAccountId: effectiveCashAccId,
              blockNumber: saleRawBlockNumber.trim(),
              stoneColor: blk?.stoneColor ?? null,
              notes: formNotes.trim() || null,
            });
          } else if (formType === "CASH_TRANSFER") {
            const amt = Math.max(0, Number(formAmount) || 0);
            if (amt <= 0 || effectiveCashAccId === effectiveTargetCashAccId) {
              setFormError("Enter positive amount and choose two distinct Cash/Bank accounts.");
              return;
            }
            recordTransaction({
              type: "CASH_TRANSFER",
              partyName: null,
              description: formDescription.trim() || "Inter-account cash transfer",
              amount: amt,
              paidAmount: amt,
              paymentMethod: "Cash",
              cashAccountId: effectiveCashAccId,
              targetCashAccountId: effectiveTargetCashAccId,
              notes: formNotes.trim() || null,
            });
          } else {
            const amt = Math.max(0, Number(formAmount) || 0);
            if (amt <= 0) {
              setFormError("Amount must be greater than zero.");
              return;
            }
            const needsParty =
              formType === "CUSTOMER_PAYMENT" ||
              formType === "SUPPLIER_PAYMENT" ||
              formType === "CUTTING_CHARGES";
            if (needsParty && !formParty.trim()) {
              setFormError("Please select a party from the dropdown.");
              return;
            }
            const extraNotes =
              formType === "SUPPLIER_PAYMENT" && paymentTargetKind === "CUTTER"
                ? `[cutter] ${formNotes.trim()}`.trim()
                : formNotes.trim() || null;

            recordTransaction({
              type: formType,
              partyName: formParty.trim() || null,
              description: formDescription.trim() || formType.replace(/_/g, " "),
              amount: amt,
              paidAmount:
                formType === "CUTTING_CHARGES"
                  ? Math.min(amt, Math.max(0, Number(formPaid) || 0))
                  : amt,
              paymentMethod: "Cash",
              cashAccountId: effectiveCashAccId,
              blockNumber: formBlock.trim() || null,
              notes: extraNotes,
            });
          }

          setShowModal(false);
        };

        const filtered = snapshot.transactions.filter((t) => {
          if (!showReversed && t.isReversed) return false;
          if (typeFilter !== "ALL") {
            if (typeFilter === "RAW_BLOCK_SALE") {
              if (!(t.type === "SALE" && t.saleCategory === "RAW_BLOCK_SALE")) return false;
            } else if (t.type !== typeFilter) {
              return false;
            }
          }
          if (search.trim().length > 0) {
            const q = search.trim().toLowerCase();
            const hay = `${t.id} ${t.partyName ?? ""} ${t.description} ${t.blockNumber ?? ""} ${t.slabId ?? ""} ${t.dateString}`.toLowerCase();
            if (!hay.includes(q)) return false;
          }
          return true;
        });

        const totalActiveAmount = filtered
          .filter((t) => !t.isReversed)
          .reduce((sum, t) => sum + t.amount, 0);

        const activePartyKind: "SUPPLIER" | "CUSTOMER" | "CUTTER" | "NONE" =
          formType === "PURCHASE"
            ? "SUPPLIER"
            : formType === "SUPPLIER_PAYMENT"
              ? paymentTargetKind === "CUTTER"
                ? "CUTTER"
                : "SUPPLIER"
              : formType === "CUTTING_CHARGES"
                ? "CUTTER"
                : formType === "SALE" || formType === "RAW_BLOCK_SALE" || formType === "CUSTOMER_PAYMENT"
                  ? "CUSTOMER"
                  : "NONE";

        const activePartyOptions =
          activePartyKind === "SUPPLIER"
            ? supplierOptions
            : activePartyKind === "CUTTER"
              ? cutterOptions
              : activePartyKind === "CUSTOMER"
                ? customerOptions
                : [];

        return (
          <div style={{ display: "flex", flexDirection: "column", gap: "18px" }}>
            <ModuleToolbar
              title="Transaction Vouchers & Journal Register"
              subtitle={`${filtered.length} shown of ${snapshot.transactions.length} vouchers`}
              showFinancials={showFinancials}
            />

            <div style={{ display: "flex", justifyContent: "flex-end", gap: "10px" }}>
              <button
                type="button"
                className="btn btn-primary"
                data-testid="new_voucher_button"
                onClick={() => {
                  resetFormForType("PURCHASE");
                  setShowModal(true);
                }}
              >
                + New Transaction Voucher
              </button>
            </div>

            {showModal && (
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
                <div
                  className="card"
                  style={{
                    width: "640px",
                    maxWidth: "95%",
                    maxHeight: "92vh",
                    overflowY: "auto",
                    backgroundColor: "var(--bg-card)",
                    padding: "24px",
                  }}
                >
                  <h3 style={{ marginTop: 0, marginBottom: "16px" }}>Create New Transaction Voucher</h3>
                  <form onSubmit={handleCreateVoucher} style={{ display: "flex", flexDirection: "column", gap: "12px" }}>
                    <div>
                      <label style={{ fontSize: "12px", display: "block", marginBottom: "4px", fontWeight: 600 }}>
                        Voucher Type (All 14 Android Types)
                      </label>
                      <select
                        className="erp-select"
                        data-testid="voucher_type_select"
                        value={formType}
                        onChange={(e) => resetFormForType(e.target.value)}
                        style={{ width: "100%" }}
                      >
                        {ALL_ANDROID_VOUCHER_TYPES.map((vt) => (
                          <option key={vt.value} value={vt.value}>
                            {vt.label}
                          </option>
                        ))}
                      </select>
                    </div>

                    {formType === "SUPPLIER_PAYMENT" && (
                      <div style={{ display: "flex", gap: "8px" }}>
                        <button
                          type="button"
                          className={paymentTargetKind === "SUPPLIER" ? "btn btn-primary" : "btn"}
                          style={{ padding: "5px 10px", fontSize: "12px" }}
                          onClick={() => {
                            setPaymentTargetKind("SUPPLIER");
                            setFormParty(supplierOptions[0]?.value ?? "");
                          }}
                        >
                          Supplier Payable ({supplierOptions.length})
                        </button>
                        <button
                          type="button"
                          className={paymentTargetKind === "CUTTER" ? "btn btn-primary" : "btn"}
                          style={{ padding: "5px 10px", fontSize: "12px" }}
                          onClick={() => {
                            setPaymentTargetKind("CUTTER");
                            setFormParty(cutterOptions[0]?.value ?? "");
                          }}
                        >
                          Cutting Company ({cutterOptions.length})
                        </button>
                      </div>
                    )}

                    {activePartyKind !== "NONE" && (
                      <SearchableSelect
                        label={
                          activePartyKind === "SUPPLIER"
                            ? "Supplier"
                            : activePartyKind === "CUTTER"
                              ? "Cutting Company"
                              : "Customer / Buyer"
                        }
                        options={activePartyOptions}
                        value={formParty}
                        onChange={setFormParty}
                        placeholder={`Search ${activePartyKind.toLowerCase()}...`}
                        customLabel={`Add new ${activePartyKind.toLowerCase()}`}
                        testId="voucher_party_dropdown"
                        required
                      />
                    )}

                    <div>
                      <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Description</label>
                      <input
                        type="text"
                        className="erp-input"
                        value={formDescription}
                        onChange={(e) => setFormDescription(e.target.value)}
                        style={{ width: "100%" }}
                        required
                      />
                    </div>

                    {formType === "PURCHASE" ? (
                      <>
                        <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr 1fr", gap: "10px" }}>
                          <div>
                            <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Block # *</label>
                            <input
                              type="text"
                              className="erp-input"
                              value={formBlock}
                              onChange={(e) => setFormBlock(e.target.value)}
                              style={{ width: "100%" }}
                              required
                            />
                          </div>
                          <SearchableSelect
                            label="Stone Color"
                            options={colorOptions}
                            value={formStoneColor}
                            onChange={setFormStoneColor}
                            placeholder="Stone color..."
                            customLabel="Use new color"
                            required
                          />
                          <div>
                            <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Vehicle #</label>
                            <input
                              type="text"
                              className="erp-input"
                              value={formVehicle}
                              onChange={(e) => setFormVehicle(e.target.value)}
                              style={{ width: "100%" }}
                            />
                          </div>
                        </div>

                        <label style={{ display: "inline-flex", alignItems: "center", gap: "8px", fontSize: "12px", cursor: "pointer" }}>
                          <input
                            type="checkbox"
                            checked={formPendingRate}
                            onChange={(e) => setFormPendingRate(e.target.checked)}
                          />
                          Rate Pending (PENDING_RATE — set rate later from Raw Blocks)
                        </label>

                        <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr 1fr", gap: "10px" }}>
                          <div>
                            <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Weight (Tons) *</label>
                            <input
                              type="number"
                              step="0.01"
                              min="0.01"
                              className="erp-input"
                              value={formWeightTons}
                              onChange={(e) => setFormWeightTons(e.target.value)}
                              style={{ width: "100%" }}
                              required
                            />
                          </div>
                          <div>
                            <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Rate / Ton (PKR)</label>
                            <input
                              type="number"
                              min={formPendingRate ? "0" : "1"}
                              disabled={formPendingRate}
                              className="erp-input"
                              value={formPendingRate ? "0" : formRatePerTon}
                              onChange={(e) => setFormRatePerTon(e.target.value)}
                              style={{ width: "100%" }}
                            />
                          </div>
                          <div>
                            <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Freight (PKR)</label>
                            <input
                              type="number"
                              min="0"
                              className="erp-input"
                              value={formFreightAmount}
                              onChange={(e) => setFormFreightAmount(e.target.value)}
                              style={{ width: "100%" }}
                            />
                          </div>
                        </div>

                        <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: "10px" }}>
                          <div>
                            <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Freight Cash / Bank</label>
                            <select
                              className="erp-select"
                              value={effectiveFreightCashAccId}
                              onChange={(e) => setFormFreightCashAccountId(e.target.value)}
                              style={{ width: "100%" }}
                            >
                              {cashAccounts.map((acc) => (
                                <option key={acc.id} value={acc.id}>{acc.name}</option>
                              ))}
                            </select>
                          </div>
                          <div>
                            <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Stone Payment Mode</label>
                            <select
                              className="erp-select"
                              disabled={formPendingRate}
                              value={formStonePaymentMode}
                              onChange={(e) => setFormStonePaymentMode(e.target.value as "Credit" | "Cash" | "Partial")}
                              style={{ width: "100%" }}
                            >
                              <option value="Credit">Credit / Unpaid (Payable)</option>
                              <option value="Cash">Cash / Paid in Full</option>
                              <option value="Partial">Partial Stone Payment</option>
                            </select>
                          </div>
                        </div>

                        {!formPendingRate && formStonePaymentMode !== "Credit" && (
                          <div style={{ display: "grid", gridTemplateColumns: formStonePaymentMode === "Partial" ? "1fr 1fr" : "1fr", gap: "10px" }}>
                            {formStonePaymentMode === "Partial" && (
                              <div>
                                <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Paid to Supplier</label>
                                <input
                                  type="number"
                                  min="0"
                                  max={computedStoneAmt}
                                  className="erp-input"
                                  value={formStonePaid}
                                  onChange={(e) => setFormStonePaid(e.target.value)}
                                  style={{ width: "100%" }}
                                />
                              </div>
                            )}
                            <div>
                              <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Stone Cash / Bank Account</label>
                              <select
                                className="erp-select"
                                value={effectiveCashAccId}
                                onChange={(e) => setFormCashAccountId(e.target.value)}
                                style={{ width: "100%" }}
                              >
                                {cashAccounts.map((acc) => (
                                  <option key={acc.id} value={acc.id}>{acc.name}</option>
                                ))}
                              </select>
                            </div>
                          </div>
                        )}

                        <div style={{ border: "1px solid var(--border-subtle, #333)", borderRadius: "8px", padding: "10px 12px", fontSize: "12px", display: "grid", gap: "4px" }}>
                          <div style={{ display: "flex", justifyContent: "space-between" }}>
                            <span>Landed Cost:</span>
                            <strong className="mono" style={{ color: "var(--gold-primary)" }}>{formatPkr(computedLandedCost)}</strong>
                          </div>
                          <div style={{ display: "flex", justifyContent: "space-between" }}>
                            <span>Supplier Payable (Excl. Freight):</span>
                            <strong className="mono">{formatPkr(computedSupplierPayable)}</strong>
                          </div>
                        </div>
                      </>
                    ) : formType === "SALE" ? (
                      <>
                        <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", gap: "8px", flexWrap: "wrap" }}>
                          <span style={{ fontSize: "12px", fontWeight: 600 }}>
                            Slab Sale Mode: <strong style={{ color: "var(--gold-primary)" }}>{slabSaleMode}</strong>
                          </span>
                          <div style={{ display: "inline-flex", gap: "6px" }}>
                            <button
                              type="button"
                              className={slabSaleMode === "DIMENSION" ? "btn btn-primary" : "btn"}
                              style={{ padding: "4px 8px", fontSize: "11px" }}
                              onClick={() => setSlabSaleMode("DIMENSION")}
                            >
                              Existing (Multi-Lot)
                            </button>
                            <button
                              type="button"
                              className={slabSaleMode === "AGGREGATE" ? "btn btn-primary" : "btn"}
                              style={{ padding: "4px 8px", fontSize: "11px" }}
                              onClick={() => setSlabSaleMode("AGGREGATE")}
                            >
                              Aggregate Sqft
                            </button>
                          </div>
                        </div>

                        {slabSaleMode === "AGGREGATE" ? (
                          <>
                            <SearchableSelect
                              label="Select Finished Stock"
                              options={getSelectableSlabsForSaleLine(
                                inStockSlabs,
                                aggSlabId,
                                collectOtherSelectedSlabIds(aggSlabId, extraSaleLines, "line_1")
                              ).map((s) => ({
                                value: s.slabId,
                                label: `${s.slabId} · ${s.stoneColor} (Blk #${s.blockNumber})`,
                                secondary: `${formatNumber(s.availableSqft, 1)} sqft avail`,
                              }))}
                              value={aggSlabId}
                              onChange={(id) => {
                                setAggSlabId(id);
                                const m = inStockSlabs.find((s) => s.slabId === id);
                                if (m) setAggRate(String(m.sellingRatePerSqft ?? 220));
                              }}
                              allowCustom={false}
                              required
                            />
                            <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: "10px" }}>
                              <div>
                                <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Total Sqft Sold</label>
                                <input type="number" step="0.01" min="0.01" max={activeAggSlab?.availableSqft} className="erp-input" value={aggSqft} onChange={(e) => setAggSqft(e.target.value)} style={{ width: "100%" }} required />
                              </div>
                              <div>
                                <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Rate / Sqft (PKR)</label>
                                <input type="number" min="1" className="erp-input" value={aggRate} onChange={(e) => setAggRate(e.target.value)} style={{ width: "100%" }} required />
                              </div>
                            </div>
                            {aggPreview.line1.exceedsAvailable && activeAggSlab && (
                              <div style={{ color: "#e74c3c", fontSize: "11.5px", fontWeight: 600 }}>
                                Entered sqft exceeds available stock ({formatNumber(activeAggSlab.availableSqft, 1)} sqft) for {activeAggSlab.slabId}.
                              </div>
                            )}

                            {extraSaleLines.map((line, idx) => {
                              const lineEval = aggPreview.extraLines[idx]!;
                              const lineOptions = getSelectableSlabsForSaleLine(
                                inStockSlabs,
                                line.slabId,
                                collectOtherSelectedSlabIds(aggSlabId, extraSaleLines, line.id)
                              ).map((s) => ({
                                value: s.slabId,
                                label: `${s.slabId} · ${s.stoneColor} (Blk #${s.blockNumber})`,
                                secondary: `${formatNumber(s.availableSqft, 1)} sqft avail`,
                              }));
                              return (
                                <div
                                  key={line.id}
                                  data-testid={`extra_sale_line_${idx}`}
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
                                          Select finished stock
                                        </span>
                                      )}
                                    </div>
                                    <button
                                      type="button"
                                      className="btn"
                                      data-testid={`remove_sale_line_${idx}`}
                                      style={{ padding: "3px 8px", fontSize: "11px", color: "#e74c3c", display: "inline-flex", alignItems: "center", gap: "4px" }}
                                      onClick={() =>
                                        setExtraSaleLines((prev) => prev.filter((item) => item.id !== line.id))
                                      }
                                    >
                                      <Trash2 size={12} /> Remove Line
                                    </button>
                                  </div>

                                  <SearchableSelect
                                    label="Finished Stock"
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
                                    testId={`sale_line_stock_${idx}`}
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
                                        data-testid={`sale_line_sqft_${idx}`}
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
                                      <label style={{ fontSize: "11.5px", display: "block", marginBottom: "4px" }}>Rate / Sqft (PKR)</label>
                                      <input
                                        type="number"
                                        min="1"
                                        className="erp-input"
                                        data-testid={`sale_line_rate_${idx}`}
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
                                data-testid="add_sale_line_btn"
                                style={{ fontSize: "12px", padding: "6px 12px", display: "inline-flex", alignItems: "center", gap: "6px" }}
                                onClick={() => {
                                  if (!hasUnselectedStockLot(inStockSlabs, aggSlabId, extraSaleLines)) {
                                    setFormError("All available finished stock lots are already selected.");
                                    return;
                                  }
                                  setFormError(null);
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
                          <div style={{ maxHeight: "190px", overflowY: "auto", display: "grid", gap: "6px" }}>
                            {inStockSlabs.length === 0 ? (
                              <div style={{ fontSize: "12px", color: "var(--text-muted)" }}>No finished slabs in stock.</div>
                            ) : (
                              inStockSlabs.map((slab) => {
                                const sel = selectedSlabsMap[slab.slabId];
                                return (
                                  <div
                                    key={slab.slabId}
                                    style={{
                                      border: "1px solid var(--border-subtle, #333)",
                                      borderRadius: "8px",
                                      padding: "6px 8px",
                                      display: "grid",
                                      gridTemplateColumns: "auto 1.5fr 1fr 1fr",
                                      gap: "8px",
                                      alignItems: "center",
                                    }}
                                  >
                                    <input
                                      type="checkbox"
                                      checked={Boolean(sel)}
                                      onChange={(e) => {
                                        if (e.target.checked) {
                                          setSelectedSlabsMap((prev) => ({
                                            ...prev,
                                            [slab.slabId]: {
                                              sqft: String(slab.availableSqft),
                                              rate: String(slab.sellingRatePerSqft ?? 220),
                                            },
                                          }));
                                        } else {
                                          setSelectedSlabsMap((prev) => {
                                            const cp = { ...prev };
                                            delete cp[slab.slabId];
                                            return cp;
                                          });
                                        }
                                      }}
                                    />
                                    <span style={{ fontSize: "11.5px" }}>
                                      <strong className="mono">{slab.slabId}</strong> ({formatNumber(slab.availableSqft, 1)} sqft)
                                    </span>
                                    <input
                                      type="number"
                                      step="0.01"
                                      disabled={!sel}
                                      className="erp-input"
                                      placeholder="Sqft"
                                      value={sel?.sqft ?? ""}
                                      onChange={(e) =>
                                        setSelectedSlabsMap((prev) => ({
                                          ...prev,
                                          [slab.slabId]: { sqft: e.target.value, rate: sel?.rate ?? "220" },
                                        }))
                                      }
                                    />
                                    <input
                                      type="number"
                                      disabled={!sel}
                                      className="erp-input"
                                      placeholder="Rate"
                                      value={sel?.rate ?? ""}
                                      onChange={(e) =>
                                        setSelectedSlabsMap((prev) => ({
                                          ...prev,
                                          [slab.slabId]: { sqft: sel?.sqft ?? String(slab.availableSqft), rate: e.target.value },
                                        }))
                                      }
                                    />
                                  </div>
                                );
                              })
                            )}
                          </div>
                        )}

                        <div style={{ display: "grid", gridTemplateColumns: salePaymentMode === "Partial" ? "1fr 1fr 1fr" : "1fr 1fr", gap: "10px" }}>
                          <div>
                            <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Payment Mode</label>
                            <select className="erp-select" value={salePaymentMode} onChange={(e) => setSalePaymentMode(e.target.value as "Cash" | "Credit" | "Partial")} style={{ width: "100%" }}>
                              <option value="Cash">Cash / Bank Full</option>
                              <option value="Credit">Credit Receivable</option>
                              <option value="Partial">Partial</option>
                            </select>
                          </div>
                          {salePaymentMode === "Partial" && (
                            <div>
                              <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Paid Now (PKR)</label>
                              <input type="number" min="0" max={totalSlabSaleAmt} className="erp-input" value={formPaid} onChange={(e) => setFormPaid(e.target.value)} style={{ width: "100%" }} />
                            </div>
                          )}
                          <div>
                            <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Cash / Bank Account</label>
                            <select className="erp-select" disabled={salePaymentMode === "Credit"} value={effectiveCashAccId} onChange={(e) => setFormCashAccountId(e.target.value)} style={{ width: "100%" }}>
                              {cashAccounts.map((acc) => (
                                <option key={acc.id} value={acc.id}>{acc.name}</option>
                              ))}
                            </select>
                          </div>
                        </div>

                        <div style={{ padding: "8px 12px", borderRadius: "8px", border: "1px solid var(--border-subtle, #333)", display: "flex", justifyContent: "space-between", alignItems: "center", gap: "8px", flexWrap: "wrap", fontSize: "12px" }}>
                          <span>
                            Total Slab Sale Invoice
                            {slabSaleMode === "AGGREGATE" && extraSaleLines.length > 0
                              ? ` (${1 + extraSaleLines.length} lines · ${formatNumber(totalSlabSaleSqft, 1)} sqft)`
                              : ""}:
                          </span>
                          <strong className="mono" style={{ color: "var(--gold-primary)" }}>{formatPkr(totalSlabSaleAmt)}</strong>
                        </div>
                      </>
                    ) : formType === "RAW_BLOCK_SALE" ? (
                      <>
                        <SearchableSelect
                          label="Select RAW Block in Yard"
                          options={rawBlocksForSale.map((b) => ({
                            value: b.blockNumber,
                            label: `Block #${b.blockNumber} (${b.stoneColor})`,
                            secondary: `${formatNumber(b.weightTons)}t · Cost ${formatPkr(b.totalLandedCost ?? 0)}`,
                          }))}
                          value={saleRawBlockNumber}
                          onChange={setSaleRawBlockNumber}
                          allowCustom={false}
                          required
                        />
                        <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: "10px" }}>
                          <div>
                            <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Sale Amount (PKR)</label>
                            <input type="number" min="1" className="erp-input" value={formAmount} onChange={(e) => setFormAmount(e.target.value)} style={{ width: "100%" }} required />
                          </div>
                          <div>
                            <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Payment Mode</label>
                            <select className="erp-select" value={salePaymentMode} onChange={(e) => setSalePaymentMode(e.target.value as "Cash" | "Credit" | "Partial")} style={{ width: "100%" }}>
                              <option value="Cash">Cash / Bank Full</option>
                              <option value="Credit">Credit Receivable</option>
                              <option value="Partial">Partial</option>
                            </select>
                          </div>
                        </div>
                        {salePaymentMode !== "Credit" && (
                          <div style={{ display: "grid", gridTemplateColumns: salePaymentMode === "Partial" ? "1fr 1fr" : "1fr", gap: "10px" }}>
                            {salePaymentMode === "Partial" && (
                              <div>
                                <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Paid Now (PKR)</label>
                                <input type="number" min="0" className="erp-input" value={formPaid} onChange={(e) => setFormPaid(e.target.value)} style={{ width: "100%" }} />
                              </div>
                            )}
                            <div>
                              <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Cash / Bank Account</label>
                              <select className="erp-select" value={effectiveCashAccId} onChange={(e) => setFormCashAccountId(e.target.value)} style={{ width: "100%" }}>
                                {cashAccounts.map((acc) => (
                                  <option key={acc.id} value={acc.id}>{acc.name}</option>
                                ))}
                              </select>
                            </div>
                          </div>
                        )}
                      </>
                    ) : formType === "CASH_TRANSFER" ? (
                      <>
                        <div>
                          <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Transfer Amount (PKR)</label>
                          <input type="number" min="1" className="erp-input" value={formAmount} onChange={(e) => setFormAmount(e.target.value)} style={{ width: "100%" }} required />
                        </div>
                        <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: "10px" }}>
                          <div>
                            <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>From Account (Credit)</label>
                            <select className="erp-select" value={effectiveCashAccId} onChange={(e) => setFormCashAccountId(e.target.value)} style={{ width: "100%" }}>
                              {cashAccounts.map((acc) => (
                                <option key={acc.id} value={acc.id}>{acc.name}</option>
                              ))}
                            </select>
                          </div>
                          <div>
                            <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>To Account (Debit)</label>
                            <select className="erp-select" value={effectiveTargetCashAccId} onChange={(e) => setFormTargetCashAccountId(e.target.value)} style={{ width: "100%" }}>
                              {cashAccounts.map((acc) => (
                                <option key={acc.id} value={acc.id}>{acc.name}</option>
                              ))}
                            </select>
                          </div>
                        </div>
                      </>
                    ) : (
                      <>
                        <div style={{ display: "grid", gridTemplateColumns: formType === "CUTTING_CHARGES" ? "1fr 1fr" : "1fr", gap: "10px" }}>
                          <div>
                            <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Total Amount (PKR)</label>
                            <input
                              type="number"
                              min="1"
                              className="erp-input"
                              value={formAmount}
                              onChange={(e) => setFormAmount(e.target.value)}
                              style={{ width: "100%" }}
                              required
                            />
                          </div>
                          {formType === "CUTTING_CHARGES" && (
                            <div>
                              <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Paid Now (PKR)</label>
                              <input
                                type="number"
                                min="0"
                                className="erp-input"
                                value={formPaid}
                                onChange={(e) => setFormPaid(e.target.value)}
                                style={{ width: "100%" }}
                              />
                            </div>
                          )}
                        </div>
                        <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: "10px" }}>
                          <div>
                            <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Cash / Bank Account</label>
                            <select
                              className="erp-select"
                              value={effectiveCashAccId}
                              onChange={(e) => setFormCashAccountId(e.target.value)}
                              style={{ width: "100%" }}
                            >
                              {cashAccounts.map((acc) => (
                                <option key={acc.id} value={acc.id}>{acc.name}</option>
                              ))}
                            </select>
                          </div>
                          <div>
                            <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Block # / Ref (optional)</label>
                            <input
                              type="text"
                              className="erp-input"
                              value={formBlock}
                              onChange={(e) => setFormBlock(e.target.value)}
                              style={{ width: "100%" }}
                            />
                          </div>
                        </div>
                      </>
                    )}

                    <div>
                      <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Notes (optional)</label>
                      <input type="text" className="erp-input" value={formNotes} onChange={(e) => setFormNotes(e.target.value)} style={{ width: "100%" }} />
                    </div>

                    {formError && (
                      <div style={{ color: "#e74c3c", fontSize: "12px", fontWeight: 600 }}>
                        {formError}
                      </div>
                    )}

                    <div style={{ display: "flex", justifyContent: "flex-end", gap: "10px", marginTop: "10px" }}>
                      <button type="button" className="btn" onClick={() => setShowModal(false)}>
                        Cancel
                      </button>
                      <button type="submit" className="btn btn-primary" data-testid="submit_voucher_button">
                        Post Voucher &amp; Journal Lines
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
                    placeholder="Search ID, party, block, description..."
                    value={search}
                    onChange={(e) => setSearch(e.target.value)}
                    style={{ minWidth: "260px" }}
                  />
                  <select
                    className="erp-select"
                    value={typeFilter}
                    onChange={(e) => setTypeFilter(e.target.value)}
                    aria-label="Filter by transaction type"
                  >
                    <option value="ALL">All Types ({snapshot.transactions.length})</option>
                    {types.map((tp) => (
                      <option key={tp} value={tp}>
                        {tp}
                      </option>
                    ))}
                  </select>
                  <label
                    style={{
                      display: "inline-flex",
                      alignItems: "center",
                      gap: "6px",
                      fontSize: "12.5px",
                      color: "var(--text-secondary)",
                      cursor: "pointer",
                    }}
                  >
                    <input
                      type="checkbox"
                      checked={showReversed}
                      onChange={(e) => setShowReversed(e.target.checked)}
                    />
                    Show Reversed Vouchers
                  </label>
                </div>

                <div style={{ fontSize: "12.5px", color: "var(--text-secondary)" }}>
                  Filtered Active Total:{" "}
                  <strong className="mono" style={{ color: "var(--gold-primary)" }}>
                    {formatPkr(totalActiveAmount)}
                  </strong>
                </div>
              </div>

              <div className="table-wrap">
                <table className="erp-table">
                  <thead>
                    <tr>
                      <th>Txn ID</th>
                      <th>Date</th>
                      <th>Type</th>
                      <th>Party / Description</th>
                      <th>Block / Slab</th>
                      <th className="text-right">Amount (PKR)</th>
                      <th className="text-right">Paid</th>
                      <th>Status</th>
                      <th className="text-right">Actions</th>
                    </tr>
                  </thead>
                  <tbody>
                    {filtered.length === 0 ? (
                      <tr>
                        <td colSpan={9} className="empty-table-cell">
                          No transaction vouchers match your current filter.
                        </td>
                      </tr>
                    ) : (
                      filtered.map((txn) => {
                        const isExpanded = expandedTxnId === txn.id;
                        const entry = snapshot.journalEntries.find(
                          (je) => je.transactionId === txn.id
                        );
                        const lines = entry
                          ? snapshot.journalLines.filter((jl) => jl.journalEntryId === entry.id)
                          : [];

                        return (
                          <Fragment key={txn.id}>
                            <tr
                              className="row-clickable"
                              onClick={() => setExpandedTxnId(isExpanded ? null : txn.id)}
                              title="Click to inspect posted double-entry journal lines"
                            >
                              <td className="mono" style={{ fontSize: "12px" }}>{txn.id}</td>
                              <td className="mono" style={{ whiteSpace: "nowrap" }}>{txn.dateString || "—"}</td>
                              <td><span className="code-chip">{txn.saleCategory === "RAW_BLOCK_SALE" ? "RAW_BLOCK_SALE" : txn.type}</span></td>
                              <td>
                                <div style={{ fontWeight: 600 }}>{txn.partyName ?? "—"}</div>
                                <div style={{ fontSize: "12px", color: "var(--text-secondary)" }}>{txn.description}</div>
                                {(txn.weightTons !== null || txn.freightAmount !== null) && (
                                  <div className="mono" style={{ fontSize: "11px", color: "var(--gold-primary)", marginTop: "2px" }}>
                                    {[
                                      txn.weightTons !== null ? `Wt: ${txn.weightTons.toFixed(2)}t` : null,
                                      txn.freightAmount !== null ? `Freight: ${formatPkr(txn.freightAmount)}` : null,
                                    ]
                                      .filter(Boolean)
                                      .join(" · ")}
                                  </div>
                                )}
                              </td>
                              <td className="mono" style={{ fontSize: "12px" }}>{txn.blockNumber ?? txn.slabId ?? "—"}</td>
                              <td className="mono text-right" style={{ fontWeight: 600 }}>{formatPkr(txn.amount)}</td>
                              <td className="mono text-right">{txn.paidAmount !== null ? formatPkr(txn.paidAmount) : "—"}</td>
                              <td>
                                {txn.isReversed ? (
                                  <span className="status-pill red">REVERSED</span>
                                ) : txn.purchaseStatus === "PENDING_RATE" ? (
                                  <span className="status-pill amber">PENDING_RATE</span>
                                ) : (
                                  <span className="status-pill spark">{txn.paymentStatus ?? txn.purchaseStatus}</span>
                                )}
                              </td>
                              <td className="text-right" onClick={(e) => e.stopPropagation()}>
                                <div style={{ display: "flex", gap: "6px", justifyContent: "flex-end" }}>
                                  <button
                                    type="button"
                                    className="btn"
                                    style={{ padding: "4px 8px", fontSize: "11px" }}
                                    onClick={() => printTransactionInvoice(txn)}
                                  >
                                    Print Invoice
                                  </button>
                                  {!txn.isReversed && (
                                    <button
                                      type="button"
                                      className="btn"
                                      style={{ padding: "4px 8px", fontSize: "11px", color: "#e74c3c" }}
                                      onClick={() => reverseTransaction(txn.id)}
                                      title="Reverse this voucher and post reversal journal"
                                    >
                                      Reverse
                                    </button>
                                  )}
                                </div>
                              </td>
                            </tr>
                            {isExpanded && (
                              <tr>
                                <td colSpan={9} style={{ backgroundColor: "var(--bg-elevated)", padding: "14px 18px" }}>
                                  <div style={{ fontSize: "12px", fontWeight: 700, marginBottom: "8px" }}>
                                    Double-Entry Journal Entry:{" "}
                                    <span className="mono">{entry?.id ?? `JE-${txn.id} (not found)`}</span>
                                    {txn.notes ? ` · Notes: ${txn.notes}` : ""}
                                  </div>
                                  {lines.length === 0 ? (
                                    <div style={{ fontSize: "12px", color: "var(--text-secondary)" }}>
                                      No journal lines found for this voucher.
                                    </div>
                                  ) : (
                                    <table className="erp-table">
                                      <thead>
                                        <tr>
                                          <th>Account</th>
                                          <th>Description</th>
                                          <th className="text-right">Debit</th>
                                          <th className="text-right">Credit</th>
                                        </tr>
                                      </thead>
                                      <tbody>
                                        {lines.map((l) => (
                                          <tr key={l.id}>
                                            <td>
                                              <span className="mono" style={{ fontSize: "11.5px" }}>{l.accountId}</span> · {l.accountName}
                                            </td>
                                            <td style={{ color: "var(--text-secondary)" }}>{l.description}</td>
                                            <td className="mono text-right">{l.debit > 0 ? formatPkr(l.debit) : "—"}</td>
                                            <td className="mono text-right">{l.credit > 0 ? formatPkr(l.credit) : "—"}</td>
                                          </tr>
                                        ))}
                                      </tbody>
                                    </table>
                                  )}
                                </td>
                              </tr>
                            )}
                          </Fragment>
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
