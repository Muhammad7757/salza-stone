export type SlabWorkflowMode = "DIMENSION" | "AGGREGATE";

export interface ErpWebModePreferences {
  readonly slabProductionMode: SlabWorkflowMode;
  readonly slabSaleMode: SlabWorkflowMode;
}

const STORAGE_KEY_PRODUCTION = "salza_web_slab_production_mode";
const STORAGE_KEY_SALE = "salza_web_slab_sale_mode";
const PREFS_EVENT = "salza_erp_mode_prefs_changed";

function normalizeMode(val: unknown): SlabWorkflowMode {
  return val === "AGGREGATE" ? "AGGREGATE" : "DIMENSION";
}

function getSafeStorage(): Storage | null {
  try {
    if (typeof window !== "undefined" && window.localStorage) {
      return window.localStorage;
    }
  } catch {
    // Restricted storage environment
  }
  return null;
}

export function loadErpModePreferences(): ErpWebModePreferences {
  const storage = getSafeStorage();
  if (!storage) {
    return { slabProductionMode: "DIMENSION", slabSaleMode: "DIMENSION" };
  }
  return {
    slabProductionMode: normalizeMode(storage.getItem(STORAGE_KEY_PRODUCTION)),
    slabSaleMode: normalizeMode(storage.getItem(STORAGE_KEY_SALE)),
  };
}

export function saveSlabProductionMode(mode: SlabWorkflowMode): ErpWebModePreferences {
  const storage = getSafeStorage();
  if (storage) {
    storage.setItem(STORAGE_KEY_PRODUCTION, mode);
  }
  if (typeof window !== "undefined") {
    window.dispatchEvent(new CustomEvent(PREFS_EVENT));
  }
  return loadErpModePreferences();
}

export function saveSlabSaleMode(mode: SlabWorkflowMode): ErpWebModePreferences {
  const storage = getSafeStorage();
  if (storage) {
    storage.setItem(STORAGE_KEY_SALE, mode);
  }
  if (typeof window !== "undefined") {
    window.dispatchEvent(new CustomEvent(PREFS_EVENT));
  }
  return loadErpModePreferences();
}

export function subscribeErpModePreferences(
  onChange: (prefs: ErpWebModePreferences) => void
): () => void {
  if (typeof window === "undefined") {
    return () => {};
  }
  const handler = () => onChange(loadErpModePreferences());
  window.addEventListener(PREFS_EVENT, handler);
  window.addEventListener("storage", handler);
  return () => {
    window.removeEventListener(PREFS_EVENT, handler);
    window.removeEventListener("storage", handler);
  };
}
