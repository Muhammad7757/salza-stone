import { useCallback, useEffect, useState, type ChangeEvent } from "react";
import {
  AlertTriangle,
  CheckCircle2,
  Database,
  FileUp,
  Lock,
  Play,
  RefreshCw,
  ShieldAlert,
  ShieldCheck,
} from "lucide-react";
import { firebaseProjectMetadata, firebaseRuntime } from "../config/firebase";
import { useAuth } from "../context/AuthContext";
import { useErpData } from "../context/ErpDataContext";
import { formatPkr } from "../services/erpAccounting";
import { isEmulatorEnvironment } from "../services/firestoreSyncService";
import {
  EXPECTED_DATABASE_ID,
  EXPECTED_FINANCIAL_COMPANION_DOCS,
  EXPECTED_GENUINE_BACKUP_SHA256,
  EXPECTED_ORG_ID,
  EXPECTED_OWNER_EMAIL,
  EXPECTED_OWNER_UID,
  EXPECTED_PROJECT_ID,
  EXPECTED_TOTAL_FIRESTORE_DOCS,
  EXPECTED_TOTAL_SOURCE_RECORDS,
  executeApprovedHistoricalMigration,
  parseAndValidateHistoricalBackup,
  runRemoteConflictPreCheck,
  verifyOwnerMigrationEligibility,
  type BackupValidationResult,
  type HistoricalMigrationExecutionResult,
  type OwnerVerificationResult,
  type RemotePreCheckResult,
} from "../services/historicalMigrationService";

