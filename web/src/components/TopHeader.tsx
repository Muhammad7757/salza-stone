import {
  AlertTriangle,
  Cloud,
  CloudOff,
  Database,
  Lock,
  LogOut,
  Menu,
  Moon,
  RefreshCw,
  ShieldAlert,
  ShieldCheck,
  Sun,
  UserCheck,
} from "lucide-react";
import { firebaseProjectMetadata } from "../config/firebase";
import { useAuth } from "../context/AuthContext";
import { useErpData } from "../context/ErpDataContext";
import type { ErpModuleDescriptor, ErpRouteId, ErpThemeMode, WebSyncStatus } from "../types/erp";

interface TopHeaderProps {
  readonly activeModule: ErpModuleDescriptor;
  readonly theme: ErpThemeMode;
  readonly onToggleTheme: () => void;
  readonly onOpenMobileMenu: () => void;
  readonly onNavigate: (route: ErpRouteId) => void;
}

function getSyncPillMeta(
  status: WebSyncStatus,
  pendingCount: number,
  conflictCount: number
): { readonly tone: string; readonly label: string } {
  switch (status) {
    case "listening":
      return { tone: "spark", label: "Live Sync · Listening" };
    case "syncing":
      return { tone: "sky", label: "Syncing..." };
    case "offline_queued":
      return {
        tone: "amber",
        label: `Offline Queued (${pendingCount})`,
      };
    case "conflict":
      return {
        tone: "red",
        label: `Sync Conflict (${conflictCount})`,
      };
    case "guarded":
      return {
        tone: "amber",
        label: pendingCount > 0 ? `Guarded · Queued (${pendingCount})` : "Prod Guard Active",
      };
    case "error":
      return {
        tone: "red",
        label: pendingCount > 0 ? `Sync Error (${pendingCount})` : "Sync Error",
      };
    case "idle":
    default:
      return { tone: "", label: "Sync Idle" };
  }
}

export function TopHeader({
  activeModule,
  theme,
  onToggleTheme,
  onOpenMobileMenu,
  onNavigate,
}: TopHeaderProps) {
  const { authStatus, identity, authorization, signOut } = useAuth();
  const {
    syncStatus,
    pendingSyncCount,
    conflictCount,
    lastSyncedAt,
    syncError,
    isSyncing,
    retryPendingSync,
  } = useErpData();

  const syncMeta = getSyncPillMeta(syncStatus, pendingSyncCount, conflictCount);
  const formattedSyncTime = lastSyncedAt
    ? new Date(lastSyncedAt).toLocaleTimeString([], {
        hour: "2-digit",
        minute: "2-digit",
        second: "2-digit",
      })
    : "Never";

  return (
    <header className="erp-header">
      <div className="header-left">
        <button
          type="button"
          className="btn icon-btn mobile-menu-btn"
          onClick={onOpenMobileMenu}
          aria-label="Open navigation menu"
        >
          <Menu size={18} />
        </button>

        <div className="header-title-wrap">
          <h1>{activeModule.label}</h1>
          <p>
            Android Parity Source:{" "}
            <span className="mono">{activeModule.androidSource}</span>
          </p>
        </div>
      </div>

      <div className="header-right">
        <span
          className="status-pill sky"
          title={`Bound to named Firestore DB: ${firebaseProjectMetadata.firestoreDatabaseId}`}
        >
          <Database size={13} />
          Named DB Bound
        </span>

        <span className="status-pill spark">Spark Free Only</span>

        {authStatus === "authenticated" && identity ? (
          <>
            <span
              className={`status-pill ${syncMeta.tone}`}
              title={
                syncError
                  ? `${syncError} · Last sync: ${formattedSyncTime}`
                  : `Last sync: ${formattedSyncTime}`
              }
            >
              {syncStatus === "conflict" || syncStatus === "error" ? (
                <AlertTriangle size={13} />
              ) : syncStatus === "offline_queued" ? (
                <CloudOff size={13} />
              ) : syncStatus === "guarded" ? (
                <Lock size={13} />
              ) : (
                <Cloud size={13} />
              )}
              {syncMeta.label}
            </span>

            {(pendingSyncCount > 0 || conflictCount > 0 || syncStatus === "error") && (
              <button
                type="button"
                className="btn btn-ghost"
                disabled={isSyncing}
                onClick={() => void retryPendingSync()}
                title="Flush or retry queued Web mutations"
              >
                <RefreshCw size={13} />
                {isSyncing ? "Syncing..." : `Retry (${pendingSyncCount + conflictCount})`}
              </button>
            )}

            <button
              type="button"
              className={`status-pill ${
                authorization.status === "membership_verified" || authorization.status === "claims_verified" ? "spark" : "amber"
              }`}
              style={{ cursor: "pointer" }}
              onClick={() => onNavigate("auth")}
              title={authorization.reason}
            >
              {authorization.status === "membership_verified" || authorization.status === "claims_verified" ? (
                <ShieldCheck size={13} />
              ) : (
                <ShieldAlert size={13} />
              )}
              <span>
                {identity.email ?? identity.uid} ·{" "}
                {authorization.status === "membership_verified" || authorization.status === "claims_verified"
                  ? `${authorization.orgId} (${authorization.role}${authorization.isRootOwner ? " · OWNER" : ""})`
                  : "Auth Only · No Org Access"}
              </span>
            </button>

            <button
              type="button"
              className="btn btn-ghost"
              onClick={() => void signOut()}
              title="Sign out of Google session"
            >
              <LogOut size={14} />
              Sign Out
            </button>
          </>
        ) : (
          <button
            type="button"
            className="btn btn-gold"
            onClick={() => onNavigate("auth")}
          >
            <UserCheck size={14} />
            Google Sign-In
          </button>
        )}

        <button
          type="button"
          className="btn icon-btn"
          onClick={onToggleTheme}
          aria-label="Toggle color theme"
          title={`Switch to ${theme === "dark" ? "Light" : "Obsidian Dark"} theme`}
        >
          {theme === "dark" ? <Sun size={16} /> : <Moon size={16} />}
        </button>
      </div>
    </header>
  );
}
