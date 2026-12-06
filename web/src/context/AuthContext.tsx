import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from "react";
import {
  onAuthStateChanged,
  signInWithPopup,
  signOut as firebaseSignOut,
  type User,
} from "firebase/auth";
import { type Firestore } from "firebase/firestore";
import { firebaseRuntime } from "../config/firebase";
import type {
  AuthenticatedIdentity,
  AuthenticationStatus,
  OrganizationAuthorization,
} from "../types/erp";
import {
  TARGET_ORG_ID,
  parseVerifiedRole,
  evaluateMembershipRecords,
  verifyFirestoreMembership as verifyMembershipInternal,
  type FirestoreDocSnapshot,
  type FirestoreDocReader,
} from "./membershipVerifier";

export {
  TARGET_ORG_ID,
  parseVerifiedRole,
  evaluateMembershipRecords,
  type FirestoreDocSnapshot,
  type FirestoreDocReader,
};

interface AuthContextValue {
  readonly authStatus: AuthenticationStatus;
  readonly identity: AuthenticatedIdentity | null;
  readonly authorization: OrganizationAuthorization;
  readonly authError: string | null;
  readonly isSigningIn: boolean;
  readonly missingEnvVars: readonly string[];
  readonly signInWithGoogle: () => Promise<void>;
  readonly signOut: () => Promise<void>;
  readonly refreshClaimsCheck: () => Promise<void>;
}

const DEFAULT_UNCHECKED_AUTHORIZATION: OrganizationAuthorization = {
  status: "not_checked",
  orgId: null,
  role: null,
  reason: "Sign in with Google first. Organization membership and role claims are verified separately.",
};

const AuthContext = createContext<AuthContextValue | null>(null);

function mapFirebaseUser(user: User): AuthenticatedIdentity {
  return {
    uid: user.uid,
    email: user.email,
    displayName: user.displayName,
    photoUrl: user.photoURL,
    providerIds: user.providerData.map((item) => item.providerId),
    emailVerified: user.emailVerified,
  };
}

export async function verifyFirestoreMembership(
  user: { uid: string; email: string | null },
  firestore: Firestore | null = firebaseRuntime.firestore,
  docReader?: FirestoreDocReader
): Promise<OrganizationAuthorization> {
  return verifyMembershipInternal(user, firestore, docReader);
}

export function AuthProvider({ children }: { readonly children: ReactNode }) {
  const [authStatus, setAuthStatus] = useState<AuthenticationStatus>(
    firebaseRuntime.isConfigured ? "initializing" : "configuration_missing"
  );
  const [identity, setIdentity] = useState<AuthenticatedIdentity | null>(null);
  const [authorization, setAuthorization] = useState<OrganizationAuthorization>(
    DEFAULT_UNCHECKED_AUTHORIZATION
  );
  const [authError, setAuthError] = useState<string | null>(null);
  const [isSigningIn, setIsSigningIn] = useState(false);

  useEffect(() => {
    const auth = firebaseRuntime.auth;
    if (!auth) {
      setAuthStatus("configuration_missing");
      setIdentity(null);
      setAuthorization(DEFAULT_UNCHECKED_AUTHORIZATION);
      return;
    }

    const unsubscribe = onAuthStateChanged(
      auth,
      (user) => {
        if (!user) {
          setAuthStatus("unauthenticated");
          setIdentity(null);
          setAuthorization(DEFAULT_UNCHECKED_AUTHORIZATION);
          return;
        }

        setAuthStatus("authenticated");
        setIdentity(mapFirebaseUser(user));
        setAuthError(null);

        void verifyFirestoreMembership(user)
          .then((authz) => {
            setAuthorization(authz);
          })
          .catch((err: unknown) => {
            const message = err instanceof Error ? err.message : "Failed to verify membership.";
            setAuthorization({
              status: "denied",
              orgId: null,
              role: null,
              isRootOwner: false,
              reason: message,
            });
          });
      },
      (error) => {
        setAuthStatus("error");
        setAuthError(error.message);
      }
    );

    return () => unsubscribe();
  }, []);

  const signInWithGoogle = useCallback(async () => {
    const { auth, googleProvider } = firebaseRuntime;
    if (!auth || !googleProvider) {
      setAuthError(
        "Firebase Web API key is not configured yet in web/.env.local. Copy web/.env.example to web/.env.local and add VITE_FIREBASE_API_KEY."
      );
      return;
    }

    setIsSigningIn(true);
    setAuthError(null);
    try {
      await signInWithPopup(auth, googleProvider);
    } catch (err: unknown) {
      const message =
        err instanceof Error ? err.message : "Google Sign-In failed or was cancelled.";
      setAuthError(message);
    } finally {
      setIsSigningIn(false);
    }
  }, []);

  const signOut = useCallback(async () => {
    const { auth } = firebaseRuntime;
    if (!auth) return;
    setAuthError(null);
    await firebaseSignOut(auth);
  }, []);

  const refreshClaimsCheck = useCallback(async () => {
    const currentUser = firebaseRuntime.auth?.currentUser;
    if (!currentUser) return;
    try {
      const authz = await verifyFirestoreMembership(currentUser);
      setAuthorization(authz);
    } catch (err: unknown) {
      const message = err instanceof Error ? err.message : "Unable to refresh membership.";
      setAuthError(message);
    }
  }, []);

  const value = useMemo<AuthContextValue>(
    () => ({
      authStatus,
      identity,
      authorization,
      authError,
      isSigningIn,
      missingEnvVars: firebaseRuntime.missingEnvVars,
      signInWithGoogle,
      signOut,
      refreshClaimsCheck,
    }),
    [
      authError,
      authStatus,
      authorization,
      identity,
      isSigningIn,
      refreshClaimsCheck,
      signInWithGoogle,
      signOut,
    ]
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error("useAuth must be used inside AuthProvider");
  }
  return ctx;
}
