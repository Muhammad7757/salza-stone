export type SettingsCategoryId =
  | "workflows"
  | "appearance"
  | "account_sync"
  | "migration"
  | "diagnostics";

export interface SettingsCategoryDescriptor {
  readonly id: SettingsCategoryId;
  readonly title: string;
  readonly subtitle: string;
  readonly defaultExpanded: boolean;
  readonly keywords: readonly string[];
}

export const SETTINGS_CATEGORIES: readonly SettingsCategoryDescriptor[] = [
  {
    id: "workflows",
    title: "Production & Sales Workflows",
    subtitle: "Choose Dimension Mode or Aggregate Sqft Mode for cutting production and finished slab sales",
    defaultExpanded: true,
    keywords: [
      "production",
      "sale",
      "sales",
      "finished slab",
      "slab",
      "dimension",
      "aggregate",
      "sqft",
      "workflow",
      "mode",
      "cutting",
      "add line",
      "android",
    ],
  },
  {
    id: "appearance",
    title: "Appearance & Workspace",
    subtitle: "Theme preference and quick jumps to inventory master catalog and vouchers",
    defaultExpanded: true,
    keywords: [
      "theme",
      "dark",
      "light",
      "obsidian",
      "appearance",
      "display",
      "color",
      "stone color",
      "slab width",
      "catalog",
      "invoice",
      "workspace",
      "shortcuts",
    ],
  },
  {
    id: "account_sync",
    title: "Account & Cloud Sync",
    subtitle: "Signed-in Google identity, organization role, offline sync queue, retry & security guardrails",
    defaultExpanded: false,
    keywords: [
      "account",
      "auth",
      "google",
      "sign in",
      "sign out",
      "role",
      "admin",
      "manager",
      "staff",
      "salza_hq",
      "sync",
      "retry",
      "queue",
      "pending",
      "conflict",
      "offline",
      "emulator",
      "write guard",
      "security",
      "room v6",
      "workmanager",
      "masking",
    ],
  },
  {
    id: "migration",
    title: "Backup & Historical Migration",
    subtitle: "Root Owner Android Room v6 backup JSON validation, conflict pre-check & one-time Firestore upload",
    defaultExpanded: false,
    keywords: [
      "backup",
      "migration",
      "historical",
      "restore",
      "json",
      "upload",
      "sha256",
      "533",
      "667",
      "room v6",
      "owner",
      "conflict check",
    ],
  },
  {
    id: "diagnostics",
    title: "Advanced Firebase Diagnostics",
    subtitle: "Project binding, Named Firestore database ID, OAuth client, API key status & Spark guardrails",
    defaultExpanded: false,
    keywords: [
      "firebase",
      "project id",
      "project number",
      "app id",
      "database",
      "named db",
      "oauth",
      "client id",
      "api key",
      "vite_firebase_api_key",
      "env",
      "spark",
      "runtime",
      "diagnostics",
      "authorization",
    ],
  },
];

export function buildDefaultExpandedSettingsState(): Record<SettingsCategoryId, boolean> {
  return {
    workflows: true,
    appearance: true,
    account_sync: false,
    migration: false,
    diagnostics: false,
  };
}

export function setAllSettingsExpanded(expanded: boolean): Record<SettingsCategoryId, boolean> {
  return {
    workflows: expanded,
    appearance: expanded,
    account_sync: expanded,
    migration: expanded,
    diagnostics: expanded,
  };
}

export function filterSettingsCategories(
  query: string,
  extraSearchTextByCategory?: Partial<Record<SettingsCategoryId, string>>
): readonly SettingsCategoryDescriptor[] {
  const normalized = query.trim().toLowerCase();
  if (!normalized) {
    return SETTINGS_CATEGORIES;
  }

  const terms = normalized.split(/\s+/).filter(Boolean);
  return SETTINGS_CATEGORIES.filter((cat) => {
    const extraText = extraSearchTextByCategory?.[cat.id] ?? "";
    const haystack = [
      cat.title,
      cat.subtitle,
      ...cat.keywords,
      extraText,
    ]
      .join(" ")
      .toLowerCase();
    return terms.every((term) => haystack.includes(term));
  });
}