export function HistoricalMigrationPanel() {
  const { authStatus, identity } = useAuth();
  const { refreshSnapshot } = useErpData();

  const [ownerCheck, setOwnerCheck] = useState<OwnerVerificationResult | null>(null);
  const [isVerifyingOwner, setIsVerifyingOwner] = useState(false);

  const [validation, setValidation] = useState<BackupValidationResult | null>(null);
  const [preCheck, setPreCheck] = useState<RemotePreCheckResult | null>(null);
  const [preCheckError, setPreCheckError] = useState<string | null>(null);
  const [isAnalyzingFile, setIsAnalyzingFile] = useState(false);

  const [isExecuting, setIsExecuting] = useState(false);
  const [progress, setProgress] = useState<{
    completedBatches: number;
    totalBatches: number;
    createdSoFar: number;
    skippedSoFar: number;
    currentBatchId: string;
  } | null>(null);
  const [executionResult, setExecutionResult] =
    useState<HistoricalMigrationExecutionResult | null>(null);

  const runOwnerCheck = useCallback(async () => {
    setIsVerifyingOwner(true);
    try {
      const result = await verifyOwnerMigrationEligibility({
        identity,
        firestore: firebaseRuntime.firestore,
        projectId: firebaseProjectMetadata.projectId,
        boundDatabaseId: firebaseRuntime.boundDatabaseId,
        liveSyncEnabled: firebaseProjectMetadata.liveSyncEnabled,
        emulatorMode: isEmulatorEnvironment(),
      });
      setOwnerCheck(result);
    } finally {
      setIsVerifyingOwner(false);
    }
  }, [identity]);

  useEffect(() => {
    if (authStatus === "authenticated" && identity) {
      void runOwnerCheck();
    } else {
      setOwnerCheck(null);
    }
  }, [authStatus, identity, runOwnerCheck]);

  const handleFileChange = async (event: ChangeEvent<HTMLInputElement>) => {
    const file = event.target.files?.[0];
    if (!file) return;

    setExecutionResult(null);
    setPreCheck(null);
    setPreCheckError(null);
    setProgress(null);
    setIsAnalyzingFile(true);

    try {
      const freshOwner = await verifyOwnerMigrationEligibility({
        identity,
        firestore: firebaseRuntime.firestore,
        projectId: firebaseProjectMetadata.projectId,
        boundDatabaseId: firebaseRuntime.boundDatabaseId,
        liveSyncEnabled: firebaseProjectMetadata.liveSyncEnabled,
        emulatorMode: isEmulatorEnvironment(),
      });
      setOwnerCheck(freshOwner);

      if (!freshOwner.eligible || !freshOwner.uid || !freshOwner.email) {
        setValidation(null);
        setPreCheckError(freshOwner.reason);
        return;
      }

      const jsonText = await file.text();
      const validated = await parseAndValidateHistoricalBackup({
        jsonText,
        fileName: file.name,
        fileSizeBytes: file.size,
        actorUid: freshOwner.uid,
        actorEmail: freshOwner.email,
      });
      setValidation(validated);

      // Strictly read-only remote conflict check (never writes during file selection)
      const remoteCheck = await runRemoteConflictPreCheck({
        validation: validated,
        firestore: firebaseRuntime.firestore,
        boundDatabaseId: firebaseRuntime.boundDatabaseId,
      });
      setPreCheck(remoteCheck);
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      setPreCheckError(`Pre-check failed: ${msg}`);
    } finally {
      setIsAnalyzingFile(false);
      event.target.value = "";
    }
  };

  const handleRefreshPreCheck = async () => {
    if (!validation) return;
    setIsAnalyzingFile(true);
    setPreCheckError(null);
    try {
      const remoteCheck = await runRemoteConflictPreCheck({
        validation,
        firestore: firebaseRuntime.firestore,
        boundDatabaseId: firebaseRuntime.boundDatabaseId,
      });
      setPreCheck(remoteCheck);
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      setPreCheckError(`Remote pre-check failed: ${msg}`);
    } finally {
      setIsAnalyzingFile(false);
    }
  };

  const handleExecuteMigration = async () => {
    if (!ownerCheck?.eligible || !validation?.isValid || !preCheck?.canExecute || isExecuting) {
      return;
    }

    setIsExecuting(true);
    setExecutionResult(null);
    setProgress(null);

    try {
      const result = await executeApprovedHistoricalMigration({
        ownerVerification: ownerCheck,
        validation,
        firestore: firebaseRuntime.firestore,
        boundDatabaseId: firebaseRuntime.boundDatabaseId,
        onProgress: (p) => setProgress(p),
      });
      setExecutionResult(result);

      // Refresh read-only remote diff & main Web ERP snapshot cleanly
      const updatedPreCheck = await runRemoteConflictPreCheck({
        validation,
        firestore: firebaseRuntime.firestore,
        boundDatabaseId: firebaseRuntime.boundDatabaseId,
      });
      setPreCheck(updatedPreCheck);

      if (result.status === "SUCCESS" || result.createdCount > 0) {
        await refreshSnapshot();
      }
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      setExecutionResult({
        status: "FAILED",
        createdCount: 0,
        identicalSkippedCount: 0,
        failedCount: preCheck?.totalPendingCreate ?? 0,
        conflictCount: 0,
        executedBatches: 0,
        totalBatches: validation.batches.length,
        logs: [`Execution error: ${msg}`],
        errorMessage: msg,
        readBackVerification: null,
      });
    } finally {
      setIsExecuting(false);
    }
  };

  const canExecuteButton =
    Boolean(ownerCheck?.eligible) &&
    Boolean(validation?.isValid) &&
    Boolean(preCheck?.canExecute) &&
    (preCheck?.totalPendingCreate ?? 0) > 0 &&
    !isAnalyzingFile &&
    !isExecuting;

  return (
    <div className="card" style={{ borderColor: "rgba(212, 175, 55, 0.35)" }}>
      <div className="card-header">
        <div>
          <h2 className="card-title" style={{ display: "flex", alignItems: "center", gap: "8px" }}>
            <Database size={18} style={{ color: "var(--gold-primary)" }} />
            One-Time Historical Migration
          </h2>
          <p className="card-subtitle">
            Owner-authenticated browser upload from verified Android Room v6 backup JSON ({EXPECTED_TOTAL_SOURCE_RECORDS} source records → {EXPECTED_TOTAL_FIRESTORE_DOCS} Firestore docs)
          </p>
        </div>
        <div style={{ display: "flex", gap: "8px", flexWrap: "wrap" }}>
          <span className="status-pill spark">
            <ShieldCheck size={13} />
            Spark Free Only
          </span>
          <span className={`status-pill ${firebaseProjectMetadata.liveSyncEnabled ? "sky" : "amber"}`}>
            <Lock size={13} />
            {firebaseProjectMetadata.liveSyncEnabled
              ? "Live Sync: ON (Writes Guarded)"
              : "Live Sync: OFF (Migration Ready)"}
          </span>
        </div>
      </div>

      {/* Step 1: Owner & Target Verification */}
      <div
        style={{
          padding: "14px",
          borderRadius: "10px",
          backgroundColor: "var(--bg-elevated)",
          border: `1px solid ${ownerCheck?.eligible ? "rgba(16, 185, 129, 0.35)" : "rgba(239, 68, 68, 0.35)"}`,
          marginBottom: "16px",
        }}
      >
        <div
          style={{
            display: "flex",
            justifyContent: "space-between",
            alignItems: "center",
            gap: "12px",
            flexWrap: "wrap",
            marginBottom: "8px",
          }}
        >
          <div style={{ display: "flex", alignItems: "center", gap: "8px", fontWeight: 700, fontSize: "13.5px" }}>
            {ownerCheck?.eligible ? (
              <CheckCircle2 size={16} style={{ color: "var(--profit-green)" }} />
            ) : (
              <ShieldAlert size={16} style={{ color: "var(--loss-red)" }} />
            )}
            <span>Step 1 · Root Owner &amp; Destination Verification</span>
          </div>
          <button
            type="button"
            className="btn"
            onClick={() => void runOwnerCheck()}
            disabled={isVerifyingOwner || isExecuting}
          >
            <RefreshCw size={14} className={isVerifyingOwner ? "spin" : undefined} />
            {isVerifyingOwner ? "Verifying..." : "Verify Owner Membership"}
          </button>
        </div>

        <div
          style={{
            display: "grid",
            gridTemplateColumns: "repeat(auto-fit, minmax(230px, 1fr))",
            gap: "8px",
            fontSize: "12px",
            color: "var(--text-secondary)",
            marginBottom: "8px",
          }}
        >
          <div>
            Required Owner: <span className="mono">{EXPECTED_OWNER_EMAIL}</span>
          </div>
          <div>
            Required UID: <span className="mono">{EXPECTED_OWNER_UID}</span>
          </div>
          <div>
            Project / Org: <span className="mono">{EXPECTED_PROJECT_ID} / {EXPECTED_ORG_ID}</span>
          </div>
          <div style={{ wordBreak: "break-all" }}>
            Named DB: <span className="mono">{EXPECTED_DATABASE_ID}</span>
          </div>
        </div>

        <div
          style={{
            fontSize: "12.5px",
            color: ownerCheck?.eligible ? "var(--profit-green)" : "var(--loss-red)",
            fontWeight: 600,
          }}
        >
          {ownerCheck
            ? ownerCheck.reason
            : "Sign in with Google as hayatmines2020@gmail.com to verify live Root Owner ADMIN membership."}
        </div>
      </div>

      {/* Step 2: Backup File Selector */}
      <div
        style={{
          padding: "14px",
          borderRadius: "10px",
          backgroundColor: "var(--bg-elevated)",
          border: "1px solid var(--border-subtle)",
          marginBottom: "16px",
        }}
      >
        <div
          style={{
            display: "flex",
            justifyContent: "space-between",
            alignItems: "center",
            gap: "12px",
            flexWrap: "wrap",
          }}
        >
          <div>
            <div style={{ fontWeight: 700, fontSize: "13.5px", marginBottom: "4px" }}>
              Step 2 · Select Genuine Android Backup JSON (533 Source Records)
            </div>
            <div style={{ fontSize: "12px", color: "var(--text-secondary)" }}>
              Selecting a file runs strict schema/count/accounting validation and a read-only Firestore conflict check. No writes occur until Step 4.
            </div>
          </div>

          <label
            className="btn"
            style={{
              backgroundColor: ownerCheck?.eligible ? "var(--gold-subtle)" : "var(--bg-surface)",
              borderColor: ownerCheck?.eligible ? "rgba(212, 175, 55, 0.45)" : "var(--border-subtle)",
              color: ownerCheck?.eligible ? "var(--gold-primary)" : "var(--text-muted)",
              pointerEvents: ownerCheck?.eligible && !isAnalyzingFile && !isExecuting ? "auto" : "none",
              opacity: ownerCheck?.eligible && !isAnalyzingFile && !isExecuting ? 1 : 0.5,
            }}
          >
            <FileUp size={15} />
            {isAnalyzingFile ? "Validating & Pre-Checking..." : "Choose Backup JSON"}
            <input
              type="file"
              accept=".json,application/json"
              onChange={(e) => void handleFileChange(e)}
              disabled={!ownerCheck?.eligible || isAnalyzingFile || isExecuting}
              style={{ display: "none" }}
            />
          </label>
        </div>
      </div>

      {preCheckError && (
        <div
          style={{
            padding: "12px 14px",
            borderRadius: "8px",
            backgroundColor: "var(--loss-red-subtle)",
            border: "1px solid rgba(239, 68, 68, 0.4)",
            marginBottom: "16px",
            fontSize: "12.5px",
            color: "var(--loss-red)",
          }}
        >
          <strong>Stopped:</strong> {preCheckError}
        </div>
      )}

      {/* Step 3: Pre-Execution Review Screen */}
      {validation && (
        <div style={{ display: "flex", flexDirection: "column", gap: "16px", marginBottom: "16px" }}>
          <div
            style={{
              padding: "14px",
              borderRadius: "10px",
              backgroundColor: "var(--bg-elevated)",
              border: `1px solid ${validation.isValid ? "rgba(16, 185, 129, 0.35)" : "rgba(239, 68, 68, 0.4)"}`,
            }}
          >
            <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", gap: "10px", flexWrap: "wrap", marginBottom: "10px" }}>
              <div style={{ fontWeight: 700, fontSize: "13.5px" }}>
                Step 3 · Pre-Execution Review ({validation.fileName})
              </div>
              <span className={`status-pill ${validation.isValid ? "spark" : "red"}`}>
                {validation.isValid ? "533 / 667 Verified" : `Validation Failed (${validation.errors.length})`}
              </span>
            </div>

            <div
              style={{
                display: "grid",
                gridTemplateColumns: "repeat(auto-fit, minmax(220px, 1fr))",
                gap: "8px",
                fontSize: "12px",
                color: "var(--text-secondary)",
                marginBottom: "12px",
              }}
            >
              <div>Created Date: <span className="mono">{validation.createdDate || "—"}</span></div>
              <div>File Size: <span className="mono">{validation.fileSizeBytes.toLocaleString()} bytes</span></div>
              <div style={{ gridColumn: "1 / -1", wordBreak: "break-all" }}>
                SHA-256: <span className="mono">{validation.sha256}</span>{" "}
                <span
                  className={`status-pill ${validation.sha256 === EXPECTED_GENUINE_BACKUP_SHA256 ? "spark" : "amber"}`}
                  style={{ marginLeft: "6px" }}
                >
                  {validation.sha256 === EXPECTED_GENUINE_BACKUP_SHA256
                    ? "Exact Expected Backup SHA-256"
                    : "Custom SHA-256 (Expected 3bbc6e5f...)"}
                </span>
              </div>
              <div>Source Records: <span className="mono">{validation.totalSourceRecords} / {EXPECTED_TOTAL_SOURCE_RECORDS}</span></div>
              <div>Financial Companions: <span className="mono">{validation.totalCompanionFinancialDocs} / {EXPECTED_FINANCIAL_COMPANION_DOCS}</span></div>
              <div>Projected Firestore Docs: <span className="mono">{validation.totalProjectedDocs} / {EXPECTED_TOTAL_FIRESTORE_DOCS}</span></div>
              <div>Trial Balance Debits: <span className="mono">{formatPkr(validation.trialBalanceTotalDebits)}</span></div>
              <div>Trial Balance Credits: <span className="mono">{formatPkr(validation.trialBalanceTotalCredits)}</span></div>
              <div>Delta: <span className="mono">{formatPkr(validation.trialBalanceDelta)}</span></div>
            </div>

            {validation.errors.length > 0 && (
              <div
                style={{
                  padding: "10px 12px",
                  borderRadius: "8px",
                  backgroundColor: "var(--loss-red-subtle)",
                  border: "1px solid rgba(239, 68, 68, 0.35)",
                  fontSize: "12px",
                  color: "var(--loss-red)",
                  marginBottom: "12px",
                }}
              >
                <div style={{ fontWeight: 700, marginBottom: "4px" }}>Backup Validation Errors (Migration Blocked):</div>
                <ul style={{ margin: 0, paddingLeft: "18px" }}>
                  {validation.errors.slice(0, 12).map((e, idx) => (
                    <li key={idx}>{e}</li>
                  ))}
                </ul>
              </div>
            )}

            {validation.warnings.length > 0 && (
              <div
                style={{
                  padding: "10px 12px",
                  borderRadius: "8px",
                  backgroundColor: "var(--gold-subtle)",
                  border: "1px solid rgba(212, 175, 55, 0.35)",
                  fontSize: "12px",
                  color: "var(--gold-primary)",
                  marginBottom: "12px",
                }}
              >
                <div style={{ fontWeight: 700, marginBottom: "4px" }}>
                  Normalization &amp; Reconciliation Warnings ({validation.warnings.length}):
                </div>
                <ul style={{ margin: 0, paddingLeft: "18px" }}>
                  {validation.warnings.slice(0, 10).map((w, idx) => (
                    <li key={idx}>{w}</li>
                  ))}
                </ul>
              </div>
            )}

            {/* Source Table Counts */}
            <div className="table-wrap" style={{ marginBottom: "12px" }}>
              <table className="erp-table">
                <thead>
                  <tr>
                    <th>Source SQLite Table</th>
                    <th>Expected</th>
                    <th>Actual in File</th>
                    <th>Match</th>
                  </tr>
                </thead>
                <tbody>
                  {validation.countRows.map((row) => (
                    <tr key={row.table}>
                      <td className="mono">{row.table}</td>
                      <td className="mono">{row.expected}</td>
                      <td className="mono">{row.actual}</td>
                      <td>
                        <span className={`status-pill ${row.matches ? "spark" : "red"}`}>
                          {row.matches ? "Exact Match" : "Mismatch"}
                        </span>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>

            {/* Remote Conflict Check Table */}
            {preCheck && (
              <>
                <div
                  style={{
                    display: "flex",
                    justifyContent: "space-between",
                    alignItems: "center",
                    gap: "12px",
                    flexWrap: "wrap",
                    marginBottom: "10px",
                  }}
                >
                  <div style={{ fontSize: "12.5px", fontWeight: 700 }}>
                    Live Remote Pre-Check: Existing={preCheck.totalRemoteExisting} · Identical Skipped={preCheck.totalIdenticalSkipped} · Expected Writes={preCheck.totalPendingCreate} · Conflicts={preCheck.totalConflicts}
                  </div>
                  <button
                    type="button"
                    className="btn"
                    onClick={() => void handleRefreshPreCheck()}
                    disabled={isAnalyzingFile || isExecuting}
                  >
                    <RefreshCw size={13} />
                    Re-Scan Live Firestore
                  </button>
                </div>

                {preCheck.conflicts.length > 0 && (
                  <div
                    style={{
                      padding: "10px 12px",
                      borderRadius: "8px",
                      backgroundColor: "var(--loss-red-subtle)",
                      border: "1px solid rgba(239, 68, 68, 0.45)",
                      marginBottom: "12px",
                      fontSize: "12px",
                      color: "var(--loss-red)",
                    }}
                  >
                    <div style={{ display: "flex", alignItems: "center", gap: "6px", fontWeight: 700, marginBottom: "6px" }}>
                      <AlertTriangle size={14} />
                      Conflicting Remote Documents Detected — Execution Blocked (Zero Overwrites)
                    </div>
                    <ul style={{ margin: 0, paddingLeft: "18px" }}>
                      {preCheck.conflicts.slice(0, 10).map((c) => (
                        <li key={c.fullPath} className="mono">
                          {c.fullPath}: {c.differingFields.map((f) => `${f.field} (local=${String(f.localValue)} vs remote=${String(f.remoteValue)})`).join("; ")}
                        </li>
                      ))}
                    </ul>
                  </div>
                )}

                <div className="table-wrap">
                  <table className="erp-table">
                    <thead>
                      <tr>
                        <th>Firestore Collection</th>
                        <th>Expected</th>
                        <th>Projected</th>
                        <th>Remote Existing</th>
                        <th>Identical Skip</th>
                        <th>To Create</th>
                        <th>Conflicts</th>
                      </tr>
                    </thead>
                    <tbody>
                      {preCheck.rows.map((r) => (
                        <tr key={r.collection}>
                          <td className="mono">{r.collection}</td>
                          <td className="mono">{r.expectedCount}</td>
                          <td className="mono">{r.projectedCount}</td>
                          <td className="mono">{r.remoteExistingCount}</td>
                          <td className="mono">{r.identicalSkippedCount}</td>
                          <td className="mono" style={{ fontWeight: 700 }}>{r.pendingCreateCount}</td>
                          <td className="mono" style={{ color: r.conflictCount > 0 ? "var(--loss-red)" : undefined }}>
                            {r.conflictCount}
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              </>
            )}
          </div>
        </div>
      )}

      {/* Step 4: Explicit Manual Execute Button */}
      <div
        style={{
          display: "flex",
          justifyContent: "space-between",
          alignItems: "center",
          gap: "12px",
          flexWrap: "wrap",
          padding: "14px",
          borderRadius: "10px",
          backgroundColor: "var(--bg-elevated)",
          border: "1px solid var(--border-subtle)",
        }}
      >
        <div style={{ fontSize: "12.5px", color: "var(--text-secondary)" }}>
          <strong>Step 4 · Explicit Authorization:</strong> Writes missing documents in safe ≤200-op batches without overwriting existing records or enabling Live Sync.
          {progress && (
            <div className="mono" style={{ marginTop: "4px", color: "var(--sky-blue)" }}>
              Progress: Batch {progress.completedBatches}/{progress.totalBatches} ({progress.currentBatchId}) · Created {progress.createdSoFar} · Skipped {progress.skippedSoFar}
            </div>
          )}
        </div>

        <button
          type="button"
          className="btn"
          onClick={() => void handleExecuteMigration()}
          disabled={!canExecuteButton}
          style={{
            backgroundColor: canExecuteButton ? "var(--gold-primary)" : undefined,
            color: canExecuteButton ? "var(--on-gold)" : undefined,
            borderColor: canExecuteButton ? "var(--gold-primary)" : undefined,
            fontWeight: 700,
          }}
        >
          <Play size={15} />
          {isExecuting ? "Executing Migration..." : "Execute One-Time Migration"}
        </button>
      </div>

      {/* Step 5: Live Read-Back Verification Output */}
      {executionResult && (
        <div
          style={{
            marginTop: "16px",
            padding: "14px",
            borderRadius: "10px",
            backgroundColor: "var(--bg-elevated)",
            border: `1px solid ${executionResult.status === "SUCCESS" ? "rgba(16, 185, 129, 0.45)" : "rgba(239, 68, 68, 0.45)"}`,
          }}
        >
          <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", gap: "10px", flexWrap: "wrap", marginBottom: "10px" }}>
            <div style={{ fontWeight: 700, fontSize: "14px" }}>
              Step 5 · Live Firestore Execution &amp; Read-Back Result
            </div>
            <span className={`status-pill ${executionResult.status === "SUCCESS" ? "spark" : "red"}`}>
              Status: {executionResult.status}
            </span>
          </div>

          <div
            style={{
              display: "grid",
              gridTemplateColumns: "repeat(auto-fit, minmax(180px, 1fr))",
              gap: "8px",
              fontSize: "12.5px",
              marginBottom: "10px",
            }}
          >
            <div>Created: <span className="mono" style={{ fontWeight: 700 }}>{executionResult.createdCount}</span></div>
            <div>Identical Skipped: <span className="mono">{executionResult.identicalSkippedCount}</span></div>
            <div>Failed: <span className="mono">{executionResult.failedCount}</span></div>
            <div>Conflicts: <span className="mono">{executionResult.conflictCount}</span></div>
            <div>Batches: <span className="mono">{executionResult.executedBatches}/{executionResult.totalBatches}</span></div>
            <div>
              Live Sync:{" "}
              <span className="mono">
                {firebaseProjectMetadata.liveSyncEnabled ? "ON" : "OFF (false)"}
              </span>
            </div>
          </div>

          {executionResult.errorMessage && (
            <div style={{ color: "var(--loss-red)", fontSize: "12.5px", marginBottom: "10px", fontWeight: 600 }}>
              {executionResult.errorMessage}
            </div>
          )}

          {executionResult.readBackVerification && (
            <>
              <div style={{ fontSize: "12.5px", fontWeight: 700, marginBottom: "8px" }}>
                Live Read-Back Total: {executionResult.readBackVerification.totalReadBack}/{executionResult.readBackVerification.totalExpected} · Read-Back Trial Balance: Debits {formatPkr(executionResult.readBackVerification.trialBalanceTotalDebits)} vs Credits {formatPkr(executionResult.readBackVerification.trialBalanceTotalCredits)} (Delta {formatPkr(executionResult.readBackVerification.trialBalanceDelta)})
              </div>

              <div className="table-wrap" style={{ marginBottom: "10px" }}>
                <table className="erp-table">
                  <thead>
                    <tr>
                      <th>Collection</th>
                      <th>Expected</th>
                      <th>Live Read-Back</th>
                      <th>Verified</th>
                    </tr>
                  </thead>
                  <tbody>
                    {executionResult.readBackVerification.rows.map((r) => (
                      <tr key={r.collection}>
                        <td className="mono">{r.collection}</td>
                        <td className="mono">{r.expectedCount}</td>
                        <td className="mono">{r.actualReadBackCount}</td>
                        <td>
                          <span className={`status-pill ${r.matches ? "spark" : "red"}`}>
                            {r.matches ? "Verified" : "Mismatch"}
                          </span>
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </>
          )}

          <details>
            <summary style={{ cursor: "pointer", fontSize: "12px", color: "var(--text-secondary)" }}>
              Execution Log ({executionResult.logs.length} entries)
            </summary>
            <pre
              className="mono"
              style={{
                fontSize: "11px",
                margin: "8px 0 0",
                padding: "10px",
                borderRadius: "6px",
                backgroundColor: "var(--bg-surface)",
                overflowX: "auto",
              }}
            >
              {executionResult.logs.join("\n")}
            </pre>
          </details>
        </div>
      )}
    </div>
  );
}
