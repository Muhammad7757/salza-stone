import {
  AlertTriangle,
  ArrowRight,
  CheckCircle2,
  Database,
  KeyRound,
  LogOut,
  RefreshCw,
  ShieldAlert,
  ShieldCheck,
} from "lucide-react";
import { firebaseProjectMetadata } from "../config/firebase";
import { useAuth } from "../context/AuthContext";

interface LoginPageProps {
  readonly onEnterFoundationPreview: () => void;
  readonly isInsideShell?: boolean;
}

export function LoginPage({
  onEnterFoundationPreview,
  isInsideShell = false,
}: LoginPageProps) {
  const {
    authStatus,
    identity,
    authorization,
    authError,
    isSigningIn,
    missingEnvVars,
    signInWithGoogle,
    signOut,
    refreshClaimsCheck,
  } = useAuth();

  const isAuthenticated = authStatus === "authenticated" && identity !== null;

  return (
    <div className={isInsideShell ? "" : "login-shell"}>
      {!isInsideShell && (
        <section className="login-hero">
          <div>
            <div style={{ display: "flex", alignItems: "center", gap: "12px", marginBottom: "28px" }}>
              <div className="brand-monogram">SS</div>
              <div>
                <div style={{ fontWeight: 700, fontSize: "16px", letterSpacing: "0.05em" }}>
                  SALZA STONE ERP
                </div>
                <div style={{ fontSize: "12px", color: "var(--gold-primary)", fontWeight: 600 }}>
                  Desktop Web Companion · Two-Way Firestore ERP
                </div>
              </div>
            </div>

            <h1 style={{ fontSize: "32px", lineHeight: 1.2, margin: "0 0 14px", maxWidth: "560px" }}>
              Enterprise Stone Accounting, Block Traceability &amp; Slab Inventory
            </h1>
            <p
              style={{
                fontSize: "14.5px",
                color: "var(--text-secondary)",
                lineHeight: 1.6,
                maxWidth: "560px",
                margin: 0,
              }}
            >
              Synchronizes with Android Room v6 ERP workflows over a shared named Cloud
              Firestore database under strict Firebase Spark (Free) and zero-trust security guardrails.
            </p>
          </div>

          <div className="card" style={{ backgroundColor: "var(--bg-elevated)" }}>
            <div className="card-header" style={{ marginBottom: "10px" }}>
              <div>
                <h2 className="card-title">Firebase Project &amp; Named Database Binding</h2>
                <p className="card-subtitle">Verified target configuration ({firebaseProjectMetadata.projectId})</p>
              </div>
              <span className="status-pill spark">Spark Free</span>
            </div>

            <div style={{ display: "grid", gap: "8px", fontSize: "12.5px" }}>
              <div style={{ display: "flex", justifyContent: "space-between", gap: "12px" }}>
                <span style={{ color: "var(--text-secondary)" }}>Project ID</span>
                <span className="mono">{firebaseProjectMetadata.projectId}</span>
              </div>
              <div style={{ display: "flex", justifyContent: "space-between", gap: "12px" }}>
                <span style={{ color: "var(--text-secondary)" }}>Web App</span>
                <span className="mono">
                  {firebaseProjectMetadata.webAppName} ({firebaseProjectMetadata.appId})
                </span>
              </div>
              <div style={{ display: "flex", justifyContent: "space-between", gap: "12px" }}>
                <span style={{ color: "var(--text-secondary)" }}>Named Firestore DB</span>
                <span className="mono" style={{ textAlign: "right", wordBreak: "break-all" }}>
                  {firebaseProjectMetadata.firestoreDatabaseId}
                </span>
              </div>
              <div style={{ display: "flex", justifyContent: "space-between", gap: "12px" }}>
                <span style={{ color: "var(--text-secondary)" }}>Production Writes</span>
                <span style={{ color: firebaseProjectMetadata.liveSyncEnabled ? "var(--profit-green)" : "var(--amber-pending)", fontWeight: 600 }}>
                  {firebaseProjectMetadata.liveSyncEnabled ? "Live Enabled" : "Guarded (Emulator Writes Active)"}
                </span>
              </div>
            </div>
          </div>
        </section>
      )}

      <section className={isInsideShell ? "" : "login-panel"}>
        <div className={`card ${isInsideShell ? "" : "login-card"}`}>
          <div className="card-header">
            <div>
              <h2 className="card-title" style={{ display: "flex", alignItems: "center", gap: "8px" }}>
                <KeyRound size={18} style={{ color: "var(--gold-primary)" }} />
                Authentication &amp; Access Gate
              </h2>
              <p className="card-subtitle">
                Step 1: Google Identity Sign-In · Step 2: Organization Membership Verification
              </p>
            </div>
          </div>

          {missingEnvVars.length > 0 && (
            <div
              style={{
                padding: "12px 14px",
                borderRadius: "8px",
                backgroundColor: "var(--amber-pending-subtle)",
                border: "1px solid rgba(245, 158, 11, 0.35)",
                marginBottom: "16px",
                fontSize: "12.5px",
                lineHeight: 1.5,
              }}
            >
              <div style={{ display: "flex", alignItems: "center", gap: "8px", fontWeight: 700 }}>
                <AlertTriangle size={15} style={{ color: "var(--amber-pending)" }} />
                Web API Key Pending in Local Environment
              </div>
              <p style={{ margin: "6px 0 0", color: "var(--text-primary)" }}>
                Missing <span className="mono">{missingEnvVars.join(", ")}</span>. Copy{" "}
                <span className="mono">web/.env.example</span> to{" "}
                <span className="mono">web/.env.local</span> and paste your Web API key from
                Firebase Console before signing in.
              </p>
            </div>
          )}

          {authError && (
            <div
              style={{
                padding: "12px 14px",
                borderRadius: "8px",
                backgroundColor: "var(--loss-red-subtle)",
                border: "1px solid rgba(239, 68, 68, 0.35)",
                marginBottom: "16px",
                fontSize: "12.5px",
                color: "var(--text-primary)",
              }}
            >
              <strong>Authentication Notice:</strong> {authError}
            </div>
          )}

          {!isAuthenticated ? (
            <div style={{ display: "flex", flexDirection: "column", gap: "14px" }}>
              <div
                style={{
                  padding: "14px",
                  borderRadius: "8px",
                  backgroundColor: "var(--bg-elevated)",
                  border: "1px solid var(--border-subtle)",
                  fontSize: "12.5px",
                  color: "var(--text-secondary)",
                  lineHeight: 1.55,
                }}
              >
                <strong style={{ color: "var(--text-primary)", display: "block", marginBottom: "4px" }}>
                  Strict Zero-Trust Separation
                </strong>
                Signing in with Google verifies only your identity. It does <strong>not</strong>{" "}
                grant organization membership, administrator privileges, or Firestore read/write
                access.
              </div>

              <button
                type="button"
                className="btn btn-gold"
                style={{ width: "100%", padding: "11px 16px" }}
                disabled={isSigningIn || missingEnvVars.length > 0}
                onClick={() => void signInWithGoogle()}
              >
                <KeyRound size={16} />
                {isSigningIn ? "Signing in with Google..." : "Sign in with Google"}
              </button>

              {!isInsideShell && (
                <button
                  type="button"
                  className="btn"
                  style={{ width: "100%", padding: "10px 16px" }}
                  onClick={onEnterFoundationPreview}
                >
                  Inspect ERP Foundation Shell (Unauthenticated UI Preview)
                  <ArrowRight size={15} />
                </button>
              )}
            </div>
          ) : (
            <div style={{ display: "flex", flexDirection: "column", gap: "14px" }}>
              <div
                style={{
                  padding: "14px",
                  borderRadius: "8px",
                  backgroundColor: "var(--profit-green-subtle)",
                  border: "1px solid rgba(16, 185, 129, 0.35)",
                  fontSize: "13px",
                }}
              >
                <div style={{ display: "flex", alignItems: "center", gap: "8px", fontWeight: 700 }}>
                  <CheckCircle2 size={16} style={{ color: "var(--profit-green)" }} />
                  Layer 1 — Google Authentication Verified
                </div>
                <div style={{ marginTop: "8px", display: "grid", gap: "4px", fontSize: "12px" }}>
                  <div>
                    Name: <strong>{identity.displayName ?? "—"}</strong>
                  </div>
                  <div>
                    Email: <span className="mono">{identity.email ?? "—"}</span>
                  </div>
                  <div>
                    UID: <span className="mono">{identity.uid}</span>
                  </div>
                </div>
              </div>

              <div
                style={{
                  padding: "14px",
                  borderRadius: "8px",
                  backgroundColor:
                    authorization.status === "membership_verified" || authorization.status === "claims_verified"
                      ? "var(--sky-blue-subtle)"
                      : "var(--amber-pending-subtle)",
                  border:
                    authorization.status === "membership_verified" || authorization.status === "claims_verified"
                      ? "1px solid rgba(56, 189, 248, 0.35)"
                      : "1px solid rgba(245, 158, 11, 0.35)",
                  fontSize: "13px",
                }}
              >
                <div style={{ display: "flex", alignItems: "center", gap: "8px", fontWeight: 700 }}>
                  {authorization.status === "membership_verified" || authorization.status === "claims_verified" ? (
                    <ShieldCheck size={16} style={{ color: "var(--sky-blue)" }} />
                  ) : (
                    <ShieldAlert size={16} style={{ color: "var(--amber-pending)" }} />
                  )}
                  Layer 2 — Organization Membership &amp; Role Authorization
                </div>
                <div style={{ marginTop: "8px", display: "grid", gap: "4px", fontSize: "12px" }}>
                  <div>
                    Status:{" "}
                    <strong className="mono">{authorization.status.toUpperCase()}</strong>
                  </div>
                  <div>
                    Verified Org ID:{" "}
                    <span className="mono">{authorization.orgId ?? "None assigned"}</span>
                  </div>
                  <div>
                    Verified Role:{" "}
                    <span className="mono">
                      {authorization.role ?? "None assigned"}
                      {authorization.isRootOwner ? " · ROOT OWNER" : ""}
                    </span>
                  </div>
                  <p style={{ margin: "6px 0 0", color: "var(--text-secondary)", lineHeight: 1.5 }}>
                    {authorization.reason}
                  </p>
                </div>
              </div>

              <div className="action-bar">
                <button
                  type="button"
                  className="btn"
                  onClick={() => void refreshClaimsCheck()}
                >
                  <RefreshCw size={14} />
                  Re-check Membership
                </button>
                {!isInsideShell && (
                  <button
                    type="button"
                    className="btn btn-gold"
                    onClick={onEnterFoundationPreview}
                  >
                    Open ERP Shell
                    <ArrowRight size={14} />
                  </button>
                )}
                <button
                  type="button"
                  className="btn btn-ghost"
                  onClick={() => void signOut()}
                >
                  <LogOut size={14} />
                  Sign Out
                </button>
              </div>
            </div>
          )}

          <div
            style={{
              marginTop: "18px",
              paddingTop: "14px",
              borderTop: "1px solid var(--border-subtle)",
              display: "flex",
              alignItems: "center",
              justifyContent: "space-between",
              gap: "12px",
              fontSize: "11.5px",
              color: "var(--text-muted)",
            }}
          >
            <span style={{ display: "inline-flex", alignItems: "center", gap: "6px" }}>
              <Database size={13} />
              Named DB Exclusive
            </span>
            <span>No Automatic Admin Grants</span>
          </div>
        </div>
      </section>
    </div>
  );
}
