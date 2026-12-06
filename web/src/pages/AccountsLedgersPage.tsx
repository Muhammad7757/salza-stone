import { useState } from "react";
import { DataStateGuard, ModuleToolbar } from "../components/DataStateGuard";
import {
  computeAccountClosingBalance,
  computeConsolidatedExpenseLedgerReport,
  computeGeneralLedgerReport,
  computeLedgerReport,
  formatPkr,
} from "../services/erpAccounting";
import type { ErpRouteId } from "../types/erp";

interface AccountsLedgersPageProps {
  readonly onNavigate: (route: ErpRouteId) => void;
}

export function AccountsLedgersPage({ onNavigate }: AccountsLedgersPageProps) {
  const [categoryFilter, setCategoryFilter] = useState("ALL");
  const [search, setSearch] = useState("");
  const [selectedLedgerId, setSelectedLedgerId] = useState<string>("GENERAL_LEDGER");

  return (
    <DataStateGuard
      route="accounts_ledgers"
      moduleLabel="Accounts and Ledgers"
      onNavigate={onNavigate}
    >
      {({ snapshot, showFinancials }) => {
        const filteredAccounts = snapshot.accounts.filter((acc) => {
          if (categoryFilter !== "ALL" && acc.category !== categoryFilter) return false;
          if (search.trim().length > 0) {
            const q = search.trim().toLowerCase();
            const hay = `${acc.code} ${acc.name} ${acc.category} ${acc.subCategory}`.toLowerCase();
            if (!hay.includes(q)) return false;
          }
          return true;
        });

        const ledgerReport =
          selectedLedgerId === "GENERAL_LEDGER"
            ? computeGeneralLedgerReport(
                snapshot.accounts,
                snapshot.journalEntries,
                snapshot.journalLines
              )
            : selectedLedgerId === "CONSOLIDATED_EXPENSES"
              ? computeConsolidatedExpenseLedgerReport(
                  snapshot.accounts,
                  snapshot.journalEntries,
                  snapshot.journalLines
                )
              : computeLedgerReport(
                  selectedLedgerId,
                  snapshot.accounts,
                  snapshot.journalEntries,
                  snapshot.journalLines
                );

        return (
          <div style={{ display: "flex", flexDirection: "column", gap: "18px" }}>
            <ModuleToolbar
              title="Chart of Accounts & Double-Entry Ledgers"
              subtitle={`${snapshot.accounts.length} accounts · ${snapshot.journalLines.length} posted journal lines`}
              showFinancials={showFinancials}
            />

            <div className="split-grid-2">
              <div className="card">
                <div className="card-header">
                  <div>
                    <h2 className="card-title">Chart of Accounts</h2>
                    <p className="card-subtitle">Click any account row to load its running ledger</p>
                  </div>
                </div>

                <div className="filter-bar">
                  <div className="filter-controls">
                    <input
                      type="search"
                      className="erp-input"
                      placeholder="Search code or account name..."
                      value={search}
                      onChange={(e) => setSearch(e.target.value)}
                    />
                    <select
                      className="erp-select"
                      value={categoryFilter}
                      onChange={(e) => setCategoryFilter(e.target.value)}
                      aria-label="Filter accounts by category"
                    >
                      <option value="ALL">All Categories</option>
                      <option value="ASSET">ASSET</option>
                      <option value="LIABILITY">LIABILITY</option>
                      <option value="EQUITY">EQUITY</option>
                      <option value="REVENUE">REVENUE</option>
                      <option value="COGS">COGS</option>
                      <option value="EXPENSE">EXPENSE</option>
                    </select>
                  </div>
                </div>

                <div className="table-wrap" style={{ maxHeight: "520px", overflowY: "auto" }}>
                  <table className="erp-table">
                    <thead>
                      <tr>
                        <th>Code</th>
                        <th>Account Name</th>
                        <th>Category</th>
                        <th className="text-right">Opening</th>
                        <th className="text-right">Closing</th>
                      </tr>
                    </thead>
                    <tbody>
                      {filteredAccounts.length === 0 ? (
                        <tr>
                          <td colSpan={5} className="empty-table-cell">
                            No accounts found in Firestore.
                          </td>
                        </tr>
                      ) : (
                        filteredAccounts.map((acc) => {
                          const closing = computeAccountClosingBalance(acc, snapshot.journalLines);
                          const isSelected = selectedLedgerId === acc.id;
                          return (
                            <tr
                              key={acc.id}
                              className="row-clickable"
                              style={{
                                backgroundColor: isSelected ? "var(--gold-subtle)" : undefined,
                              }}
                              onClick={() => setSelectedLedgerId(acc.id)}
                            >
                              <td className="mono">{acc.code}</td>
                              <td style={{ fontWeight: isSelected ? 700 : 500 }}>{acc.name}</td>
                              <td>
                                <span className="code-chip">{acc.category}</span>
                              </td>
                              <td className="mono text-right">{formatPkr(acc.openingBalance)}</td>
                              <td className="mono text-right" style={{ fontWeight: 600 }}>
                                {formatPkr(closing)}
                              </td>
                            </tr>
                          );
                        })
                      )}
                    </tbody>
                  </table>
                </div>
              </div>

              <div className="card">
                <div className="card-header">
                  <div>
                    <h2 className="card-title">{ledgerReport.accountName}</h2>
                    <p className="card-subtitle">
                      Category: <span className="mono">{ledgerReport.accountCategory}</span> · Opening:{" "}
                      <span className="mono">{formatPkr(ledgerReport.openingBalance)}</span> · Closing:{" "}
                      <strong className="mono" style={{ color: "var(--gold-primary)" }}>
                        {formatPkr(ledgerReport.closingBalance)}
                      </strong>
                    </p>
                  </div>
                </div>

                <div className="tab-bar" style={{ marginBottom: "12px" }}>
                  <button
                    type="button"
                    className={`tab-btn ${selectedLedgerId === "GENERAL_LEDGER" ? "active" : ""}`}
                    onClick={() => setSelectedLedgerId("GENERAL_LEDGER")}
                  >
                    General Ledger
                  </button>
                  <button
                    type="button"
                    className={`tab-btn ${
                      selectedLedgerId === "CONSOLIDATED_EXPENSES" ? "active" : ""
                    }`}
                    onClick={() => setSelectedLedgerId("CONSOLIDATED_EXPENSES")}
                  >
                    Consolidated Expenses
                  </button>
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
                      {ledgerReport.items.length === 0 ? (
                        <tr>
                          <td colSpan={6} className="empty-table-cell">
                            No journal lines posted for this ledger.
                          </td>
                        </tr>
                      ) : (
                        ledgerReport.items.map((item, idx) => (
                          <tr key={`${item.reference}-${idx}`}>
                            <td className="mono" style={{ whiteSpace: "nowrap" }}>
                              {item.date}
                            </td>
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
