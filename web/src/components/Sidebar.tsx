import {
  BarChart3,
  Boxes,
  Factory,
  FileSpreadsheet,
  KeyRound,
  Landmark,
  Layers,
  LayoutDashboard,
  ReceiptText,
  Settings,
  Users,
  X,
} from "lucide-react";
import { ERP_MODULES } from "../data/erpModules";
import { firebaseProjectMetadata } from "../config/firebase";
import { isEmulatorEnvironment } from "../services/firestoreSyncService";
import type { ErpNavGroup, ErpRouteId } from "../types/erp";

interface SidebarProps {
  readonly activeRoute: ErpRouteId;
  readonly onSelectRoute: (route: ErpRouteId) => void;
  readonly isMobileOpen: boolean;
  readonly onCloseMobile: () => void;
}

const NAV_GROUPS: readonly ErpNavGroup[] = [
  "CORE OPERATIONS",
  "INVENTORY & PRODUCTION",
  "FINANCE & PARTIES",
  "SYSTEM & ACCESS",
];

function renderRouteIcon(route: ErpRouteId) {
  const size = 17;
  switch (route) {
    case "dashboard":
      return <LayoutDashboard size={size} />;
    case "transactions":
      return <ReceiptText size={size} />;
    case "inventory":
      return <Boxes size={size} />;
    case "raw_blocks":
      return <Layers size={size} />;
    case "finished_slabs":
      return <FileSpreadsheet size={size} />;
    case "cutting_production":
      return <Factory size={size} />;
    case "accounts_ledgers":
      return <Landmark size={size} />;
    case "customers_suppliers":
      return <Users size={size} />;
    case "reports":
      return <BarChart3 size={size} />;
    case "settings":
      return <Settings size={size} />;
    case "auth":
      return <KeyRound size={size} />;
  }
}

export function Sidebar({
  activeRoute,
  onSelectRoute,
  isMobileOpen,
  onCloseMobile,
}: SidebarProps) {
  return (
    <aside className={`erp-sidebar ${isMobileOpen ? "open" : ""}`} aria-label="ERP Navigation">
      <div className="sidebar-brand">
        <div className="brand-monogram">SS</div>
        <div style={{ flex: 1, minWidth: 0 }}>
          <p className="brand-title">SALZA STONE</p>
          <p className="brand-subtitle">Web ERP · Firestore Sync</p>
        </div>
        {isMobileOpen && (
          <button
            type="button"
            className="btn icon-btn mobile-menu-btn"
            onClick={onCloseMobile}
            aria-label="Close navigation"
          >
            <X size={16} />
          </button>
        )}
      </div>

      <nav className="sidebar-nav">
        {NAV_GROUPS.map((group) => {
          const items = ERP_MODULES.filter((mod) => mod.group === group);
          return (
            <div key={group}>
              <div className="nav-group-label">{group}</div>
              <div className="nav-group-list">
                {items.map((item) => {
                  const isActive = activeRoute === item.id;
                  return (
                    <button
                      key={item.id}
                      type="button"
                      className={`nav-item ${isActive ? "active" : ""}`}
                      onClick={() => {
                        onSelectRoute(item.id);
                        onCloseMobile();
                      }}
                    >
                      {renderRouteIcon(item.id)}
                      <span>{item.label}</span>
                    </button>
                  );
                })}
              </div>
            </div>
          );
        })}
      </nav>

      <div className="sidebar-footer">
        <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center" }}>
          <span>Firebase Plan</span>
          <strong style={{ color: "var(--profit-green)" }}>Spark (Free)</strong>
        </div>
        <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center" }}>
          <span>Sync Mode</span>
          <strong style={{ color: isEmulatorEnvironment() || firebaseProjectMetadata.liveSyncEnabled ? "var(--profit-green)" : "var(--amber-pending)" }}>
            {isEmulatorEnvironment()
              ? "Emulator Live"
              : firebaseProjectMetadata.liveSyncEnabled
                ? "Live Cloud Sync"
                : "Prod Guarded"}
          </strong>
        </div>
        <div className="mono" style={{ fontSize: "10.5px", color: "var(--text-muted)", wordBreak: "break-all" }}>
          DB: {firebaseProjectMetadata.firestoreDatabaseId}
        </div>
      </div>
    </aside>
  );
}
