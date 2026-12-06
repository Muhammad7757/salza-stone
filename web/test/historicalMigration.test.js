import test from "node:test";
import assert from "node:assert/strict";
import { Timestamp } from "firebase/firestore";
import {
  EXPECTED_DATABASE_ID,
  EXPECTED_FINANCIAL_COMPANION_DOCS,
  EXPECTED_GENUINE_BACKUP_SHA256,
  EXPECTED_ORG_ID,
  EXPECTED_OWNER_EMAIL,
  EXPECTED_OWNER_UID,
  EXPECTED_PROJECT_ID,
  EXPECTED_SOURCE_COUNTS,
  EXPECTED_TOTAL_FIRESTORE_DOCS,
  EXPECTED_TOTAL_SOURCE_RECORDS,
  MAX_OPS_PER_BATCH,
  executeApprovedHistoricalMigration,
  parseAndValidateHistoricalBackup,
  runRemoteConflictPreCheck,
  validateProjectedDocAgainstFirestoreRules,
  verifyOwnerMigrationEligibility,
} from "../src/services/historicalMigrationService.ts";

function buildGenuine533BackupJson() {
  const accounts = [];
  // Fixed system accounts + extra accounts up to 37 total
  accounts.push(
    { id: "acc_cash_muhammad", code: "1010", name: "Cash Muhammad", category: "ASSET", subCategory: "CASH", partyType: "CASH_HOLDER", isSystem: true, isActive: true, openingBalance: 100000 },
    { id: "acc_inv_raw", code: "1310", name: "Raw Block Inventory", category: "ASSET", subCategory: "INVENTORY", partyType: null, isSystem: true, isActive: true, openingBalance: 0 },
    { id: "acc_equity_cap", code: "3010", name: "Owner Capital", category: "EQUITY", subCategory: "CAPITAL", partyType: null, isSystem: true, isActive: true, openingBalance: 100000 }
  );
  for (let i = 4; i <= EXPECTED_SOURCE_COUNTS.accounts; i++) {
    accounts.push({
      id: `acc_extra_${i}`,
      code: `15${String(i).padStart(2, "0")}`,
      name: `Account ${i}`,
      category: "ASSET",
      subCategory: "RECEIVABLE",
      partyType: "CUSTOMER",
      isSystem: false,
      isActive: true,
      openingBalance: 0,
    });
  }

  const stoneColors = [
    { name: "Red Fantasy", description: "Granite", isActive: true, hexCode: "#A52A2A" },
    { name: "Paradiso", description: "Granite", isActive: true, hexCode: "#7D4E57" },
    { name: "Ocean Green", description: "Marble", isActive: true, hexCode: "#2E8B57" },
  ];

  const rawBlocks = [];
  for (let i = 1; i <= EXPECTED_SOURCE_COUNTS.raw_blocks; i++) {
    rawBlocks.push({
      blockNumber: `BLK-${String(i).padStart(3, "0")}`,
      purchaseDate: 1795000000000 + i * 1000,
      purchaseDateString: "2026-11-20",
      supplierName: "Quarry Supplier",
      stoneColor: stoneColors[(i - 1) % 3].name,
      vehicleNumber: `QTA-${i}`,
      weightTons: 20,
      ratePerTon: 10000,
      purchaseCost: 200000,
      freightCost: 15000,
      totalLandedCost: 215000,
      cuttingStatus: "RAW",
      notes: "",
      producedSqft: 0,
      costPerSqft: 0,
      purchaseStatus: "FINALIZED",
      provisionalRate: 0,
      auditHistoryJson: "[]",
    });
  }

  const finishedSlabs = [];
  for (let i = 1; i <= EXPECTED_SOURCE_COUNTS.finished_slabs; i++) {
    finishedSlabs.push({
      slabId: `SLB-${String(i).padStart(3, "0")}`,
      blockNumber: "BLK-001",
      stoneColor: stoneColors[(i - 1) % 3].name,
      dateProduced: 1795100000000 + i * 1000,
      totalSqft: 100,
      soldSqft: 20,
      availableSqft: 80,
      costPerSqft: 300,
      sellingRatePerSqft: 500,
      status: "PARTIALLY_SOLD",
      lengthInches: 96,
      widthInches: 60,
      quantityPieces: 5,
      notes: "",
    });
  }

  const cuttingRecords = [];
  for (let i = 1; i <= EXPECTED_SOURCE_COUNTS.cutting_records; i++) {
    cuttingRecords.push({
      id: `CUT-${i}`,
      blockNumber: `BLK-00${i}`,
      cuttingDate: 1795050000000 + i * 1000,
      cuttingDateString: "2026-11-21",
      cutterCharges: 50000,
      cutterName: "Top Stone",
      producedSqft: 400,
      wasteTons: 1.5,
      status: "COMPLETED",
      notes: "",
      cuttingRatePerTon: 8000,
      dispatchWeightTons: 20,
      bladeCharges: 1000,
      laborCharges: 500,
      loadingUnloadingCharges: 500,
      transportCharges: 1000,
      totalCuttingCost: 53000,
      paidAmount: 20000,
      completionDateString: "2026-11-22",
      wastageSqft: 10,
    });
  }

  const transactions = [];
  for (let i = 1; i <= EXPECTED_SOURCE_COUNTS.transactions; i++) {
    transactions.push({
      id: `TXN-${String(i).padStart(3, "0")}`,
      date: 1795000000000 + i * 1000,
      dateString: "2026-11-20",
      type: i === 1 ? "PURCHASE" : "EXPENSE",
      partyName: "Test Party",
      description: `Transaction ${i}`,
      amount: 10000,
      paymentMethod: "Cash",
      cashAccountId: "acc_cash_muhammad",
      createdAt: 1795000000000 + i * 1000,
      isReversed: false,
      purchaseStatus: "FINALIZED",
    });
  }

  const journalEntries = [];
  const journalLines = [];
  let jlSeq = 1;
  for (let i = 1; i <= EXPECTED_SOURCE_COUNTS.journal_entries; i++) {
    const jeId = `JE-${String(i).padStart(3, "0")}`;
    journalEntries.push({
      id: jeId,
      transactionId: `TXN-${String(i).padStart(3, "0")}`,
      date: 1795000000000 + i * 1000,
      reference: `REF-${i}`,
      description: `Entry ${i}`,
    });
    // Distribute 140 journal lines across 60 balanced entries (first 20 get 3 lines, rest get 2 lines)
    if (i <= 20) {
      journalLines.push(
        { id: jlSeq++, journalEntryId: jeId, accountId: "acc_inv_raw", accountName: "Raw Block Inventory", debit: 6000, credit: 0, description: "Debit A" },
        { id: jlSeq++, journalEntryId: jeId, accountId: "acc_inv_raw", accountName: "Raw Block Inventory", debit: 4000, credit: 0, description: "Debit B" },
        { id: jlSeq++, journalEntryId: jeId, accountId: "acc_cash_muhammad", accountName: "Cash Muhammad", debit: 0, credit: 10000, description: "Credit Cash" }
      );
    } else {
      journalLines.push(
        { id: jlSeq++, journalEntryId: jeId, accountId: "acc_inv_raw", accountName: "Raw Block Inventory", debit: 10000, credit: 0, description: "Debit" },
        { id: jlSeq++, journalEntryId: jeId, accountId: "acc_cash_muhammad", accountName: "Cash Muhammad", debit: 0, credit: 10000, description: "Credit" }
      );
    }
  }

  const auditLogs = [];
  for (let i = 1; i <= EXPECTED_SOURCE_COUNTS.audit_logs; i++) {
    auditLogs.push({
      id: i,
      timestamp: 1795000000000 + i * 1000,
      action: "TEST_ACTION",
      details: `Audit entry ${i}`,
    });
  }

  return JSON.stringify({
    version: 6,
    app: "SalZa Stone",
    timestamp: 1795705643000,
    createdDate: "2026-11-26 15:07:23",
    accounts,
    transactions,
    journal_entries: journalEntries,
    journal_lines: journalLines,
    raw_blocks: rawBlocks,
    finished_slabs: finishedSlabs,
    cutting_records: cuttingRecords,
    stone_colors: stoneColors,
    slab_widths: [],
    audit_logs: auditLogs,
  });
}

