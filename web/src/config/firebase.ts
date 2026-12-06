import { getApp, getApps, initializeApp, type FirebaseApp } from "firebase/app";
import {
  getAuth,
  GoogleAuthProvider,
  type Auth,
} from "firebase/auth";
import {
  initializeFirestore,
  memoryLocalCache,
  persistentLocalCache,
  persistentMultipleTabManager,
  type Firestore,
} from "firebase/firestore";
import type { FirebaseProjectMetadata } from "../types/erp";

/**
 * SALZA STONE WEB ERP — Centralized Firebase Configuration (Phase 3C-2)
 *
 * CRITICAL INVARIANTS:
 * 1. Connects EXCLUSIVELY to the named Firestore database:
 *    ai-studio-android-salzasto-e3ac1931-709d-4d25-9d9c-4261ba312a17
 *    Never initialize or call default Firestore without this database ID.
 * 2. Spark (Free) plan only — no Cloud Functions, no paid App Check, no billing services.
 * 3. Live two-way Cloud Firestore synchronization is enabled on the verified named database.
 * 4. Do not commit API secrets in source control; supply VITE_FIREBASE_API_KEY via .env.local.
 */

export const FIREBASE_PROJECT_ID = "gen-lang-client-0305763033" as const;
export const FIREBASE_PROJECT_NUMBER = "396399122543" as const;
export const FIREBASE_WEB_APP_NAME = "SALZA STONE WEB ERP" as const;
export const FIREBASE_WEB_APP_ID = "1:396399122543:web:78bb8ea00f45c44125d59a" as const;
export const NAMED_FIRESTORE_DATABASE_ID =
  "ai-studio-android-salzasto-e3ac1931-709d-4d25-9d9c-4261ba312a17" as const;
export const GOOGLE_WEB_CLIENT_ID =
  "396399122543-q3jdk3o11fgo6mqod6umftcdeoflndgf.apps.googleusercontent.com" as const;

const metaEnv: Record<string, string | undefined> =
  typeof import.meta !== "undefined" && import.meta.env ? import.meta.env : {};

const resolvedApiKey = (metaEnv["VITE_FIREBASE_API_KEY"] ?? "").trim();

export const firebaseProjectMetadata: FirebaseProjectMetadata = {
  projectId: metaEnv["VITE_FIREBASE_PROJECT_ID"]?.trim() || FIREBASE_PROJECT_ID,
  projectNumber:
    metaEnv["VITE_FIREBASE_MESSAGING_SENDER_ID"]?.trim() || FIREBASE_PROJECT_NUMBER,
  webAppName: FIREBASE_WEB_APP_NAME,
  appId: metaEnv["VITE_FIREBASE_APP_ID"]?.trim() || FIREBASE_WEB_APP_ID,
  firestoreDatabaseId:
    metaEnv["VITE_FIRESTORE_DATABASE_ID"]?.trim() || NAMED_FIRESTORE_DATABASE_ID,
  googleWebClientId:
    metaEnv["VITE_GOOGLE_WEB_CLIENT_ID"]?.trim() || GOOGLE_WEB_CLIENT_ID,
  authDomain:
    metaEnv["VITE_FIREBASE_AUTH_DOMAIN"]?.trim() ||
    `${FIREBASE_PROJECT_ID}.firebaseapp.com`,
  storageBucket:
    metaEnv["VITE_FIREBASE_STORAGE_BUCKET"]?.trim() ||
    `${FIREBASE_PROJECT_ID}.firebasestorage.app`,
  sparkPlanOnly: true,
  liveSyncEnabled: true,
};

export interface FirebaseRuntimeInstances {
  readonly isConfigured: boolean;
  readonly missingEnvVars: readonly string[];
  readonly app: FirebaseApp | null;
  readonly auth: Auth | null;
  readonly firestore: Firestore | null;
  readonly googleProvider: GoogleAuthProvider | null;
  readonly boundDatabaseId: string;
}

let cachedFirestore: Firestore | null = null;

function createFirebaseRuntime(): FirebaseRuntimeInstances {
  const missingEnvVars: string[] = [];

  if (!resolvedApiKey) {
    missingEnvVars.push("VITE_FIREBASE_API_KEY");
  }

  if (missingEnvVars.length > 0) {
    return {
      isConfigured: false,
      missingEnvVars,
      app: null,
      auth: null,
      firestore: null,
      googleProvider: null,
      boundDatabaseId: firebaseProjectMetadata.firestoreDatabaseId,
    };
  }

  const firebaseConfig = {
    apiKey: resolvedApiKey,
    authDomain: firebaseProjectMetadata.authDomain,
    projectId: firebaseProjectMetadata.projectId,
    storageBucket: firebaseProjectMetadata.storageBucket,
    messagingSenderId: firebaseProjectMetadata.projectNumber,
    appId: firebaseProjectMetadata.appId,
  };

  const app = getApps().length > 0 ? getApp() : initializeApp(firebaseConfig);
  const auth = getAuth(app);

  // Explicitly bind to the named Firestore database ID. Never initialize default Firestore.
  if (!cachedFirestore) {
    try {
      cachedFirestore = initializeFirestore(
        app,
        {
          localCache: persistentLocalCache({
            tabManager: persistentMultipleTabManager(),
          }),
        },
        firebaseProjectMetadata.firestoreDatabaseId
      );
    } catch (cacheErr) {
      console.warn("Persistent IndexedDB Firestore cache unavailable; falling back to memoryLocalCache.", cacheErr);
      cachedFirestore = initializeFirestore(
        app,
        {
          localCache: memoryLocalCache(),
        },
        firebaseProjectMetadata.firestoreDatabaseId
      );
    }
  }

  const googleProvider = new GoogleAuthProvider();
  googleProvider.setCustomParameters({
    prompt: "select_account",
  });

  return {
    isConfigured: true,
    missingEnvVars: [],
    app,
    auth,
    firestore: cachedFirestore,
    googleProvider,
    boundDatabaseId: firebaseProjectMetadata.firestoreDatabaseId,
  };
}

export const firebaseRuntime: FirebaseRuntimeInstances = createFirebaseRuntime();
