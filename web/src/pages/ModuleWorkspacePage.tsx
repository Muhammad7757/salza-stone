import { CheckCircle2, Database, Layers, Lock, ShieldCheck, ShoppingBag } from "lucide-react";
import { HistoricalMigrationPanel } from "../components/HistoricalMigrationPanel";
import { firebaseProjectMetadata, firebaseRuntime } from "../config/firebase";
import { useAuth } from "../context/AuthContext";
import { useErpData } from "../context/ErpDataContext";
import { isEmulatorEnvironment } from "../services/firestoreSyncService";
import type { ErpRouteId } from "../types/erp";
import { AccountsLedgersPage } from "./AccountsLedgersPage";
import { CustomersSuppliersPage } from "./CustomersSuppliersPage";
import { CuttingProductionPage } from "./CuttingProductionPage";
import { DashboardPage } from "./DashboardPage";
import { FinishedSlabsPage } from "./FinishedSlabsPage";
import { InventoryPage } from "./InventoryPage";
import { LoginPage } from "./LoginPage";
import { RawBlocksPage } from "./RawBlocksPage";
import { ReportsPage } from "./ReportsPage";
import { TransactionsPage } from "./TransactionsPage";

interface ModuleWorkspacePageProps {
  readonly route: ErpRouteId;
  readonly onNavigate: (route: ErpRouteId) => void;
}