function makeOwnerDocReader(valid = true) {
  return async (path) => {
    if (!valid) return { exists: () => false, data: () => undefined };
    if (path === `organizations/${EXPECTED_ORG_ID}/members/${EXPECTED_OWNER_UID}`) {
      return {
        exists: () => true,
        data: () => ({
          uid: EXPECTED_OWNER_UID,
          email: EXPECTED_OWNER_EMAIL,
          role: "ADMIN",
          isActive: true,
        }),
      };
    }
    if (path === `organizations/${EXPECTED_ORG_ID}`) {
      return {
        exists: () => true,
        data: () => ({
          orgId: EXPECTED_ORG_ID,
          ownerUid: EXPECTED_OWNER_UID,
        }),
      };
    }
    return { exists: () => false, data: () => undefined };
  };
}

test("Owner-Only One-Time Historical Migration Service", async (t) => {
  await t.test("Owner verification accepts only root owner ADMIN on exact project/db/org with liveSyncEnabled=false", async () => {
    const ok = await verifyOwnerMigrationEligibility({
      identity: {
        uid: EXPECTED_OWNER_UID,
        email: EXPECTED_OWNER_EMAIL,
        displayName: "Owner",
        photoUrl: null,
        providerIds: ["google.com"],
        emailVerified: true,
      },
      firestore: null,
      projectId: EXPECTED_PROJECT_ID,
      boundDatabaseId: EXPECTED_DATABASE_ID,
      liveSyncEnabled: false,
      emulatorMode: false,
      docReader: makeOwnerDocReader(true),
    });
    assert.equal(ok.eligible, true);
    assert.equal(ok.authorization.role, "ADMIN");
    assert.equal(ok.authorization.isRootOwner, true);

    const wrongUser = await verifyOwnerMigrationEligibility({
      identity: {
        uid: "other_uid",
        email: "other@gmail.com",
        displayName: "Other",
        photoUrl: null,
        providerIds: ["google.com"],
        emailVerified: true,
      },
      firestore: null,
      projectId: EXPECTED_PROJECT_ID,
      boundDatabaseId: EXPECTED_DATABASE_ID,
      liveSyncEnabled: false,
      emulatorMode: false,
      docReader: makeOwnerDocReader(true),
    });
    assert.equal(wrongUser.eligible, false);

    const missingMembership = await verifyOwnerMigrationEligibility({
      identity: {
        uid: EXPECTED_OWNER_UID,
        email: EXPECTED_OWNER_EMAIL,
        displayName: "Owner",
        photoUrl: null,
        providerIds: ["google.com"],
        emailVerified: true,
      },
      firestore: null,
      projectId: EXPECTED_PROJECT_ID,
      boundDatabaseId: EXPECTED_DATABASE_ID,
      liveSyncEnabled: false,
      emulatorMode: false,
      docReader: makeOwnerDocReader(false),
    });
    assert.equal(missingMembership.eligible, false);
    assert.match(missingMembership.reason, /No membership record found/);

    const emulatorBlocked = await verifyOwnerMigrationEligibility({
      identity: {
        uid: EXPECTED_OWNER_UID,
        email: EXPECTED_OWNER_EMAIL,
        displayName: "Owner",
        photoUrl: null,
        providerIds: ["google.com"],
        emailVerified: true,
      },
      firestore: null,
      projectId: EXPECTED_PROJECT_ID,
      boundDatabaseId: EXPECTED_DATABASE_ID,
      liveSyncEnabled: false,
      emulatorMode: true,
      docReader: makeOwnerDocReader(true),
    });
    assert.equal(emulatorBlocked.eligible, false);
    assert.match(emulatorBlocked.reason, /Emulator mode/);
  });

  await t.test("Rejects stale backup counts and validates exact 533-source / 667-Firestore projection + rule compliance", async () => {
    const staleParsed = JSON.parse(buildGenuine533BackupJson());
    staleParsed.finished_slabs = staleParsed.finished_slabs.slice(0, 40);
    const staleResult = await parseAndValidateHistoricalBackup({
      jsonText: JSON.stringify(staleParsed),
      fileName: "stale.json",
      fileSizeBytes: 1000,
      actorUid: EXPECTED_OWNER_UID,
      actorEmail: EXPECTED_OWNER_EMAIL,
    });
    assert.equal(staleResult.isValid, false);
    assert.ok(staleResult.errors.some((e) => e.includes("finished_slabs")));

    const genuineJson = buildGenuine533BackupJson();
    const valid = await parseAndValidateHistoricalBackup({
      jsonText: genuineJson,
      fileName: "SalZaStone_Backup_20261126_150724.json",
      fileSizeBytes: genuineJson.length,
      actorUid: EXPECTED_OWNER_UID,
      actorEmail: EXPECTED_OWNER_EMAIL,
    });

    assert.equal(valid.isValid, true, `Errors: ${valid.errors.join("; ")}`);
    assert.equal(valid.totalSourceRecords, EXPECTED_TOTAL_SOURCE_RECORDS);
    assert.equal(valid.totalCompanionFinancialDocs, EXPECTED_FINANCIAL_COMPANION_DOCS);
    assert.equal(valid.totalProjectedDocs, EXPECTED_TOTAL_FIRESTORE_DOCS);
    assert.equal(valid.trialBalanceDelta, 0);
    assert.ok(valid.batches.every((b) => b.operations.length <= MAX_OPS_PER_BATCH));

    // Verify strict operational/financial split & audit log rules compatibility
    const sampleRawBlock = valid.documents.find((d) => d.collection === "raw_blocks");
    assert.ok(sampleRawBlock);
    assert.equal("supplierName" in sampleRawBlock.payload, false);
    assert.equal("purchaseCost" in sampleRawBlock.payload, false);

    const sampleCrFin = valid.documents.find((d) => d.collection === "cutting_record_financials");
    assert.ok(sampleCrFin);
    assert.equal(sampleCrFin.payload["id"], sampleCrFin.documentId);
    assert.equal(sampleCrFin.payload["recordId"], sampleCrFin.documentId);
    assert.ok("cuttingRatePerTon" in sampleCrFin.payload);

    const sampleAudit = valid.documents.find((d) => d.collection === "audit_logs");
    assert.ok(sampleAudit);
    assert.equal(sampleAudit.payload["isMigratedHistoricalLog"], true);
    assert.equal(sampleAudit.payload["migrationActorUid"], EXPECTED_OWNER_UID);
    assert.equal(sampleAudit.payload["migrationActorEmail"], EXPECTED_OWNER_EMAIL);
    assert.ok(sampleAudit.payload["timestamp"] instanceof Timestamp);
    assert.equal("authorUid" in sampleAudit.payload, false);
    assert.equal("authorEmail" in sampleAudit.payload, false);
  });

  await t.test("Pre-check skips identical remote docs and blocks conflicting docs without overwriting", async () => {
    const valid = await parseAndValidateHistoricalBackup({
      jsonText: buildGenuine533BackupJson(),
      fileName: "SalZaStone_Backup_20261126_150724.json",
      fileSizeBytes: 100,
      actorUid: EXPECTED_OWNER_UID,
      actorEmail: EXPECTED_OWNER_EMAIL,
    });

    const firstAcc = valid.documents.find((d) => d.collection === "accounts");
    const firstTxn = valid.documents.find((d) => d.collection === "transactions");
    assert.ok(firstAcc && firstTxn);

    // 1 identical account, 1 conflicting transaction
    const reader = async (_orgId, col) => {
      if (col === "accounts") {
        return [{ id: firstAcc.documentId, data: { ...firstAcc.payload, updatedAt: { seconds: 999, nanoseconds: 0 } } }];
      }
      if (col === "transactions") {
        return [{ id: firstTxn.documentId, data: { ...firstTxn.payload, amount: 999999 } }];
      }
      return [];
    };

    const preCheck = await runRemoteConflictPreCheck({
      validation: valid,
      firestore: null,
      boundDatabaseId: EXPECTED_DATABASE_ID,
      collectionReader: reader,
    });

    assert.equal(preCheck.totalIdenticalSkipped, 1);
    assert.equal(preCheck.totalConflicts, 1);
    assert.equal(preCheck.totalPendingCreate, EXPECTED_TOTAL_FIRESTORE_DOCS - 2);
    assert.equal(preCheck.canExecute, false);

    const ownerVerification = await verifyOwnerMigrationEligibility({
      identity: {
        uid: EXPECTED_OWNER_UID,
        email: EXPECTED_OWNER_EMAIL,
        displayName: "Owner",
        photoUrl: null,
        providerIds: ["google.com"],
        emailVerified: true,
      },
      firestore: null,
      projectId: EXPECTED_PROJECT_ID,
      boundDatabaseId: EXPECTED_DATABASE_ID,
      liveSyncEnabled: false,
      emulatorMode: false,
      docReader: makeOwnerDocReader(true),
    });

    let writeCalls = 0;
    const blockedExec = await executeApprovedHistoricalMigration({
      ownerVerification,
      validation: valid,
      firestore: null,
      boundDatabaseId: EXPECTED_DATABASE_ID,
      collectionReader: reader,
      batchExecutor: {
        writeBatchDocuments: async () => {
          writeCalls++;
        },
      },
    });
    assert.equal(blockedExec.status, "BLOCKED");
    assert.equal(blockedExec.conflictCount, 1);
    assert.equal(writeCalls, 0);
  });

  await t.test("Executes resumable idempotent batches, skips already-written docs on resume, and verifies live read-back", async () => {
    const valid = await parseAndValidateHistoricalBackup({
      jsonText: buildGenuine533BackupJson(),
      fileName: "SalZaStone_Backup_20261126_150724.json",
      fileSizeBytes: 100,
      actorUid: EXPECTED_OWNER_UID,
      actorEmail: EXPECTED_OWNER_EMAIL,
    });
    const ownerVerification = await verifyOwnerMigrationEligibility({
      identity: {
        uid: EXPECTED_OWNER_UID,
        email: EXPECTED_OWNER_EMAIL,
        displayName: "Owner",
        photoUrl: null,
        providerIds: ["google.com"],
        emailVerified: true,
      },
      firestore: null,
      projectId: EXPECTED_PROJECT_ID,
      boundDatabaseId: EXPECTED_DATABASE_ID,
      liveSyncEnabled: false,
      emulatorMode: false,
      docReader: makeOwnerDocReader(true),
    });

    // In-memory remote Firestore map
    const remoteStore = new Map();
    const reader = async (_orgId, col) => {
      const list = [];
      for (const [fullPath, data] of remoteStore.entries()) {
        if (fullPath.startsWith(`organizations/${EXPECTED_ORG_ID}/${col}/`)) {
          const docId = fullPath.split("/").pop();
          list.push({ id: docId, data });
        }
      }
      return list;
    };

    // Simulate interruption on batch #4 (transactions)
    let failTransactionsOnce = true;
    const partialRes = await executeApprovedHistoricalMigration({
      ownerVerification,
      validation: valid,
      firestore: null,
      boundDatabaseId: EXPECTED_DATABASE_ID,
      collectionReader: reader,
      batchExecutor: {
        writeBatchDocuments: async (docs) => {
          if (failTransactionsOnce && docs[0]?.collection === "transactions") {
            failTransactionsOnce = false;
            throw new Error("Simulated transient network interruption");
          }
          for (const d of docs) {
            remoteStore.set(d.fullPath, { ...d.payload });
          }
        },
      },
    });

    assert.equal(partialRes.status, "PARTIAL");
    assert.ok(partialRes.createdCount > 0);
    assert.ok(partialRes.failedCount > 0);

    // Resume safely — already-written docs must be skipped with zero overwrites
    const resumeRes = await executeApprovedHistoricalMigration({
      ownerVerification,
      validation: valid,
      firestore: null,
      boundDatabaseId: EXPECTED_DATABASE_ID,
      collectionReader: reader,
      batchExecutor: {
        writeBatchDocuments: async (docs) => {
          for (const d of docs) {
            assert.equal(remoteStore.has(d.fullPath), false, `Must never overwrite ${d.fullPath}`);
            remoteStore.set(d.fullPath, { ...d.payload });
          }
        },
      },
    });

    assert.equal(resumeRes.status, "SUCCESS");
    assert.equal(resumeRes.createdCount + resumeRes.identicalSkippedCount, EXPECTED_TOTAL_FIRESTORE_DOCS);
    assert.equal(resumeRes.identicalSkippedCount, partialRes.createdCount);
    assert.ok(resumeRes.readBackVerification);
    assert.equal(resumeRes.readBackVerification.allCountsMatch, true);
    assert.equal(resumeRes.readBackVerification.totalReadBack, EXPECTED_TOTAL_FIRESTORE_DOCS);
    assert.equal(resumeRes.readBackVerification.isAccountingBalanced, true);
  });

  await t.test("Normalizes Room legacy statuses cleanly (RATE_PENDING, PENDING, casing/spaces, REVERSED) and omits blank purchaseStatus on non-PURCHASE txns", async () => {
    const parsed = JSON.parse(buildGenuine533BackupJson());

    // Simulate Room legacy & Phase 3C-8 real production raw_blocks states (RF003/PR005/GR001 patterns + REVERSED 0-weight)
    parsed.raw_blocks[0].cuttingStatus = "processing";
    parsed.raw_blocks[0].purchaseStatus = "RATE_PENDING";
    parsed.raw_blocks[1].cuttingStatus = "in cutting";
    parsed.raw_blocks[1].purchaseStatus = " pending ";
    parsed.raw_blocks[2].cuttingStatus = "PROCESSING";
    parsed.raw_blocks[2].purchaseStatus = "PENDING_RATE";
    parsed.raw_blocks[3].cuttingStatus = "SOLD_RAW";
    parsed.raw_blocks[3].purchaseStatus = "revised";
    parsed.raw_blocks[4].cuttingStatus = "REVERSED";
    parsed.raw_blocks[4].purchaseStatus = "REVERSED";
    parsed.raw_blocks[4].weightTons = 0;

    // Legacy whitespace/casing in cutting_records and finished_slabs
    parsed.cutting_records[0].status = "partial";
    parsed.cutting_records[1].status = "processing";
    parsed.finished_slabs[0].status = "in stock";

    // Blank purchaseStatus on non-PURCHASE expense txn should be omitted; PURCHASE with RATE_PENDING should normalize
    parsed.transactions[0].purchaseStatus = "RATE_PENDING";
    parsed.transactions[1].purchaseStatus = "";

    const res = await parseAndValidateHistoricalBackup({
      jsonText: JSON.stringify(parsed),
      fileName: "legacy_variants.json",
      fileSizeBytes: 5000,
      actorUid: EXPECTED_OWNER_UID,
      actorEmail: EXPECTED_OWNER_EMAIL,
    });

    assert.equal(res.isValid, true, `Errors: ${res.errors.join("; ")}`);
    assert.ok(res.warnings.length >= 6);

    const blk0 = res.documents.find((d) => d.collection === "raw_blocks" && d.documentId === "BLK-001");
    const blk1 = res.documents.find((d) => d.collection === "raw_blocks" && d.documentId === "BLK-002");
    const blk4 = res.documents.find((d) => d.collection === "raw_blocks" && d.documentId === "BLK-005");
    assert.equal(blk0?.payload["cuttingStatus"], "PROCESSING");
    assert.equal(blk0?.payload["purchaseStatus"], "PENDING_RATE");
    assert.equal(blk1?.payload["cuttingStatus"], "IN_CUTTING");
    assert.equal(blk1?.payload["purchaseStatus"], "PENDING_RATE");
    assert.equal(blk4?.payload["cuttingStatus"], "REVERSED");
    assert.equal(blk4?.payload["purchaseStatus"], "REVERSED");

    const txn0 = res.documents.find((d) => d.collection === "transactions" && d.documentId === "TXN-001");
    const txn1 = res.documents.find((d) => d.collection === "transactions" && d.documentId === "TXN-002");
    assert.equal(txn0?.payload["purchaseStatus"], "PENDING_RATE");
    assert.equal("purchaseStatus" in (txn1?.payload ?? {}), false);

    // Every single projected doc must pass validateProjectedDocAgainstFirestoreRules
    for (const doc of res.documents) {
      const errs = validateProjectedDocAgainstFirestoreRules(doc, {
        uid: EXPECTED_OWNER_UID,
        email: EXPECTED_OWNER_EMAIL,
      });
      assert.deepEqual(errs, [], `Unexpected rule violation on ${doc.fullPath}`);
    }
  });

  await t.test("Rejects unmappable enum values, blank PURCHASE status, and rule violations across collections without inventing defaults", async () => {
    const parsed = JSON.parse(buildGenuine533BackupJson());
    parsed.raw_blocks[0].cuttingStatus = "";
    parsed.raw_blocks[1].purchaseStatus = "BOGUS_PURCHASE_STATE";
    parsed.finished_slabs[0].totalSqft = 0;
    parsed.finished_slabs[0].soldSqft = 0;
    parsed.finished_slabs[0].availableSqft = 0;
    parsed.finished_slabs[0].status = "IN_STOCK";
    parsed.cutting_records[0].status = "UNKNOWN_CR";
    parsed.cutting_records[0].bladeCharges = -25;
    parsed.transactions[0].purchaseStatus = ""; // TXN-001 is type="PURCHASE"
    parsed.journal_lines[0].debit = -100;

    const res = await parseAndValidateHistoricalBackup({
      jsonText: JSON.stringify(parsed),
      fileName: "invalid_schema.json",
      fileSizeBytes: 5000,
      actorUid: EXPECTED_OWNER_UID,
      actorEmail: EXPECTED_OWNER_EMAIL,
    });

    assert.equal(res.isValid, false);
    assert.ok(res.errors.some((e) => e.includes("cuttingStatus")), `Expected cuttingStatus error in ${res.errors.join("; ")}`);
    assert.ok(res.errors.some((e) => e.includes("purchaseStatus") && e.includes("BOGUS_PURCHASE_STATE")));
    assert.ok(res.errors.some((e) => e.includes("totalSqft") && e.includes("SLB-001")));
    assert.ok(res.errors.some((e) => e.includes("cutting_records") && e.includes("UNKNOWN_CR")));
    assert.ok(res.errors.some((e) => e.includes("bladeCharges")));
    assert.ok(res.errors.some((e) => e.includes("TXN-001") && e.includes("purchaseStatus")));
    assert.ok(res.errors.some((e) => e.includes("debit") && e.includes("must be >= 0")));
  });

  await t.test("40 existing Tier-1 docs (37 accounts + 3 stone_colors) skip cleanly without overwrite while tier2_raw_blocks_batch_1 surfaces Phase 3C-8 diagnostics on permission-denied", async () => {
    const parsed = JSON.parse(buildGenuine533BackupJson());
    parsed.raw_blocks[0].cuttingStatus = "PROCESSING";
    parsed.raw_blocks[0].purchaseStatus = "PENDING_RATE";

    const valid = await parseAndValidateHistoricalBackup({
      jsonText: JSON.stringify(parsed),
      fileName: "SalZaStone_Backup_20261126_150724.json",
      fileSizeBytes: 5000,
      actorUid: EXPECTED_OWNER_UID,
      actorEmail: EXPECTED_OWNER_EMAIL,
    });
    assert.equal(valid.isValid, true, `Errors: ${valid.errors.join("; ")}`);

    const ownerVerification = await verifyOwnerMigrationEligibility({
      identity: {
        uid: EXPECTED_OWNER_UID,
        email: EXPECTED_OWNER_EMAIL,
        displayName: "Owner",
        photoUrl: null,
        providerIds: ["google.com"],
        emailVerified: true,
      },
      firestore: null,
      projectId: EXPECTED_PROJECT_ID,
      boundDatabaseId: EXPECTED_DATABASE_ID,
      liveSyncEnabled: false,
      emulatorMode: false,
      docReader: makeOwnerDocReader(true),
    });

    // Seed exact 40 existing Tier-1 docs (37 accounts + 3 stone_colors) in remoteStore
    const remoteStore = new Map();
    for (const d of valid.documents) {
      if (d.syncOrderTier === 1) {
        remoteStore.set(d.fullPath, { ...d.payload, updatedAt: { seconds: 1000, nanoseconds: 0 } });
      }
    }
    assert.equal(remoteStore.size, 40);

    const reader = async (_orgId, col) => {
      const list = [];
      for (const [fullPath, data] of remoteStore.entries()) {
        if (fullPath.startsWith(`organizations/${EXPECTED_ORG_ID}/${col}/`)) {
          list.push({ id: fullPath.split("/").pop(), data });
        }
      }
      return list;
    };

    const execRes = await executeApprovedHistoricalMigration({
      ownerVerification,
      validation: valid,
      firestore: null,
      boundDatabaseId: EXPECTED_DATABASE_ID,
      collectionReader: reader,
      batchExecutor: {
        writeBatchDocuments: async (docs) => {
          for (const d of docs) {
            assert.notEqual(d.syncOrderTier, 1, `Must never overwrite existing Tier-1 doc ${d.fullPath}`);
          }
          if (docs[0]?.collection === "raw_blocks") {
            throw new Error("Missing or insufficient permissions.");
          }
        },
      },
    });

    assert.equal(execRes.status, "FAILED");
    assert.equal(execRes.createdCount, 0);
    assert.equal(execRes.identicalSkippedCount, 40);
    assert.equal(execRes.failedCount, 627);
    assert.equal(execRes.conflictCount, 0);
    assert.match(execRes.errorMessage ?? "", /tier2_raw_blocks_batch_1/);
    assert.match(execRes.errorMessage ?? "", /Phase 3C-8 records in batch: BLK-001\(cuttingStatus=PROCESSING,purchaseStatus=PENDING_RATE\)/);
  });

  await t.test("Restricts historical migration exceptions in validateProjectedDocAgainstFirestoreRules strictly to Root Owner and handles missing PURCHASE status / -0 safely", async () => {
    const parsed = JSON.parse(buildGenuine533BackupJson());
    parsed.raw_blocks[0].cuttingStatus = "REVERSED";
    parsed.raw_blocks[0].purchaseStatus = "REVERSED";
    parsed.raw_blocks[0].weightTons = 0;
    parsed.finished_slabs[0].status = "PARTIALLY_SOLD";
    parsed.finished_slabs[1].quantityPieces = -0;
    parsed.cutting_records[0].status = "REVERSED";
    parsed.transactions[0].isReversed = true;

    const ownerValid = await parseAndValidateHistoricalBackup({
      jsonText: JSON.stringify(parsed),
      fileName: "root_owner_exceptions.json",
      fileSizeBytes: 5000,
      actorUid: EXPECTED_OWNER_UID,
      actorEmail: EXPECTED_OWNER_EMAIL,
    });
    assert.equal(ownerValid.isValid, true, `Errors: ${ownerValid.errors.join("; ")}`);

    // Quantity -0 normalized to +0 integer
    const slb1 = ownerValid.documents.find((d) => d.collection === "finished_slabs" && d.documentId === "SLB-002");
    assert.ok(slb1);
    assert.equal(Object.is(slb1.payload["quantityPieces"], -0), false);
    assert.equal(slb1.payload["quantityPieces"], 0);

    // Non-root-owner ADMIN/MANAGER fails rule validation on historical exceptions
    const nonOwnerAdmin = { uid: "ordinary_admin_uid", email: "admin@salzastone.com" };
    const revBlock = ownerValid.documents.find((d) => d.collection === "raw_blocks" && d.documentId === "BLK-001");
    const partialSlab = ownerValid.documents.find((d) => d.collection === "finished_slabs" && d.documentId === "SLB-001");
    const revCut = ownerValid.documents.find((d) => d.collection === "cutting_records" && d.documentId === "CUT-1");
    const revTxn = ownerValid.documents.find((d) => d.collection === "transactions" && d.documentId === "TXN-001");
    const histAudit = ownerValid.documents.find((d) => d.collection === "audit_logs");
    assert.ok(revBlock && partialSlab && revCut && revTxn && histAudit);

    assert.ok(validateProjectedDocAgainstFirestoreRules(revBlock, nonOwnerAdmin).some((e) => e.includes("Root Owner")));
    assert.ok(validateProjectedDocAgainstFirestoreRules(partialSlab, nonOwnerAdmin).some((e) => e.includes("Root Owner")));
    assert.ok(validateProjectedDocAgainstFirestoreRules(revCut, nonOwnerAdmin).some((e) => e.includes("Root Owner")));
    assert.ok(validateProjectedDocAgainstFirestoreRules(revTxn, nonOwnerAdmin).some((e) => e.includes("Root Owner")));
    assert.ok(validateProjectedDocAgainstFirestoreRules(histAudit, nonOwnerAdmin).some((e) => e.includes("Root Owner")));

    // Missing purchaseStatus on PURCHASE transaction or raw_blocks must fail without inventing defaults
    const missingPs = JSON.parse(buildGenuine533BackupJson());
    delete missingPs.transactions[0].purchaseStatus;
    delete missingPs.raw_blocks[0].purchaseStatus;
    const missingRes = await parseAndValidateHistoricalBackup({
      jsonText: JSON.stringify(missingPs),
      fileName: "missing_purchase_status.json",
      fileSizeBytes: 5000,
      actorUid: EXPECTED_OWNER_UID,
      actorEmail: EXPECTED_OWNER_EMAIL,
    });
    assert.equal(missingRes.isValid, false);
    assert.ok(missingRes.errors.some((e) => e.includes("TXN-001") && e.includes("purchaseStatus")));
    assert.ok(missingRes.errors.some((e) => e.includes("BLK-001") && e.includes("purchaseStatus")));
  });

  await t.test("Rejects stale 362-record backup counts, verifies expected genuine SHA-256 constant, and blocks imbalanced manifest execution", async () => {
    assert.equal(
      EXPECTED_GENUINE_BACKUP_SHA256,
      "3bbc6e5fb544f10acb827e760dcf3235e4a1eb286a4e66263363ed2926e47aa1"
    );

    const stale362 = JSON.parse(buildGenuine533BackupJson());
    stale362.accounts = stale362.accounts.slice(0, 36);
    stale362.transactions = stale362.transactions.slice(0, 47);
    stale362.journal_entries = stale362.journal_entries.slice(0, 45);
    stale362.journal_lines = stale362.journal_lines.slice(0, 102);
    stale362.raw_blocks = stale362.raw_blocks.slice(0, 10);
    stale362.finished_slabs = stale362.finished_slabs.slice(0, 40);
    stale362.audit_logs = stale362.audit_logs.slice(0, 76);

    const staleRes = await parseAndValidateHistoricalBackup({
      jsonText: JSON.stringify(stale362),
      fileName: "SalZaStone_Backup_20261126_082205_a50885f1.json",
      fileSizeBytes: 130928,
      actorUid: EXPECTED_OWNER_UID,
      actorEmail: EXPECTED_OWNER_EMAIL,
    });
    assert.equal(staleRes.isValid, false);
    assert.equal(staleRes.totalSourceRecords, 362);
    assert.ok(staleRes.errors.some((e) => e.includes("expected 533, found 362")));

    const valid = await parseAndValidateHistoricalBackup({
      jsonText: buildGenuine533BackupJson(),
      fileName: "SalZaStone_Backup_20261126_150724.json",
      fileSizeBytes: 5000,
      actorUid: EXPECTED_OWNER_UID,
      actorEmail: EXPECTED_OWNER_EMAIL,
    });
    const ownerVerification = await verifyOwnerMigrationEligibility({
      identity: {
        uid: EXPECTED_OWNER_UID,
        email: EXPECTED_OWNER_EMAIL,
        displayName: "Owner",
        photoUrl: null,
        providerIds: ["google.com"],
        emailVerified: true,
      },
      firestore: null,
      projectId: EXPECTED_PROJECT_ID,
      boundDatabaseId: EXPECTED_DATABASE_ID,
      liveSyncEnabled: false,
      emulatorMode: false,
      docReader: makeOwnerDocReader(true),
    });

    let writesAttempted = 0;
    const blockedImbalance = await executeApprovedHistoricalMigration({
      ownerVerification,
      validation: { ...valid, trialBalanceDelta: 50 },
      firestore: null,
      boundDatabaseId: EXPECTED_DATABASE_ID,
      collectionReader: async () => [],
      batchExecutor: {
        writeBatchDocuments: async () => {
          writesAttempted++;
        },
      },
    });
    assert.equal(blockedImbalance.status, "BLOCKED");
    assert.equal(writesAttempted, 0);
    assert.match(blockedImbalance.errorMessage ?? "", /Trial Balance imbalance/);
  });
});
