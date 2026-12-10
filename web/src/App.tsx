import { useEffect, useState } from "react";
import { Database, ShieldAlert } from "lucide-react";
import { AuthProvider, useAuth } from "./context/AuthContext";
import { ErpDataProvider } from "./context/ErpDataContext";
import { firebaseProjectMetadata } from "./config/firebase";
import { getModuleById } from "./data/erpModules";
import {
  loadThemePreference,
  saveThemePreference,
  subscribeThemePreference,
} from "./services/erpPreferences";
import { isAuthorizationVerified } from "./services/firestoreReadRepository";
import { isEmulatorEnvironment } from "./services/firestoreSyncService";
import { Sidebar } from "./components/Sidebar";
import { TopHeader } from "./components/TopHeader";
import { LoginPage } from "./pages/LoginPage";
import { ModuleWorkspacePage } from "./pages/ModuleWorkspacePage";
import type { ErpRouteId, ErpThemeMode } from "./types/erp";

function ErpWorkspaceApp() {
  const { authStatus, authorization } = useAuth();
  const [hasEnteredShell, setHasEnteredShell] = useState(false);
  const [activeRoute, setActiveRoute] = useState<ErpRouteId>("dashboard");
  const [theme, setTheme] = useState<ErpThemeMode>(() => loadThemePreference());
  const [isMobileMenuOpen, setIsMobileMenuOpen] = useState(false);

  useEffect(() => {
    document.documentElement.setAttribute("data-theme", theme);
  }, [theme]);

  useEffect(() => {
    return subscribeThemePreference((nextTheme) => {
      setTheme(nextTheme);
    });
  }, []);

  const handleSelectTheme = (nextTheme: ErpThemeMode) => {
    setTheme(saveThemePreference(nextTheme));
  };

  if (!hasEnteredShell && authStatus !== "authenticated") {
    return (
      <LoginPage
        onEnterFoundationPreview={() => {
          setHasEnteredShell(true);
          setActiveRoute("dashboard");
        }}
      />
    );
  }

  const activeModule = getModuleById(activeRoute);
  const isVerifiedMember =
    authStatus === "authenticated" && isAuthorizationVerified(authorization);

  return (
    <div className="erp-shell">
      <Sidebar
        activeRoute={activeRoute}
        onSelectRoute={setActiveRoute}
        isMobileOpen={isMobileMenuOpen}
        onCloseMobile={() => setIsMobileMenuOpen(false)}
      />

      <div className="erp-main">
        <TopHeader
          activeModule={activeModule}
          theme={theme}
          onToggleTheme={() => handleSelectTheme(theme === "dark" ? "light" : "dark")}
          onOpenMobileMenu={() => setIsMobileMenuOpen(true)}
          onNavigate={setActiveRoute}
        />

        <div
          className="guardrail-banner"
          role="status"
          style={
            isVerifiedMember
              ? {
                  backgroundColor: "var(--sky-blue-subtle)",
                  borderColor: "rgba(56, 189, 248, 0.35)",
                }
              : undefined
          }
        >
          <div className="guardrail-banner-text">
            {isVerifiedMember ? (
              <Database size={16} style={{ color: "var(--sky-blue)", flexShrink: 0 }} />
            ) : (
              <ShieldAlert size={16} style={{ color: "var(--amber-pending)", flexShrink: 0 }} />
            )}
            <span>
              <strong>
                {isEmulatorEnvironment() || firebaseProjectMetadata.liveSyncEnabled
                  ? "Two-Way Cloud Sync:"
                  : "Read-Only Cloud Snapshot:"}
              </strong>{" "}
              {isVerifiedMember
                ? isEmulatorEnvironment()
                  ? `Verified ${authorization.role} two-way sync active on salza_hq (Firestore Emulator writes enabled; production writes guarded).`
                  : firebaseProjectMetadata.liveSyncEnabled
                    ? `Verified ${authorization.role} two-way live sync active on salza_hq.`
                    : `Verified ${authorization.role} read-only snapshot active on salza_hq (Live Sync & production writes disabled).`
                : authStatus === "authenticated"
                  ? `Google Auth verified; organization access is ${authorization.status} (Firestore data reads blocked).`
                  : "Unauthenticated preview: Firestore data reads & writes remain blocked."}
            </span>
          </div>
          {authStatus !== "authenticated" && (
            <button
              type="button"
              className="btn"
              onClick={() => {
                setHasEnteredShell(false);
              }}
            >
              Return to Sign-In Screen
            </button>
          )}
        </div>

        <main className="erp-content">
          <ModuleWorkspacePage
            route={activeRoute}
            onNavigate={setActiveRoute}
            theme={theme}
            onSelectTheme={handleSelectTheme}
          />
        </main>
      </div>
    </div>
  );
}

export function App() {
  return (
    <AuthProvider>
      <ErpDataProvider>
        <ErpWorkspaceApp />
      </ErpDataProvider>
    </AuthProvider>
  );
}

export default App;
