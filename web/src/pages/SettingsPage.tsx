import { useMemo, useState } from "react";
import {
  AlertTriangle,
  ArrowUpRight,
  CheckCircle2,
  ChevronDown,
  ChevronUp,
  Cloud,
  CloudOff,
  Database,
  KeyRound,
  Layers,
  Lock,
  LogOut,
  Moon,
  Palette,
  RefreshCw,
  Search,
  ServerCog,
  ShieldAlert,
  ShieldCheck,
  ShoppingBag,
  Sun,
  X,
} from "lucide-react";
import { HistoricalMigrationPanel } from "../components/HistoricalMigrationPanel";
import { firebaseProjectMetadata, firebaseRuntime } from "../config/firebase";
import { useAuth } from "../context/AuthContext";
import { useErpData } from "../context/ErpDataContext";
import { isAuthorizationVerified } from "../services/firestoreReadRepository";
import { isEmulatorEnvironment } from "../services/firestoreSyncService";
import type { ErpRouteId, ErpThemeMode, WebSyncStatus } from "../types/erp";
import {
  buildDefaultExpandedSettingsState,
  filterSettingsCategories,
  setAllSettingsExpanded,
  type SettingsCategoryId,
} from "../utils/settingsCatalog";

interface SettingsPageProps {
  readonly onNavigate: (route: ErpRouteId) => void;
  readonly theme: ErpThemeMode;
  readonly onSelectTheme: (theme: ErpThemeMode) => void;
}

