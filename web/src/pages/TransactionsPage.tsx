import { Fragment, useState } from "react";
import { DataStateGuard, ModuleToolbar } from "../components/DataStateGuard";
import { formatPkr } from "../services/erpAccounting";
import { useErpData } from "../context/ErpDataContext";
import { printTransactionInvoice } from "../utils/erpPrint";
import type { ErpRouteId } from "../types/erp";

interface TransactionsPageProps {
  readonly onNavigate: (route: ErpRouteId) => void;
}

export function TransactionsPage({ onNavigate }: TransactionsPageProps) {
  const { recordTransaction, reverseTransaction } = useErpData();
  const [search, setSearch] = useState("");
  const [typeFilter, setTypeFilter] = useState("ALL");
  const [showReversed, setShowReversed] = useState(false);
  const [expandedTxnId, setExpandedTxnId] = useState<string | null>(null);
  const [showModal, setShowModal] = useState(false);

  // New Voucher Form State
  const [formType, setFormType] = useState("PURCHASE");
  const [formParty, setFormParty] = useState("Aimal Khan");
  const [formDescription, setFormDescription] = useState("Raw block purchase");
  const [formAmount, setFormAmount] = useState(250000);
  const [formPaid, setFormPaid] = useState(0);
  const [formBlock, setFormBlock] = useState("RF-201");
  const [formWeightTons, setFormWeightTons] = useState(10);
  const [formRatePerTon, setFormRatePerTon] = useState(10000);
  const [formFreightAmount, setFormFreightAmount] = useState(10000);
  const [formStonePaymentMode, setFormStonePaymentMode] = useState<"Credit" | "Cash" | "Partial">("Credit");
  const [formStonePaid, setFormStonePaid] = useState(0);
  const [formCashAccountId, setFormCashAccountId] = useState("");
  const [formFreightCashAccountId, setFormFreightCashAccountId] = useState("");
  const [formError, setFormError] = useState<string | null>(null);

  return (
    <DataStateGuard route="transactions" moduleLabel="Transactions" onNavigate={onNavigate}>
      {({ snapshot, showFinancials }) => {
        const types = Array.from(new Set(snapshot.transactions.map((t) => t.type))).sort();
        const cashAccounts = snapshot.accounts.filter(
          (a) =>
            a.isActive &&
            a.category === "ASSET" &&
            (a.subCategory === "CASH" || a.subCategory === "BANK" || a.partyType === "CASH_HOLDER")
        );
        const defaultCashAccId = cashAccounts[0]?.id ?? "acc_cash_muhammad";
        const effectiveFreightCashAccId =
          formFreightCashAccountId && cashAccounts.some((a) => a.id === formFreightCashAccountId)
            ? formFreightCashAccountId
            : defaultCashAccId;
        const effectiveStoneCashAccId =
          formCashAccountId && cashAccounts.some((a) => a.id === formCashAccountId)
            ? formCashAccountId
            : defaultCashAccId;

        const wVal = Math.max(0, Number(formWeightTons) || 0);
        const rVal = Math.max(0, Number(formRatePerTon) || 0);
        const frtVal = Math.max(0, Number(formFreightAmount) || 0);
        const computedStoneAmt = wVal * rVal;
        const computedLandedCost = computedStoneAmt + frtVal;
        const computedStonePaid =
          formStonePaymentMode === "Cash"
            ? computedStoneAmt
            : formStonePaymentMode === "Partial"
              ? Math.min(computedStoneAmt, Math.max(0, Number(formStonePaid) || 0))
              : 0;
        const computedSupplierPayable = Math.max(0, computedStoneAmt - computedStonePaid);

        const handleCreateVoucher = (e: React.FormEvent) => {
          e.preventDefault();
          setFormError(null);
          if (formType === "PURCHASE") {
            if (wVal <= 0 || rVal <= 0) {
              setFormError("Enter weight (tons) and rate per ton for raw block purchase.");
              return;
            }
            if (frtVal > 0 && !effectiveFreightCashAccId) {
              setFormError("Select a Cash/Bank account to pay freight immediately.");
              return;
            }
            const totalPaid = computedStonePaid + frtVal;
            const paymentMethod = formStonePaymentMode === "Credit" ? "Credit" : "Cash";
            recordTransaction({
              type: "PURCHASE",
              partyName: formParty.trim(),
              description: formDescription.trim() || `Raw block purchase ${formBlock.trim()}`,
              amount: computedLandedCost,
              paidAmount: totalPaid,
              paymentMethod,
              cashAccountId:
                computedStonePaid <= 0.01 && frtVal > 0.01
                  ? effectiveFreightCashAccId
                  : effectiveStoneCashAccId,
              targetCashAccountId: frtVal > 0.01 ? effectiveFreightCashAccId : null,
              blockNumber: formBlock.trim() || null,
              weightTons: wVal,
              ratePerTon: rVal,
              freightAmount: frtVal,
              purchaseStatus: "FINALIZED",
            });
          } else {
            recordTransaction({
              type: formType,
              partyName: formParty.trim(),
              description: formDescription.trim(),
              amount: Number(formAmount),
              paidAmount: Number(formPaid),
              cashAccountId: effectiveStoneCashAccId,
              blockNumber: formBlock.trim() || null,
            });
          }
          setShowModal(false);
        };

        const filtered = snapshot.transactions.filter((t) => {
          if (!showReversed && t.isReversed) return false;
          if (typeFilter !== "ALL" && t.type !== typeFilter) return false;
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
                onClick={() => {
                  setFormError(null);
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
                  style={{ width: "560px", maxWidth: "94%", maxHeight: "90vh", overflowY: "auto", backgroundColor: "var(--bg-card)", padding: "24px" }}
                >
                  <h3 style={{ marginTop: 0, marginBottom: "16px" }}>Create New Transaction Voucher</h3>
                  <form onSubmit={handleCreateVoucher} style={{ display: "flex", flexDirection: "column", gap: "12px" }}>
                    <div>
                      <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Transaction Type</label>
                      <select
                        className="erp-select"
                        value={formType}
                        onChange={(e) => {
                          setFormType(e.target.value);
                          setFormError(null);
                        }}
                        style={{ width: "100%" }}
                      >
                        <option value="PURCHASE">PURCHASE</option>
                        <option value="SALE">SALE</option>
                        <option value="RAW_BLOCK_SALE">RAW_BLOCK_SALE</option>
                        <option value="CUSTOMER_PAYMENT">CUSTOMER_PAYMENT (Receipt)</option>
                        <option value="SUPPLIER_PAYMENT">SUPPLIER_PAYMENT (Settlement)</option>
                        <option value="CASH_EXPENSE">CASH_EXPENSE</option>
                        <option value="FREIGHT">FREIGHT</option>
                        <option value="CASH_TRANSFER">CASH_TRANSFER</option>
                        <option value="OWNER_INVESTMENT">OWNER_INVESTMENT</option>
                        <option value="OWNER_WITHDRAWAL">OWNER_WITHDRAWAL</option>
                        <option value="OTHER_INCOME">OTHER_INCOME</option>
                      </select>
                    </div>

                    <div>
                      <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>
                        {formType === "PURCHASE" || formType === "SUPPLIER_PAYMENT" ? "Supplier / Party Name" : "Customer / Party Name"}
                      </label>
                      <select
                        className="erp-select"
                        value={formParty}
                        onChange={(e) => setFormParty(e.target.value)}
                        style={{ width: "100%" }}
                      >
                        {snapshot.accounts
                          .filter((a) => a.isActive)
                          .map((acc) => {
                            const cleanName = acc.name
                              .replace("– Supplier Payable", "")
                              .replace("– Customer Receivable", "")
                              .replace("– Cutting Payable", "")
                              .trim();
                            return (
                              <option key={acc.id} value={cleanName}>
                                {cleanName} ({acc.category} · {acc.subCategory})
                              </option>
                            );
                          })}
                        <option value="Aimal Khan">Aimal Khan (Default Supplier)</option>
                        <option value="Custom Party">Other / Custom Name...</option>
                      </select>
                      {formParty === "Custom Party" && (
                        <input
                          type="text"
                          className="erp-input"
                          placeholder="Enter custom party name..."
                          onChange={(e) => setFormParty(e.target.value)}
                          style={{ width: "100%", marginTop: "6px" }}
                          required
                        />
                      )}
                    </div>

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

                    <div>
                      <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>
                        {formType === "PURCHASE" ? "Block # *" : "Block # / Ref (optional)"}
                      </label>
                      <input
                        type="text"
                        className="erp-input"
                        value={formBlock}
                        onChange={(e) => setFormBlock(e.target.value)}
                        style={{ width: "100%" }}
                        required={formType === "PURCHASE"}
                      />
                    </div>

                    {formType === "PURCHASE" ? (
                      <>
                        <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr 1fr", gap: "10px" }}>
                          <div>
                            <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Weight (Tons)</label>
                            <input
                              type="number"
                              step="0.01"
                              min="0.01"
                              className="erp-input"
                              value={formWeightTons}
                              onChange={(e) => setFormWeightTons(Number(e.target.value))}
                              style={{ width: "100%" }}
                              required
                            />
                          </div>
                          <div>
                            <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Rate / Ton (PKR)</label>
                            <input
                              type="number"
                              step="1"
                              min="1"
                              className="erp-input"
                              value={formRatePerTon}
                              onChange={(e) => setFormRatePerTon(Number(e.target.value))}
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
                              value={formFreightAmount}
                              onChange={(e) => setFormFreightAmount(Number(e.target.value))}
                              style={{ width: "100%" }}
                            />
                          </div>
                        </div>

                        <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: "10px" }}>
                          <div>
                            <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>
                              Freight Paid From (Cash / Bank)
                            </label>
                            <select
                              className="erp-select"
                              value={effectiveFreightCashAccId}
                              onChange={(e) => setFormFreightCashAccountId(e.target.value)}
                              style={{ width: "100%" }}
                            >
                              {cashAccounts.map((acc) => (
                                <option key={acc.id} value={acc.id}>
                                  {acc.name}
                                </option>
                              ))}
                            </select>
                          </div>
                          <div>
                            <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>
                              Stone Payment Settlement
                            </label>
                            <select
                              className="erp-select"
                              value={formStonePaymentMode}
                              onChange={(e) =>
                                setFormStonePaymentMode(e.target.value as "Credit" | "Cash" | "Partial")
                              }
                              style={{ width: "100%" }}
                            >
                              <option value="Credit">Credit / Unpaid (Payable to Supplier)</option>
                              <option value="Cash">Cash / Paid in Full</option>
                              <option value="Partial">Partial Stone Payment</option>
                            </select>
                          </div>
                        </div>

                        {formStonePaymentMode !== "Credit" && (
                          <div style={{ display: "grid", gridTemplateColumns: formStonePaymentMode === "Partial" ? "1fr 1fr" : "1fr", gap: "10px" }}>
                            {formStonePaymentMode === "Partial" && (
                              <div>
                                <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>
                                  Paid to Supplier (Excl. Freight)
                                </label>
                                <input
                                  type="number"
                                  min="0"
                                  max={computedStoneAmt}
                                  className="erp-input"
                                  value={formStonePaid}
                                  onChange={(e) => setFormStonePaid(Number(e.target.value))}
                                  style={{ width: "100%" }}
                                />
                              </div>
                            )}
                            <div>
                              <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>
                                Stone Cash / Bank Account
                              </label>
                              <select
                                className="erp-select"
                                value={effectiveStoneCashAccId}
                                onChange={(e) => setFormCashAccountId(e.target.value)}
                                style={{ width: "100%" }}
                              >
                                {cashAccounts.map((acc) => (
                                  <option key={acc.id} value={acc.id}>
                                    {acc.name}
                                  </option>
                                ))}
                              </select>
                            </div>
                          </div>
                        )}

                        <div
                          style={{
                            border: "1px solid var(--border-subtle, #333)",
                            borderRadius: "8px",
                            padding: "10px 12px",
                            fontSize: "12px",
                            display: "flex",
                            flexDirection: "column",
                            gap: "4px",
                          }}
                        >
                          <div style={{ display: "flex", justifyContent: "space-between" }}>
                            <span>Stone Purchase Amount:</span>
                            <strong className="mono">{formatPkr(computedStoneAmt)}</strong>
                          </div>
                          <div style={{ display: "flex", justifyContent: "space-between" }}>
                            <span>Freight (Paid Immediately from {cashAccounts.find((a) => a.id === effectiveFreightCashAccId)?.name ?? "Cash"}):</span>
                            <strong className="mono">{formatPkr(frtVal)}</strong>
                          </div>
                          <div style={{ display: "flex", justifyContent: "space-between", color: "var(--gold-primary)" }}>
                            <strong>Total Landed Cost:</strong>
                            <strong className="mono">{formatPkr(computedLandedCost)}</strong>
                          </div>
                          <div style={{ display: "flex", justifyContent: "space-between" }}>
                            <span>Supplier Payable (Excl. Freight):</span>
                            <strong className="mono">{formatPkr(computedSupplierPayable)}</strong>
                          </div>
                          <div style={{ display: "flex", justifyContent: "space-between", color: "#2ecc71" }}>
                            <span>Freight Payable:</span>
                            <strong className="mono">Rs. 0 (Paid immediately)</strong>
                          </div>
                        </div>
                      </>
                    ) : (
                      <>
                        <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: "10px" }}>
                          <div>
                            <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Total Amount (PKR)</label>
                            <input
                              type="number"
                              className="erp-input"
                              value={formAmount}
                              onChange={(e) => setFormAmount(Number(e.target.value))}
                              style={{ width: "100%" }}
                              required
                            />
                          </div>
                          <div>
                            <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Paid Amount (PKR)</label>
                            <input
                              type="number"
                              className="erp-input"
                              value={formPaid}
                              onChange={(e) => setFormPaid(Number(e.target.value))}
                              style={{ width: "100%" }}
                            />
                          </div>
                        </div>
                        <div>
                          <label style={{ fontSize: "12px", display: "block", marginBottom: "4px" }}>Cash / Bank Account</label>
                          <select
                            className="erp-select"
                            value={effectiveStoneCashAccId}
                            onChange={(e) => setFormCashAccountId(e.target.value)}
                            style={{ width: "100%" }}
                          >
                            {cashAccounts.map((acc) => (
                              <option key={acc.id} value={acc.id}>
                                {acc.name}
                              </option>
                            ))}
                          </select>
                        </div>
                      </>
                    )}

                    {formError && (
                      <div style={{ color: "#e74c3c", fontSize: "12px", fontWeight: 600 }}>
                        {formError}
                      </div>
                    )}

                    <div style={{ display: "flex", justifyContent: "flex-end", gap: "10px", marginTop: "12px" }}>
                      <button
                        type="button"
                        className="btn"
                        onClick={() => setShowModal(false)}
                      >
                        Cancel
                      </button>
                      <button type="submit" className="btn btn-primary">
                        Post Voucher & Journal Lines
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
                              <td className="mono" style={{ fontSize: "12px" }}>
                                {txn.id}
                              </td>
                              <td className="mono" style={{ whiteSpace: "nowrap" }}>
                                {txn.dateString || "—"}
                              </td>
                              <td>
                                <span className="code-chip">{txn.type}</span>
                              </td>
                              <td>
                                <div style={{ fontWeight: 600 }}>
                                  {txn.partyName ?? "—"}
                                </div>
                                <div style={{ fontSize: "12px", color: "var(--text-secondary)" }}>
                                  {txn.description}
                                </div>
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
                              <td className="mono" style={{ fontSize: "12px" }}>
                                {txn.blockNumber ?? txn.slabId ?? "—"}
                              </td>
                              <td className="mono text-right" style={{ fontWeight: 600 }}>
                                {formatPkr(txn.amount)}
                              </td>
                              <td className="mono text-right">
                                {txn.paidAmount !== null ? formatPkr(txn.paidAmount) : "—"}
                              </td>
                              <td>
                                {txn.isReversed ? (
                                  <span className="status-pill red">REVERSED</span>
                                ) : txn.purchaseStatus === "PENDING_RATE" ? (
                                  <span className="status-pill amber">PENDING_RATE</span>
                                ) : (
                                  <span className="status-pill spark">
                                    {txn.paymentStatus ?? txn.purchaseStatus}
                                  </span>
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
                                <td
                                  colSpan={9}
                                  style={{ backgroundColor: "var(--bg-elevated)", padding: "14px 18px" }}
                                >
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
                                              <span className="mono" style={{ fontSize: "11.5px" }}>
                                                {l.accountId}
                                              </span>{" "}
                                              · {l.accountName}
                                            </td>
                                            <td style={{ color: "var(--text-secondary)" }}>
                                              {l.description}
                                            </td>
                                            <td className="mono text-right">
                                              {l.debit > 0 ? formatPkr(l.debit) : "—"}
                                            </td>
                                            <td className="mono text-right">
                                              {l.credit > 0 ? formatPkr(l.credit) : "—"}
                                            </td>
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
