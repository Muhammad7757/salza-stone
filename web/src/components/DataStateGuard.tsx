import type { ReactNode } from "react";
import {
  AlertTriangle,
  Database,
  Lock,
  RefreshCw,
  ShieldAlert,
  ShieldBan,
} from "lucide-react";
import { firebaseProjectMetadata } from "../config/firebase";
import { useAuth } from "../context/AuthContext";
import { useErpData } from "../context/ErpDataContext";
import {
  canAccessModuleRoute,
  canViewFinancialData,
  isAuthorizationVerified,
  isFinancialRoute,
} from "../services/firestoreReadRepository";
import { isEmulatorEnvironment } from "../services/firestoreSyncService";
import type { ErpReadSnapshot, ErpRouteId } from "../types/erp";

interface DataStateGuardProps {
  readonly route: ErpRouteId;
  readonly moduleLabel: string;
  readonly onNavigate: (route: ErpRouteId) => void;
  readonly children: (ctx: {
    readonly snapshot: ErpReadSnapshot;
    readonly showFinancials: boolean;
  }) => ReactNode;
}

export function ModuleToolbar({
  title,
  subtitle,
  showFinancials,
}: {
  readonly title: string;
  readonly subtitle: string;
  readonly showFinancials: boolean;
}) {
  const {
    lastRefreshedAt,
    lastSyncedAt,
    isRefreshing,
    isSyncing,
    syncStatus,
    pendingSyncCount,
    conflictCount,
    syncError,
    refreshSnapshot,
    retryPendingSync,
  } = useErpData();
  const formattedTime = lastRefreshedAt
    ? new Date(lastRefreshedAt).toLocaleTimeString([], {
        hour: "2-digit",
        minute: "2-digit",
        second: "2-digit",
      })
    : "—";
  const formattedSyncTime = lastSyncedAt
    ? new Date(lastSyncedAt).toLocaleTimeString([], {
        hour: "2-digit",
        minute: "2-digit",
        second: "2-digit",
      })
    : "—";

  return (
    <div
      className="card"
      style={{
        padding: "14px 18px",
        display: "flex",
        flexDirection: "column",
        gap: "10px",
      }}
    >
      <div
        style={{
          display: "flex",
          alignItems: "center",
          justifyContent: "space-between",
          gap: "12px",
          flexWrap: "wrap",
        }}
      >
        <div>
          <div style={{ fontWeight: 700, fontSize: "14.5px" }}>{title}</div>
          <div style={{ fontSize: "12px", color: "var(--text-secondary)", marginTop: "2px" }}>
            {subtitle} · Last snapshot: <span className="mono">{formattedTime}</span> · Last sync:{" "}
            <span className="mono">{formattedSyncTime}</span>
          </div>
        </div>
        <div className="action-bar">
          <span className="status-pill sky">
            <Database size={12} />
            {isEmulatorEnvironment() ? "Firestore Emulator Sync" : "Cloud Firestore"}
          </span>
          {!showFinancials && (
            <span className="status-pill amber">
              <ShieldBan size={12} />
              Operational View Only
            </span>
          )}
          <span
            className={`status-pill ${
              conflictCount > 0
                ? "red"
                : pendingSyncCount > 0 || syncStatus === "guarded"
                  ? "amber"
                  : syncStatus === "listening"
                    ? "spark"
                    : ""
            }`}
          >
            <Lock size={12} />
            {isEmulatorEnvironment()
              ? conflictCount > 0
                ? `Emulator · ${conflictCount} Conflict`
                : pendingSyncCount > 0
                  ? `Emulator · ${pendingSyncCount} Queued`
                  : "Emulator Two-Way Active"
              : firebaseProjectMetadata.liveSyncEnabled
                ? conflictCount > 0
                  ? `Live Sync · ${conflictCount} Conflict`
                  : pendingSyncCount > 0
                    ? `Live Sync · ${pendingSyncCount} Queued`
                    : "Live Writes Active"
                : pendingSyncCount > 0
                  ? `Prod Guarded · ${pendingSyncCount} Queued`
                  : "Prod Writes Guarded"}
          </span>
          {(pendingSyncCount > 0 || conflictCount > 0) && (
            <button
              type="button"
              className="btn btn-ghost"
              disabled={isSyncing}
              onClick={() => void retryPendingSync()}
            >
              <RefreshCw size={14} />
              {isSyncing ? "Syncing..." : `Sync Now (${pendingSyncCount + conflictCount})`}
            </button>
          )}
          <button
            type="button"
            className="btn btn-gold"
            disabled={isRefreshing}
            onClick={() => void refreshSnapshot()}
          >
            <RefreshCw size={14} />
            {isRefreshing ? "Refreshing..." : "Refresh Snapshot"}
          </button>
        </div>
      </div>
      {syncError && (
        <div
          style={{
            fontSize: "12px",
            color: conflictCount > 0 ? "var(--loss-red)" : "var(--amber-pending)",
            display: "flex",
            alignItems: "center",
            gap: "6px",
          }}
        >
          <AlertTriangle size={13} />
          <span>{syncError}</span>
        </div>
      )}
    </div>
  );
}

