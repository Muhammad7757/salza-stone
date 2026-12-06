import { useState } from "react";
import { DataStateGuard, ModuleToolbar } from "../components/DataStateGuard";
import { useErpData } from "../context/ErpDataContext";
import { computeLedgerReport, formatPkr } from "../services/erpAccounting";
import type { ErpRouteId, PartySummary } from "../types/erp";

interface CustomersSuppliersPageProps {
  readonly onNavigate: (route: ErpRouteId) => void;
}

export function CustomersSuppliersPage({ onNavigate }: CustomersSuppliersPageProps) {
  const { partySummaries } = useErpData();
  const [partyTab, setPartyTab] = useState<"ALL" | PartySummary["partyType"]>("ALL");
  const [search, setSearch] = useState("");
  const [selectedPartyAccountId, setSelectedPartyAccountId] = useState<string | null>(null);

  return (
    <DataStateGuard
      route="customers_suppliers"
      moduleLabel="Customers and Suppliers"
      onNavigate={onNavigate}
    >
      {({ snapshot, showFinancials }) => {
        const totalCustomerRec = partySummaries
          .filter((p) => p.partyType === "CUSTOMER")
          .reduce((s, p) => s + Math.max(0, p.netBalance), 0);
        const totalSupplierPay = partySummaries
          .filter((p) => p.partyType === "SUPPLIER")
          .reduce((s, p) => s + Math.max(0, p.netBalance), 0);
        const totalCutterPay = partySummaries
          .filter((p) => p.partyType === "CUTTING_COMPANY")
          .reduce((s, p) => s + Math.max(0, p.netBalance), 0);

        const filtered = partySummaries.filter((p) => {
          if (partyTab !== "ALL" && p.partyType !== partyTab) return false;
          if (search.trim().length > 0) {
            const q = search.trim().toLowerCase();
            if (!`${p.partyName} ${p.accountCode} ${p.partyType}`.toLowerCase().includes(q)) {
              return false;
            }
          }
          return true;
        });

        const activeAccountId =
          selectedPartyAccountId && filtered.some((p) => p.accountId === selectedPartyAccountId)
            ? selectedPartyAccountId
            : filtered[0]?.accountId ?? null;

        const selectedLedger = activeAccountId
          ? computeLedgerReport(
              activeAccountId,
              snapshot.accounts,
              snapshot.journalEntries,
              snapshot.journalLines
            )
          : null;

        return (
          <div style={{ display: "flex", flexDirection: "column", gap: "18px" }}>
            <ModuleToolbar
              title="Customers, Suppliers & Cutting Contractors"
              subtitle={`${partySummaries.length} party accounts derived from posted journal lines`}
              showFinancials={showFinancials}
            />

            <div className="split-grid-3">
              <div className="card">
                <div className="kpi-label">Total Customer Receivable</div>
                <div className="kpi-value mono" style={{ color: "var(--profit-green)" }}>
                  {formatPkr(totalCustomerRec)}
                </div>
                <div className="kpi-meta">
                  {partySummaries.filter((p) => p.partyType === "CUSTOMER").length} customer accounts
                </div>
              </div>
              <div className="card">
                <div className="kpi-label">Total Supplier Payable</div>
                <div className="kpi-value mono" style={{ color: "var(--loss-red)" }}>
                  {formatPkr(totalSupplierPay)}
                </div>
                <div className="kpi-meta">
                  {partySummaries.filter((p) => p.partyType === "SUPPLIER").length} supplier accounts
                </div>
              </div>
              <div className="card">
                <div className="kpi-label">Cutting Contractors Payable</div>
                <div className="kpi-value mono" style={{ color: "var(--amber-pending)" }}>
                  {formatPkr(totalCutterPay)}
                </div>
                <div className="kpi-meta">
                  {partySummaries.filter((p) => p.partyType === "CUTTING_COMPANY").length} cutter
                  accounts
                </div>
              </div>
            </div>

            <div className="split-grid-2">
              <div className="card">
                <div className="filter-bar">
                  <div className="tab-bar">
                    {(
                      [
                        ["ALL", "All"],
                        ["CUSTOMER", "Customers"],
                        ["SUPPLIER", "Suppliers"],
                        ["CUTTING_COMPANY", "Cutters"],
                      ] as const
                    ).map(([id, label]) => (
                      <button
                        key={id}
                        type="button"
                        className={`tab-btn ${partyTab === id ? "active" : ""}`}
                        onClick={() => setPartyTab(id)}
                      >
                        {label}
                      </button>
                    ))}
                  </div>
                  <input
                    type="search"
                    className="erp-input"
                    placeholder="Filter party name..."
                    value={search}
                    onChange={(e) => setSearch(e.target.value)}
                  />
                </div>

                <div className="table-wrap" style={{ maxHeight: "480px", overflowY: "auto" }}>
                  <table className="erp-table">
                    <thead>
                      <tr>
                        <th>Party Name</th>
                        <th>Type</th>
                        <th className="text-right">Debit</th>
                        <th className="text-right">Credit</th>
                        <th className="text-right">Net Balance</th>
                      </tr>
                    </thead>
                    <tbody>
                      {filtered.length === 0 ? (
                        <tr>
                          <td colSpan={5} className="empty-table-cell">
                            No party accounts match your filter.
                          </td>
                        </tr>
                      ) : (
                        filtered.map((p) => (
                          <tr
                            key={p.accountId}
                            className="row-clickable"
                            style={{
                              backgroundColor:
                                activeAccountId === p.accountId ? "var(--gold-subtle)" : undefined,
                            }}
                            onClick={() => setSelectedPartyAccountId(p.accountId)}
                          >
                            <td>
                              <div style={{ fontWeight: 600 }}>{p.partyName}</div>
                              <div className="mono" style={{ fontSize: "11px", color: "var(--text-muted)" }}>
                                {p.accountCode} · {p.transactionCount} txns
                              </div>
                            </td>
                            <td>
                              <span className="code-chip">{p.partyType}</span>
                            </td>
                            <td className="mono text-right">{formatPkr(p.totalDebit)}</td>
                            <td className="mono text-right">{formatPkr(p.totalCredit)}</td>
                            <td className="mono text-right" style={{ fontWeight: 700 }}>
                              {formatPkr(p.netBalance)}
                            </td>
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
                    <h2 className="card-title">
                      {selectedLedger ? selectedLedger.accountName : "Select a Party Account"}
                    </h2>
                    <p className="card-subtitle">
                      {selectedLedger
                        ? `Closing Balance: ${formatPkr(selectedLedger.closingBalance)}`
                        : "Click any row on the left to inspect running ledger statements."}
                    </p>
                  </div>
                </div>
                <div className="table-wrap" style={{ maxHeight: "480px", overflowY: "auto" }}>
                  <table className="erp-table">
                    <thead>
                      <tr>
                        <th>Date</th>
                        <th>Ref</th>
                        <th>Description</th>
                        <th className="text-right">Debit</th>
                        <th className="text-right">Credit</th>
                        <th className="text-right">Balance</th>
                      </tr>
                    </thead>
                    <tbody>
                      {!selectedLedger || selectedLedger.items.length === 0 ? (
                        <tr>
                          <td colSpan={6} className="empty-table-cell">
                            No statement lines posted for this party.
                          </td>
                        </tr>
                      ) : (
                        selectedLedger.items.map((item, idx) => (
                          <tr key={`${item.reference}-${idx}`}>
                            <td className="mono">{item.date}</td>
                            <td className="mono" style={{ fontSize: "11.5px" }}>
                              {item.reference}
                            </td>
                            <td style={{ fontSize: "12.5px" }}>{item.description}</td>
                            <td className="mono text-right">
                              {item.debit > 0 ? formatPkr(item.debit) : "—"}
                            </td>
                            <td className="mono text-right">
                              {item.credit > 0 ? formatPkr(item.credit) : "—"}
                            </td>
                            <td className="mono text-right" style={{ fontWeight: 600 }}>
                              {formatPkr(item.balance)}
                            </td>
                          </tr>
                        ))
                      )}
                    </tbody>
                  </table>
                </div>
              </div>
            </div>
          </div>
        );
      }}
    </DataStateGuard>
  );
}
