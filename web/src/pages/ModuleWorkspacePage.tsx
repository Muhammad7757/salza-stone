import type { ErpRouteId, ErpThemeMode } from "../types/erp";
import { AccountsLedgersPage } from "./AccountsLedgersPage";
import { CustomersSuppliersPage } from "./CustomersSuppliersPage";
import { CuttingProductionPage } from "./CuttingProductionPage";
import { DashboardPage } from "./DashboardPage";
import { FinishedSlabsPage } from "./FinishedSlabsPage";
import { InventoryPage } from "./InventoryPage";
import { LoginPage } from "./LoginPage";
import { RawBlocksPage } from "./RawBlocksPage";
import { ReportsPage } from "./ReportsPage";
import { SettingsPage } from "./SettingsPage";
import { TransactionsPage } from "./TransactionsPage";

interface ModuleWorkspacePageProps {
  readonly route: ErpRouteId;
  readonly onNavigate: (route: ErpRouteId) => void;
  readonly theme: ErpThemeMode;
  readonly onSelectTheme: (theme: ErpThemeMode) => void;
}

export function ModuleWorkspacePage({
  route,
  onNavigate,
  theme,
  onSelectTheme,
}: ModuleWorkspacePageProps) {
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
    return (
      <SettingsPage
        onNavigate={onNavigate}
        theme={theme}
        onSelectTheme={onSelectTheme}
      />
    );
  }

  return <DashboardPage onNavigate={onNavigate} />;
}