function getSyncBadgeMeta(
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
      return { tone: "amber", label: `Offline Queued (${pendingCount})` };
    case "conflict":
      return { tone: "red", label: `Sync Conflict (${conflictCount})` };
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

export function SettingsPage({
  onNavigate,
  theme,
  onSelectTheme,
}: SettingsPageProps) {
  const {
    authStatus,
    identity,
    authorization,
    missingEnvVars,
    signOut,
    refreshClaimsCheck,
  } = useAuth();
  const {
    slabProductionMode,
    slabSaleMode,
    setSlabProductionMode,
    setSlabSaleMode,
    syncStatus,
    pendingSyncCount,
    conflictCount,
    lastSyncedAt,
    syncError,
    isSyncing,
    retryPendingSync,
    refreshSnapshot,
    isRefreshing,
  } = useErpData();

  const [searchQuery, setSearchQuery] = useState("");
  const [expandedMap, setExpandedMap] = useState<Record<SettingsCategoryId, boolean>>(
    buildDefaultExpandedSettingsState
  );

  const isVerifiedMember =
    authStatus === "authenticated" && isAuthorizationVerified(authorization);
  const emulatorActive = isEmulatorEnvironment();
  const syncBadge = getSyncBadgeMeta(syncStatus, pendingSyncCount, conflictCount);
  const formattedLastSync = lastSyncedAt
    ? new Date(lastSyncedAt).toLocaleTimeString([], {
        hour: "2-digit",
        minute: "2-digit",
        second: "2-digit",
      })
    : "Not synced yet";

  const configRows = useMemo(
    () => [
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
        status: "Bound Exclusively",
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
    ],
    [authStatus, authorization.status, missingEnvVars]
  );

  const extraSearchTextByCategory = useMemo(
    () => ({
      workflows: `${slabProductionMode} ${slabSaleMode}`,
      appearance: `${theme} dark obsidian light business`,
      account_sync: `${identity?.email ?? ""} ${authorization.role ?? ""} ${authorization.orgId ?? ""} ${syncBadge.label}`,
      migration: "historical backup json 533 667",
      diagnostics: configRows.map((r) => `${r.key} ${r.value} ${r.status}`).join(" "),
    }),
    [
      authorization.orgId,
      authorization.role,
      configRows,
      identity?.email,
      slabProductionMode,
      slabSaleMode,
      syncBadge.label,
      theme,
    ]
  );

  const filteredCategories = useMemo(
    () => filterSettingsCategories(searchQuery, extraSearchTextByCategory),
    [extraSearchTextByCategory, searchQuery]
  );

  const isSearching = searchQuery.trim().length > 0;

  const toggleCategory = (id: SettingsCategoryId) => {
    setExpandedMap((prev) => ({ ...prev, [id]: !prev[id] }));
  };

  const renderCategoryIcon = (id: SettingsCategoryId) => {
    switch (id) {
      case "workflows":
        return <Layers size={17} style={{ color: "var(--gold-primary)", flexShrink: 0 }} />;
      case "appearance":
        return <Palette size={17} style={{ color: "var(--gold-primary)", flexShrink: 0 }} />;
      case "account_sync":
        return <Cloud size={17} style={{ color: "var(--sky-blue)", flexShrink: 0 }} />;
      case "migration":
        return <Database size={17} style={{ color: "var(--gold-primary)", flexShrink: 0 }} />;
      case "diagnostics":
        return <ServerCog size={17} style={{ color: "var(--text-secondary)", flexShrink: 0 }} />;
    }
  };

  const renderCategorySummaryPill = (id: SettingsCategoryId) => {
    switch (id) {
      case "workflows":
        return (
          <span className="status-pill spark">
            Prod: {slabProductionMode === "AGGREGATE" ? "Aggregate" : "Dimension"} · Sale:{" "}
            {slabSaleMode === "AGGREGATE" ? "Aggregate" : "Dimension"}
          </span>
        );
      case "appearance":
        return (
          <span className="status-pill">
            {theme === "dark" ? "Obsidian Dark" : "Business Light"}
          </span>
        );
      case "account_sync":
        return (
          <span className={`status-pill ${syncBadge.tone}`}>
            {syncBadge.label}
          </span>
        );
      case "migration":
        return (
          <span className={`status-pill ${authorization.isRootOwner ? "spark" : "amber"}`}>
            {authorization.isRootOwner ? "Root Owner" : "Owner Only"}
          </span>
        );
      case "diagnostics":
        return (
          <span className="status-pill spark">
            {configRows.length} Bindings · Spark Free
          </span>
        );
    }
  };

  return (
    <div className="settings-page" data-testid="settings_page">
      {/* Compact Sticky Search & Expand Controls */}
      <div className="card settings-toolbar-card">
        <div className="settings-toolbar">
          <div className="settings-search-wrap">
            <Search size={15} className="settings-search-icon" aria-hidden="true" />
            <input
              type="search"
              className="erp-input settings-search-input"
              data-testid="settings_search_input"
              placeholder="Search settings (e.g. aggregate, theme, sync, retry, backup, firebase)..."
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              aria-label="Search settings"
            />
            {isSearching && (
              <button
                type="button"
                className="settings-search-clear"
                data-testid="settings_search_clear"
                onClick={() => setSearchQuery("")}
                aria-label="Clear settings search"
              >
                <X size={14} />
              </button>
            )}
          </div>

          <div className="settings-toolbar-actions">
            <button
              type="button"
              className="btn"
              data-testid="settings_expand_all_btn"
              onClick={() => setExpandedMap(setAllSettingsExpanded(true))}
              disabled={isSearching}
            >
              Expand All
            </button>
            <button
              type="button"
              className="btn"
              data-testid="settings_collapse_all_btn"
              onClick={() => setExpandedMap(setAllSettingsExpanded(false))}
              disabled={isSearching}
            >
              Collapse All
            </button>
          </div>
        </div>

        <div className="settings-meta-strip">
          <span className={`status-pill ${isVerifiedMember ? "spark" : "amber"}`}>
            {isVerifiedMember ? <ShieldCheck size={13} /> : <ShieldAlert size={13} />}
            {isVerifiedMember
              ? `${authorization.orgId} · ${authorization.role}${authorization.isRootOwner ? " (Owner)" : ""}`
              : "Preview / Sign-In Required for Cloud Writes"}
          </span>
          <span className={`status-pill ${syncBadge.tone}`}>{syncBadge.label}</span>
          {(pendingSyncCount > 0 || conflictCount > 0) && (
            <button
              type="button"
              className="btn btn-gold"
              style={{ padding: "5px 10px", fontSize: "11.5px" }}
              disabled={!isVerifiedMember || isSyncing}
              onClick={() => void retryPendingSync()}
            >
              <RefreshCw size={12} className={isSyncing ? "spin" : undefined} />
              {isSyncing ? "Syncing..." : `Retry Queue (${pendingSyncCount + conflictCount})`}
            </button>
          )}
        </div>
      </div>

      {filteredCategories.length === 0 ? (
        <div className="card" data-testid="settings_empty_search" style={{ textAlign: "center", padding: "32px 20px" }}>
          <p style={{ margin: "0 0 12px", color: "var(--text-secondary)", fontSize: "13.5px" }}>
            No settings matched <strong>&ldquo;{searchQuery.trim()}&rdquo;</strong>.
          </p>
          <button type="button" className="btn" onClick={() => setSearchQuery("")}>
            Clear Search
          </button>
        </div>
      ) : (
        <div className="settings-accordion-list">
          {filteredCategories.map((cat) => {
            const isOpen = isSearching ? true : expandedMap[cat.id];
            return (
              <section
                key={cat.id}
                className="card settings-category-card"
                data-testid={`settings_cat_${cat.id}`}
              >
                <button
                  type="button"
                  className="settings-accordion-header"
                  data-testid={`settings_toggle_${cat.id}`}
                  aria-expanded={isOpen}
                  onClick={() => toggleCategory(cat.id)}
                >
                  <div className="settings-accordion-title-wrap">
                    <div className="settings-accordion-title-row">
                      {renderCategoryIcon(cat.id)}
                      <h2 className="card-title">{cat.title}</h2>
                    </div>
                    <p className="card-subtitle">{cat.subtitle}</p>
                  </div>

                  <div className="settings-accordion-right">
                    {renderCategorySummaryPill(cat.id)}
                    <span className="settings-chevron" aria-hidden="true">
                      {isOpen ? <ChevronUp size={18} /> : <ChevronDown size={18} />}
                    </span>
                  </div>
                </button>

                {isOpen && (
                  <div className="settings-accordion-body">
                    {cat.id === "workflows" && (
                      <div data-testid="workflow_modes_settings_card" style={{ display: "flex", flexDirection: "column", gap: "12px" }}>
                        <div className="settings-note-bar">
                          <span className="status-pill sky">Saved on This Browser · Android Workflow Parity</span>
                          <span style={{ fontSize: "12px", color: "var(--text-secondary)" }}>
                            Existing dimension records, historical accounting entries, and Room v6 sync payloads remain preserved across mode switches.
                          </span>
                        </div>

                        <div className="split-grid-2">
                          <div className="settings-subpanel">
                            <div style={{ display: "flex", alignItems: "center", gap: "8px", fontWeight: 700, fontSize: "13.5px" }}>
                              <Layers size={15} style={{ color: "var(--gold-primary)" }} />
                              1. Finished Slab Production
                            </div>
                            <div style={{ fontSize: "12px", color: "var(--text-secondary)", lineHeight: 1.5 }}>
                              <strong>Dimension Mode:</strong> Enter each slab lot&apos;s length and standard width; sqft calculates automatically.
                              <br />
                              <strong>Aggregate Sqft Mode:</strong> Select block, enter total number of slabs and total produced sqft directly.
                            </div>
                            <div className="settings-btn-row">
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

                          <div className="settings-subpanel">
                            <div style={{ display: "flex", alignItems: "center", gap: "8px", fontWeight: 700, fontSize: "13.5px" }}>
                              <ShoppingBag size={15} style={{ color: "var(--gold-primary)" }} />
                              2. Finished Slab Sale
                            </div>
                            <div style={{ fontSize: "12px", color: "var(--text-secondary)", lineHeight: 1.5 }}>
                              <strong>Existing Mode:</strong> Select individual slab lots and specify sold sqft per lot.
                              <br />
                              <strong>Aggregate Sqft Mode:</strong> Select finished stock (supports <strong>+ Add Line</strong> for multi-stock invoices), enter sqft sold, rate per sqft, and customer.
                            </div>
                            <div className="settings-btn-row">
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
                    )}

                    {cat.id === "appearance" && (
                      <div className="split-grid-2">
                        <div className="settings-subpanel">
                          <div style={{ display: "flex", alignItems: "center", gap: "8px", fontWeight: 700, fontSize: "13.5px" }}>
                            {theme === "dark" ? (
                              <Moon size={15} style={{ color: "var(--gold-primary)" }} />
                            ) : (
                              <Sun size={15} style={{ color: "var(--gold-primary)" }} />
                            )}
                            Color Theme Preference
                          </div>
                          <div style={{ fontSize: "12px", color: "var(--text-secondary)" }}>
                            Persisted automatically across reloads and synchronized with the header theme toggle.
                          </div>
                          <div className="settings-btn-row">
                            <button
                              type="button"
                              data-testid="settings_theme_dark"
                              className={theme === "dark" ? "btn btn-primary" : "btn"}
                              onClick={() => onSelectTheme("dark")}
                            >
                              <Moon size={14} />
                              Obsidian Dark {theme === "dark" ? "✓" : ""}
                            </button>
                            <button
                              type="button"
                              data-testid="settings_theme_light"
                              className={theme === "light" ? "btn btn-primary" : "btn"}
                              onClick={() => onSelectTheme("light")}
                            >
                              <Sun size={14} />
                              Business Light {theme === "light" ? "✓" : ""}
                            </button>
                          </div>
                        </div>

                        <div className="settings-subpanel">
                          <div style={{ fontWeight: 700, fontSize: "13.5px" }}>
                            Workspace &amp; Master Catalog Shortcuts
                          </div>
                          <div style={{ fontSize: "12px", color: "var(--text-secondary)" }}>
                            Manage stone color swatches and standard slab widths in Inventory, or review vouchers &amp; print invoices.
                          </div>
                          <div className="settings-btn-row">
                            <button
                              type="button"
                              className="btn"
                              onClick={() => onNavigate("inventory")}
                            >
                              Stone Colors &amp; Slab Widths
                              <ArrowUpRight size={14} style={{ color: "var(--gold-primary)" }} />
                            </button>
                            <button
                              type="button"
                              className="btn"
                              onClick={() => onNavigate("transactions")}
                            >
                              Vouchers &amp; Invoices
                              <ArrowUpRight size={14} style={{ color: "var(--gold-primary)" }} />
                            </button>
                          </div>
                        </div>
                      </div>
                    )}

                    {cat.id === "account_sync" && (
                      <div style={{ display: "flex", flexDirection: "column", gap: "14px" }}>
                        <div className="split-grid-2">
                          <div className="settings-subpanel">
                            <div style={{ display: "flex", alignItems: "center", gap: "8px", fontWeight: 700, fontSize: "13.5px" }}>
                              <KeyRound size={15} style={{ color: "var(--gold-primary)" }} />
                              Signed-In Account &amp; Organization Role
                            </div>
                            <div className="settings-kv-mini">
                              <div>
                                <span>Account</span>
                                <strong className="mono">
                                  {identity ? identity.email ?? identity.uid : "Not signed in"}
                                </strong>
                              </div>
                              <div>
                                <span>Organization</span>
                                <strong className="mono">{authorization.orgId ?? "None verified"}</strong>
                              </div>
                              <div>
                                <span>Role &amp; State</span>
                                <strong className="mono">
                                  {authorization.role ?? "GUEST"}
                                  {authorization.isRootOwner ? " · ROOT OWNER" : ""} ({authorization.status})
                                </strong>
                              </div>
                            </div>
                            <div style={{ fontSize: "11.5px", color: "var(--text-secondary)" }}>
                              {authorization.reason}
                            </div>
                            <div className="settings-btn-row">
                              {authStatus === "authenticated" ? (
                                <>
                                  <button
                                    type="button"
                                    className="btn"
                                    onClick={() => void refreshClaimsCheck()}
                                  >
                                    <RefreshCw size={13} />
                                    Refresh Claims
                                  </button>
                                  <button
                                    type="button"
                                    className="btn"
                                    onClick={() => onNavigate("auth")}
                                  >
                                    Auth Screen
                                    <ArrowUpRight size={13} />
                                  </button>
                                  <button
                                    type="button"
                                    className="btn"
                                    onClick={() => void signOut()}
                                  >
                                    <LogOut size={13} />
                                    Sign Out
                                  </button>
                                </>
                              ) : (
                                <button
                                  type="button"
                                  className="btn btn-gold"
                                  onClick={() => onNavigate("auth")}
                                >
                                  Google Sign-In
                                  <ArrowUpRight size={13} />
                                </button>
                              )}
                            </div>
                          </div>

                          <div className="settings-subpanel">
                            <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", gap: "8px", flexWrap: "wrap" }}>
                              <span style={{ display: "inline-flex", alignItems: "center", gap: "8px", fontWeight: 700, fontSize: "13.5px" }}>
                                {syncStatus === "offline_queued" ? (
                                  <CloudOff size={15} style={{ color: "var(--amber-pending)" }} />
                                ) : syncStatus === "conflict" || syncStatus === "error" ? (
                                  <AlertTriangle size={15} style={{ color: "var(--loss-red)" }} />
                                ) : (
                                  <Cloud size={15} style={{ color: "var(--sky-blue)" }} />
                                )}
                                Two-Way Cloud Sync &amp; Offline Queue
                              </span>
                              <span className={`status-pill ${syncBadge.tone}`}>{syncBadge.label}</span>
                            </div>

                            <div className="settings-kv-mini">
                              <div>
                                <span>Last Synced</span>
                                <strong className="mono">{formattedLastSync}</strong>
                              </div>
                              <div>
                                <span>Pending Queue</span>
                                <strong className="mono">{pendingSyncCount}</strong>
                              </div>
                              <div>
                                <span>Conflicts</span>
                                <strong className="mono">{conflictCount}</strong>
                              </div>
                            </div>

                            {syncError && (
                              <div style={{ fontSize: "12px", color: "var(--loss-red)", fontWeight: 600 }}>
                                {syncError}
                              </div>
                            )}

                            <div className="settings-btn-row">
                              <button
                                type="button"
                                className="btn btn-primary"
                                data-testid="settings_retry_sync_btn"
                                disabled={!isVerifiedMember || isSyncing}
                                onClick={() => void retryPendingSync()}
                              >
                                <RefreshCw size={13} className={isSyncing ? "spin" : undefined} />
                                {isSyncing
                                  ? "Syncing..."
                                  : pendingSyncCount + conflictCount > 0
                                    ? `Retry Pending Sync (${pendingSyncCount + conflictCount})`
                                    : "Retry / Check Pending Sync"}
                              </button>
                              <button
                                type="button"
                                className="btn"
                                data-testid="settings_refresh_snapshot_btn"
                                disabled={!isVerifiedMember || isRefreshing}
                                onClick={() => void refreshSnapshot()}
                              >
                                <RefreshCw size={13} className={isRefreshing ? "spin" : undefined} />
                                {isRefreshing ? "Refreshing..." : "Refresh Snapshot"}
                              </button>
                            </div>
                          </div>
                        </div>

                        <div className="settings-subpanel">
                          <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", gap: "8px", flexWrap: "wrap", marginBottom: "4px" }}>
                            <strong style={{ fontSize: "13px" }}>Security &amp; Data Protection Guarantees</strong>
                            <div className="action-bar">
                              <span className="status-pill sky">
                                <Database size={13} />
                                {emulatorActive
                                  ? "Emulator Two-Way Active"
                                  : firebaseProjectMetadata.liveSyncEnabled
                                    ? "Live Sync Active"
                                    : "Read-Only Snapshot"}
                              </span>
                              <span className={`status-pill ${firebaseProjectMetadata.liveSyncEnabled ? "spark" : "amber"}`}>
                                <Lock size={13} />
                                Production Writes: {firebaseProjectMetadata.liveSyncEnabled ? "Enabled" : "Guarded"}
                              </span>
                            </div>
                          </div>
                          <ul className="checklist">
                            <li>
                              <CheckCircle2 size={15} style={{ color: "var(--profit-green)", flexShrink: 0 }} />
                              <span>Android Room v6 database syncs via persistent offline WorkManager queue.</span>
                            </li>
                            <li>
                              <CheckCircle2 size={15} style={{ color: "var(--profit-green)", flexShrink: 0 }} />
                              <span>
                                {emulatorActive
                                  ? "Emulator mode detected: two-way writes & snapshot listeners active cleanly."
                                  : firebaseProjectMetadata.liveSyncEnabled
                                    ? "Live two-way cloud sync active on named Cloud Firestore DB."
                                    : "Production write guard active: liveSyncEnabled remains false until cutover."}
                              </span>
                            </li>
                            <li>
                              <CheckCircle2 size={15} style={{ color: "var(--profit-green)", flexShrink: 0 }} />
                              <span>Role-based masking prevents financial exposure to STAFF or unverified users.</span>
                            </li>
                          </ul>
                        </div>
                      </div>
                    )}

                    {cat.id === "migration" && <HistoricalMigrationPanel />}

                    {cat.id === "diagnostics" && (
                      <div style={{ display: "flex", flexDirection: "column", gap: "12px" }}>
                        <div className="settings-note-bar">
                          <span className="status-pill spark">
                            <ShieldCheck size={13} />
                            Spark Free Only
                          </span>
                          <span style={{ fontSize: "12px", color: "var(--text-secondary)" }}>
                            Read-only project bindings &amp; named database invariants for{" "}
                            <span className="mono">{firebaseProjectMetadata.projectId}</span>
                          </span>
                        </div>

                        <div className="settings-kv-list" data-testid="settings_diagnostics_list">
                          {configRows.map((row) => (
                            <div key={row.key} className="settings-kv-row">
                              <div className="settings-kv-key">{row.key}</div>
                              <div className="settings-kv-val mono">{row.value}</div>
                              <div className="settings-kv-status">
                                <span className="code-chip">{row.status}</span>
                              </div>
                            </div>
                          ))}
                        </div>
                      </div>
                    )}
                  </div>
                )}
              </section>
            );
          })}
        </div>
      )}
    </div>
  );
}