export function DataStateGuard({
  route,
  moduleLabel,
  onNavigate,
  children,
}: DataStateGuardProps) {
  const { authStatus, authorization } = useAuth();
  const { loadStatus, snapshot, error, isRefreshing, refreshSnapshot } = useErpData();

  if (authStatus !== "authenticated" || !isAuthorizationVerified(authorization)) {
    return (
      <div className="card">
        <div className="card-header">
          <div>
            <h2 className="card-title" style={{ display: "flex", alignItems: "center", gap: "8px" }}>
              <ShieldAlert size={18} style={{ color: "var(--amber-pending)" }} />
              {moduleLabel} — Organization Verification Required
            </h2>
            <p className="card-subtitle">
              Firestore reads are strictly blocked until Google Sign-In and{" "}
              <span className="mono">salza_hq</span> membership are verified.
            </p>
          </div>
          <span className="status-pill amber">Access Blocked</span>
        </div>
        <p style={{ fontSize: "13px", color: "var(--text-secondary)", lineHeight: 1.6, margin: "0 0 14px" }}>
          Current Auth Status: <span className="mono">{authStatus}</span> · Org Status:{" "}
          <span className="mono">{authorization.status}</span>.{" "}
          {authorization.reason}
        </p>
        <div className="action-bar">
          <button type="button" className="btn btn-gold" onClick={() => onNavigate("auth")}>
            Open Auth &amp; Membership Gate
          </button>
        </div>
      </div>
    );
  }

  if (!canAccessModuleRoute(authorization, route)) {
    return (
      <div className="card">
        <div className="card-header">
          <div>
            <h2 className="card-title" style={{ display: "flex", alignItems: "center", gap: "8px" }}>
              <ShieldBan size={18} style={{ color: "var(--loss-red)" }} />
              {moduleLabel} — Restricted Financial Module
            </h2>
            <p className="card-subtitle">
              Role <span className="mono">{authorization.role}</span> does not have permission to view financial ledgers, valuations, or party balances.
            </p>
          </div>
          <span className="status-pill red">Role Restricted</span>
        </div>
        <p style={{ fontSize: "13px", color: "var(--text-secondary)", lineHeight: 1.6, margin: "0 0 14px" }}>
          Per SALZA STONE Firestore security rules, financial collections (
          <span className="mono">accounts</span>, <span className="mono">transactions</span>,{" "}
          <span className="mono">journal_entries</span>, <span className="mono">journal_lines</span>,{" "}
          and companion financial valuations) are strictly limited to{" "}
          <strong>ADMIN</strong> and <strong>MANAGER</strong> roles. As <strong>STAFF</strong>, you can access{" "}
          Inventory, Raw Blocks (operational), Finished Slabs (operational), and Cutting &amp; Production.
        </p>
        <div className="action-bar">
          <button type="button" className="btn btn-gold" onClick={() => onNavigate("raw_blocks")}>
            Open Raw Blocks (Operational)
          </button>
          <button type="button" className="btn" onClick={() => onNavigate("cutting_production")}>
            Open Cutting &amp; Production
          </button>
        </div>
      </div>
    );
  }

  if (loadStatus === "loading" || (loadStatus === "idle" && !snapshot)) {
    return (
      <div className="card" style={{ padding: "36px 24px", textAlign: "center" }}>
        <div style={{ fontWeight: 700, fontSize: "15px", marginBottom: "6px" }}>
          Loading {moduleLabel} from Cloud Firestore...
        </div>
        <div style={{ fontSize: "12.5px", color: "var(--text-secondary)" }}>
          Executing read-only <span className="mono">getDocs</span> queries on{" "}
          <span className="mono">organizations/salza_hq</span> (named DB only).
        </div>
      </div>
    );
  }

  if (loadStatus === "permission_denied" || loadStatus === "error" || loadStatus === "unauthorized") {
    return (
      <div className="card">
        <div className="card-header">
          <div>
            <h2 className="card-title" style={{ display: "flex", alignItems: "center", gap: "8px" }}>
              <AlertTriangle size={18} style={{ color: "var(--loss-red)" }} />
              {moduleLabel} — {loadStatus === "permission_denied" ? "Firestore Permission Denied" : "Unable to Load Firestore Snapshot"}
            </h2>
            <p className="card-subtitle">
              Error Code: <span className="mono">{error?.code ?? "unknown"}</span>
            </p>
          </div>
          <span className="status-pill red">
            {loadStatus === "permission_denied" ? "Permission Denied" : "Read Error"}
          </span>
        </div>
        <p style={{ fontSize: "13px", color: "var(--text-secondary)", lineHeight: 1.6, margin: "0 0 14px" }}>
          {error?.message ?? "An error occurred while reading from Firestore."}
        </p>
        <div className="action-bar">
          <button
            type="button"
            className="btn btn-gold"
            disabled={isRefreshing}
            onClick={() => void refreshSnapshot()}
          >
            <RefreshCw size={14} />
            {isRefreshing ? "Retrying..." : "Retry Read-Only Fetch"}
          </button>
        </div>
      </div>
    );
  }

  if (!snapshot) {
    return null;
  }

  const showFinancials =
    snapshot.includesFinancials &&
    canViewFinancialData(authorization.role) &&
    (!isFinancialRoute(route) || canViewFinancialData(authorization.role));

  return <>{children({ snapshot, showFinancials })}</>;
}
