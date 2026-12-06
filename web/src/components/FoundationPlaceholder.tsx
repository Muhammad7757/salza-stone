import { CheckCircle2, Lock, ServerOff } from "lucide-react";
import type { ErpModuleDescriptor } from "../types/erp";

interface FoundationPlaceholderProps {
  readonly module: ErpModuleDescriptor;
}

export function FoundationPlaceholder({ module }: FoundationPlaceholderProps) {
  return (
    <div style={{ display: "flex", flexDirection: "column", gap: "18px" }}>
      <div className="card">
        <div className="card-header">
          <div>
            <h2 className="card-title">{module.label} — Foundation Scaffold</h2>
            <p className="card-subtitle">{module.description}</p>
          </div>
          <span className="status-pill amber">
            <ServerOff size={13} />
            Live Sync Disabled (Phase 3C-2)
          </span>
        </div>

        <div className="action-bar" style={{ marginBottom: "16px" }}>
          {module.disabledActions.map((actionLabel) => (
            <button
              key={actionLabel}
              type="button"
              className="btn"
              disabled
              title="Writes and live Firestore synchronization are intentionally disabled during Phase 3C-2 foundation scaffolding."
            >
              <Lock size={13} />
              {actionLabel}
            </button>
          ))}
        </div>

        <div className="table-wrap">
          <table className="erp-table">
            <thead>
              <tr>
                {module.tableColumns.map((col) => (
                  <th key={col}>{col}</th>
                ))}
              </tr>
            </thead>
            <tbody>
              <tr>
                <td colSpan={module.tableColumns.length} className="empty-table-cell">
                  <div style={{ fontWeight: 600, color: "var(--text-primary)", marginBottom: "6px" }}>
                    No Production Records Loaded (Read-Only Foundation Scaffold)
                  </div>
                  <div style={{ fontSize: "12.5px", maxWidth: "620px", margin: "0 auto" }}>
                    Android Room v5 remains the active system of record. This desktop view defines
                    the column contract and layout skeleton; Firestore reads and writes stay locked
                    until organization membership rules and Phase 4 synchronization are approved.
                  </div>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </div>

      <div className="split-grid-2">
        <div className="card">
          <div className="card-header">
            <div>
              <h3 className="card-title">Android ERP Parity Scope</h3>
              <p className="card-subtitle">
                Workflows to match <span className="mono">{module.androidSource}</span>
              </p>
            </div>
          </div>
          <ul className="checklist">
            {module.plannedCapabilities.map((item) => (
              <li key={item}>
                <CheckCircle2
                  size={16}
                  style={{ color: "var(--gold-primary)", flexShrink: 0, marginTop: "2px" }}
                />
                <span>{item}</span>
              </li>
            ))}
          </ul>
        </div>

        <div className="card">
          <div className="card-header">
            <div>
              <h3 className="card-title">Bound Firestore Collections</h3>
              <p className="card-subtitle">
                Scoped under <span className="mono">/organizations/&#123;orgId&#125;/...</span>
              </p>
            </div>
          </div>
          {module.firestoreCollections.length > 0 ? (
            <div style={{ display: "flex", flexWrap: "wrap", gap: "8px", marginBottom: "14px" }}>
              {module.firestoreCollections.map((col) => (
                <span key={col} className="code-chip">
                  {col}
                </span>
              ))}
            </div>
          ) : (
            <p style={{ fontSize: "13px", color: "var(--text-secondary)", marginTop: 0 }}>
              No direct collection reads in this module.
            </p>
          )}
          <p style={{ fontSize: "12.5px", color: "var(--text-muted)", margin: 0, lineHeight: 1.5 }}>
            Security invariant: no organization ID is hardcoded in the client bundle. Reads and
            writes require verified membership/claims and future phase activation.
          </p>
        </div>
      </div>
    </div>
  );
}