export function ModuleWorkspacePage({ route, onNavigate }: ModuleWorkspacePageProps) {
  const { authStatus, authorization, missingEnvVars } = useAuth();
  const { slabProductionMode, slabSaleMode, setSlabProductionMode, setSlabSaleMode } = useErpData();

  if (route === "dashboard") {
    return <DashboardPage onNavigate={onNavigate} />;
  }
  if (route === "transactions") {
    return <TransactionsPage onNavigate={onNavigate} />;
  }
  if (route === "inventory") {
    return <InventoryPage onNavigate={onNavigate} />;
  }
  if (route === "raw_blocks") {
    return <RawBlocksPage onNavigate={onNavigate} />;
  }
  if (route === "finished_slabs") {
    return <FinishedSlabsPage onNavigate={onNavigate} />;
  }
  if (route === "cutting_production") {
    return <CuttingProductionPage onNavigate={onNavigate} />;
  }
  if (route === "accounts_ledgers") {
    return <AccountsLedgersPage onNavigate={onNavigate} />;
  }
  if (route === "customers_suppliers") {
    return <CustomersSuppliersPage onNavigate={onNavigate} />;
  }
  if (route === "reports") {
    return <ReportsPage onNavigate={onNavigate} />;
  }

  if (route === "auth") {
    return (
      <LoginPage
        isInsideShell
        onEnterFoundationPreview={() => onNavigate("dashboard")}
      />
    );
  }

  if (route === "settings") {
    const configRows = [
      {
        key: "Firebase Project ID",
        value: firebaseProjectMetadata.projectId,
        status: "Verified",
      },
      {
        key: "Firebase Project Number",
        value: firebaseProjectMetadata.projectNumber,
        status: "Verified",
      },
      {
        key: "Registered Web App Name",
        value: firebaseProjectMetadata.webAppName,
        status: "Verified",
      },
      {
        key: "Official Web App ID",
        value: firebaseProjectMetadata.appId,
        status: "Verified",
      },
      {
        key: "Named Firestore Database ID",
        value: firebaseProjectMetadata.firestoreDatabaseId,
        status: "Bound Exclusively (No Default DB)",
      },
      {
        key: "Google Web OAuth Client ID",
        value: firebaseProjectMetadata.googleWebClientId,
        status: "Verified",
      },
      {
        key: "Web API Key (.env.local)",
        value:
          missingEnvVars.length === 0
            ? "Configured at runtime via VITE_FIREBASE_API_KEY"
            : `Missing: ${missingEnvVars.join(", ")}`,
        status: missingEnvVars.length === 0 ? "Ready" : "Pending .env.local",
      },
      {
        key: "Firebase Runtime Initialization",
        value: firebaseRuntime.isConfigured
          ? `Initialized (DB: ${firebaseRuntime.boundDatabaseId})`
          : "Deferred until VITE_FIREBASE_API_KEY is supplied",
        status: firebaseRuntime.isConfigured ? "Initialized" : "Config Guard Active",
      },
      {
        key: "Billing & Plan Guardrail",
        value: "Firebase Spark (Free) Only — No Cloud Functions / No Blaze",
        status: "Enforced",
      },
      {
        key: "Authentication vs. Org Authorization",
        value: `Auth: ${authStatus} · Org Authz: ${authorization.status}`,
        status: "Strictly Separated",
      },
    ];

    return (
      <div style={{ display: "flex", flexDirection: "column", gap: "18px" }}>
        <div className="card" data-testid="workflow_modes_settings_card">
          <div className="card-header">
            <div>
              <h2 className="card-title">Finished Slabs Workflow Modes</h2>
              <p className="card-subtitle">
                Independently choose Dimension Mode or Aggregate Sqft Mode for production and sales
              </p>
            </div>
            <span className="status-pill spark">Synced With Android Preferences</span>
          </div>

          <div className="split-grid-2">
            <div
              style={{
                border: "1px solid var(--border-subtle, #333)",
                borderRadius: "10px",
                padding: "14px",
                display: "flex",
                flexDirection: "column",
                gap: "10px",
              }}
            >
              <div style={{ display: "flex", alignItems: "center", gap: "8px", fontWeight: 700 }}>
                <Layers size={16} style={{ color: "var(--gold-primary)" }} />
                1. Finished Slab Production
              </div>
              <div style={{ fontSize: "12px", color: "var(--text-secondary)" }}>
                <strong>Dimension Mode:</strong> Enter each slab lot&apos;s length and standard width; sqft calculates automatically.
                <br />
                <strong>Aggregate Sqft Mode:</strong> Select block, enter total number of slabs and total produced sqft directly.
              </div>
              <div style={{ display: "flex", gap: "8px", flexWrap: "wrap" }}>
                <button
                  type="button"
                  data-testid="prod_mode_dimension"
                  className={slabProductionMode === "DIMENSION" ? "btn btn-primary" : "btn"}
                  onClick={() => setSlabProductionMode("DIMENSION")}
                >
                  Dimension Mode {slabProductionMode === "DIMENSION" ? "✓" : ""}
                </button>
                <button
                  type="button"
                  data-testid="prod_mode_aggregate"
                  className={slabProductionMode === "AGGREGATE" ? "btn btn-primary" : "btn"}
                  onClick={() => setSlabProductionMode("AGGREGATE")}
                >
                  Aggregate Sqft Mode {slabProductionMode === "AGGREGATE" ? "✓" : ""}
                </button>
              </div>
            </div>

            <div
              style={{
                border: "1px solid var(--border-subtle, #333)",
                borderRadius: "10px",
                padding: "14px",
                display: "flex",
                flexDirection: "column",
                gap: "10px",
              }}
            >
              <div style={{ display: "flex", alignItems: "center", gap: "8px", fontWeight: 700 }}>
                <ShoppingBag size={16} style={{ color: "var(--gold-primary)" }} />
                2. Finished Slab Sale
              </div>
              <div style={{ fontSize: "12px", color: "var(--text-secondary)" }}>
                <strong>Existing Mode:</strong> Select individual slab lots and specify sold sqft per lot.
                <br />
                <strong>Aggregate Sqft Mode:</strong> Select finished stock and enter total sqft sold, rate per sqft, and customer.
              </div>
              <div style={{ display: "flex", gap: "8px", flexWrap: "wrap" }}>
                <button
                  type="button"
                  data-testid="sale_mode_dimension"
                  className={slabSaleMode === "DIMENSION" ? "btn btn-primary" : "btn"}
                  onClick={() => setSlabSaleMode("DIMENSION")}
                >
                  Existing (Dimension) {slabSaleMode === "DIMENSION" ? "✓" : ""}
                </button>
                <button
                  type="button"
                  data-testid="sale_mode_aggregate"
                  className={slabSaleMode === "AGGREGATE" ? "btn btn-primary" : "btn"}
                  onClick={() => setSlabSaleMode("AGGREGATE")}
                >
                  Aggregate Sqft Mode {slabSaleMode === "AGGREGATE" ? "✓" : ""}
                </button>
              </div>
            </div>
          </div>
        </div>

        <div className="card">
          <div className="card-header">
            <div>
              <h2 className="card-title">Environment, Firebase &amp; Spark Settings</h2>
              <p className="card-subtitle">
                Live project bindings, two-way sync listener status &amp; write-guard invariants
              </p>
            </div>
            <span className="status-pill spark">
              <ShieldCheck size={13} />
              Spark Free Only
            </span>
          </div>

          <div className="table-wrap">
            <table className="erp-table">
              <thead>
                <tr>
                  <th>Configuration Key</th>
                  <th>Configured Value</th>
                  <th>Verification State</th>
                </tr>
              </thead>
              <tbody>
                {configRows.map((row) => (
                  <tr key={row.key}>
                    <td style={{ fontWeight: 600 }}>{row.key}</td>
                    <td className="mono" style={{ fontSize: "12px", wordBreak: "break-all" }}>
                      {row.value}
                    </td>
                    <td>
                      <span className="code-chip">{row.status}</span>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>

        <div className="split-grid-2">
          <div className="card">
            <div className="card-header">
              <div>
                <h3 className="card-title">Security &amp; Data Protection Guarantees</h3>
                <p className="card-subtitle">Active production safety guardrails</p>
              </div>
            </div>
            <ul className="checklist">
              <li>
                <CheckCircle2 size={16} style={{ color: "var(--profit-green)", flexShrink: 0 }} />
                <span>Android Room v6 database syncs via persistent offline WorkManager queue.</span>
              </li>
              <li>
                <CheckCircle2 size={16} style={{ color: "var(--profit-green)", flexShrink: 0 }} />
                <span>
                  {isEmulatorEnvironment()
                    ? "Emulator mode detected: two-way writes & snapshot listeners active cleanly."
                    : firebaseProjectMetadata.liveSyncEnabled
                      ? "Live two-way cloud sync active on named Cloud Firestore DB."
                      : "Production write guard active: liveSyncEnabled remains false until cutover."}
                </span>
              </li>
              <li>
                <CheckCircle2 size={16} style={{ color: "var(--profit-green)", flexShrink: 0 }} />
                <span>Role-based masking prevents financial exposure to STAFF or unverified users.</span>
              </li>
            </ul>
          </div>

          <div className="card">
            <div className="card-header">
              <div>
                <h3 className="card-title">Two-Way Sync &amp; Write Guard</h3>
                <p className="card-subtitle">Runtime Environment Status</p>
              </div>
            </div>
            <div className="action-bar">
              <span className="status-pill sky">
                <Database size={14} />
                {isEmulatorEnvironment()
                  ? "Emulator Two-Way Active"
                  : firebaseProjectMetadata.liveSyncEnabled
                    ? "Live Sync Active"
                    : "Read-Only Snapshot"}
              </span>
              <span className={`status-pill ${firebaseProjectMetadata.liveSyncEnabled ? "spark" : "amber"}`}>
                <Lock size={14} />
                Production Writes: {firebaseProjectMetadata.liveSyncEnabled ? "Enabled" : "Guarded"}
              </span>
            </div>
          </div>
        </div>

        <HistoricalMigrationPanel />
      </div>
    );
  }

  return <DashboardPage onNavigate={onNavigate} />;
}
