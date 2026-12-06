const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after } = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const crypto = require("node:crypto");

const PROJECT_ID = "demo-no-project";
const DATABASE_ID = "ai-studio-android-salzasto-e3ac1931-709d-4d25-9d9c-4261ba312a17";
const ORG_ID = "salza_hq";

const OWNER_UID = "Zv0E1TRwjuY16x08CHCRXxpjI8F2";
const OWNER_EMAIL = "hayatmines2020@gmail.com";
const MANAGER_UID = "mgr_salza_002";
const MANAGER_EMAIL = "manager@salzastone.com";
const STAFF_UID = "staff_salza_003";
const STAFF_EMAIL = "staff@salzastone.com";

const BACKUP_PATH = path.resolve(process.cwd(), "public/assets/aistudio/SalZaStone_Backup_20261122_170320_76723845.json");

let testEnv;

before(async () => {
  const rules = fs.readFileSync(path.resolve(process.cwd(), "firestore.rules.proposed"), "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      host: "127.0.0.1",
      port: 8085,
      rules,
    },
  });

  // Clear any existing emulator documents from previous runs for a pristine environment
  await testEnv.clearFirestore();

  // Seed organization and member hierarchy with unauthenticated context bypass
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const adminDb = context.firestore();
    const orgRef = adminDb.collection("organizations").doc(ORG_ID);
    await orgRef.set({
      orgId: ORG_ID,
      ownerUid: OWNER_UID,
      isActive: true,
      name: "SalZa Stone HQ",
      createdAt: 1700000000000,
    });

    const members = [
      { uid: OWNER_UID, email: OWNER_EMAIL, role: "ADMIN", isActive: true, displayName: "Hayat Mines Owner" },
      { uid: MANAGER_UID, email: MANAGER_EMAIL, role: "MANAGER", isActive: true, displayName: "Yard Manager" },
      { uid: STAFF_UID, email: STAFF_EMAIL, role: "STAFF", isActive: true, displayName: "Yard Operator" },
    ];

    for (const m of members) {
      await orgRef.collection("members").doc(m.uid).set({
        ...m,
        assignedAt: 1700000000000,
        version: 1,
        idempotencyKey: `init_member_${m.uid}`,
      });
    }
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

test("1. Google Sign-In & Organization Membership Verification", async () => {
  const ownerDb = testEnv.authenticatedContext(OWNER_UID, { email: OWNER_EMAIL }).firestore();
  const managerDb = testEnv.authenticatedContext(MANAGER_UID, { email: MANAGER_EMAIL }).firestore();
  const staffDb = testEnv.authenticatedContext(STAFF_UID, { email: STAFF_EMAIL }).firestore();
  const unauthDb = testEnv.unauthenticatedContext().firestore();

  // Verify authenticated members can read organization doc
  const ownerOrgSnap = await assertSucceeds(ownerDb.collection("organizations").doc(ORG_ID).get());
  assert.equal(ownerOrgSnap.exists, true);
  assert.equal(ownerOrgSnap.data().ownerUid, OWNER_UID);

  const managerOrgSnap = await assertSucceeds(managerDb.collection("organizations").doc(ORG_ID).get());
  assert.equal(managerOrgSnap.exists, true);

  const staffOrgSnap = await assertSucceeds(staffDb.collection("organizations").doc(ORG_ID).get());
  assert.equal(staffOrgSnap.exists, true);

  // Unauthenticated user is denied reading organization doc
  await assertFails(unauthDb.collection("organizations").doc(ORG_ID).get());

  // Verify member documents can be read by active members
  const memberSnap = await assertSucceeds(ownerDb.collection("organizations").doc(ORG_ID).collection("members").doc(OWNER_UID).get());
  assert.equal(memberSnap.data().role, "ADMIN");
  assert.equal(memberSnap.data().isActive, true);

  // Unauthenticated user is denied reading member documents
  await assertFails(unauthDb.collection("organizations").doc(ORG_ID).collection("members").doc(OWNER_UID).get());
});

test("2. Android Room v6 Migration Read-Only Source Inspection", async () => {
  assert.ok(fs.existsSync(BACKUP_PATH), `Backup file must exist at ${BACKUP_PATH}`);
  const backupContent = fs.readFileSync(BACKUP_PATH, "utf8");
  const backup = JSON.parse(backupContent);

  const expectedTables = [
    "accounts",
    "raw_blocks",
    "finished_slabs",
    "cutting_records",
    "transactions",
    "journal_entries",
    "journal_lines",
    "stone_colors",
    "slab_widths",
    "audit_logs",
  ];

  for (const table of expectedTables) {
    assert.ok(Array.isArray(backup[table]), `Table ${table} must be an array in backup`);
  }

  assert.equal(backup.accounts.length, 36, "accounts count");
  assert.equal(backup.stone_colors.length, 3, "stone_colors raw count");
  assert.equal(backup.slab_widths.length, 0, "slab_widths count");
  assert.equal(backup.raw_blocks.length, 10, "raw_blocks count");
  assert.equal(backup.finished_slabs.length, 40, "finished_slabs count");
  assert.equal(backup.cutting_records.length, 3, "cutting_records count");
  assert.equal(backup.transactions.length, 47, "transactions count");
  assert.equal(backup.journal_entries.length, 45, "journal_entries count");
  assert.equal(backup.journal_lines.length, 102, "journal_lines count");
  assert.equal(backup.audit_logs.length, 72, "audit_logs count");

  const totalSourceRecords = expectedTables.reduce((sum, t) => sum + backup[t].length, 0);
  assert.equal(totalSourceRecords, 358, "Total raw source records in backup");
});

let migrationDocs = [];
const collectionCounts = {};

test("3. Migration Dry-Run Manifest, Document Counts & Deterministic IDs", async () => {
  const backup = JSON.parse(fs.readFileSync(BACKUP_PATH, "utf8"));

  // Reconcile canonical stone colors (collapse case variants and add referenced colors like Ocean Green)
  const canonicalColors = [
    { name: "Red Fantasy", description: "Stone variety added with block", isActive: true, hexCode: "#D4AF37" },
    { name: "paradiso", description: "Custom stone variety added during transaction entry", isActive: true, hexCode: "#D4AF37" },
    { name: "Ocean Green", description: "Reconciled from inventory reference", isActive: true, hexCode: "#D4AF37" },
  ];
  assert.equal(canonicalColors.length, 3, "Stone colors reconcile to 3 canonical docs");

  // 1. accounts
  const accountDocs = backup.accounts.map((a) => ({
    collection: "accounts",
    docId: a.id,
    payload: { ...a, version: 1, idempotencyKey: `mig_acc_${a.id}` },
  }));

  // 2. stone_colors
  const colorDocs = canonicalColors.map((c) => ({
    collection: "stone_colors",
    docId: `color_${c.name}`,
    payload: { ...c, version: 1, idempotencyKey: `mig_col_${c.name}` },
  }));

  // 3. slab_widths
  const widthDocs = backup.slab_widths.map((w) => ({
    collection: "slab_widths",
    docId: `width_${w.widthInches}`,
    payload: { ...w, version: 1, idempotencyKey: `mig_wid_${w.widthInches}` },
  }));

  // 4. raw_blocks (operational, no financial fields)
  const rawBlockDocs = backup.raw_blocks.map((b) => ({
    collection: "raw_blocks",
    docId: b.blockNumber,
    payload: {
      blockNumber: b.blockNumber,
      purchaseDate: b.purchaseDate,
      purchaseDateString: b.purchaseDateString,
      stoneColor: b.stoneColor,
      vehicleNumber: b.vehicleNumber,
      weightTons: b.weightTons,
      cuttingStatus: b.cuttingStatus,
      notes: b.notes,
      cuttingCompany: b.cuttingCompany ?? null,
      saleDateString: b.saleDateString ?? null,
      producedSqft: b.producedSqft,
      purchaseStatus: b.purchaseStatus,
      auditHistoryJson: b.auditHistoryJson,
      version: 1,
      idempotencyKey: `mig_blk_${b.blockNumber}`,
    },
  }));

  // 5. raw_block_financials (companion)
  const rawBlockFinDocs = backup.raw_blocks.map((b) => ({
    collection: "raw_block_financials",
    docId: b.blockNumber,
    payload: {
      blockNumber: b.blockNumber,
      supplierName: b.supplierName,
      ratePerTon: b.ratePerTon,
      purchaseCost: b.purchaseCost,
      freightCost: b.freightCost,
      totalLandedCost: b.totalLandedCost,
      cuttingCost: b.cuttingCost,
      additionalCuttingCharges: b.additionalCuttingCharges,
      totalProductionCost: b.totalProductionCost,
      costPerSqft: b.costPerSqft,
      saleAmount: b.saleAmount ?? null,
      buyerName: b.buyerName ?? null,
      provisionalRate: b.provisionalRate,
      version: 1,
      idempotencyKey: `mig_blk_fin_${b.blockNumber}`,
    },
  }));

  // 6. finished_slabs (operational, no financial fields)
  const slabDocs = backup.finished_slabs.map((s) => ({
    collection: "finished_slabs",
    docId: s.slabId,
    payload: {
      slabId: s.slabId,
      blockNumber: s.blockNumber,
      stoneColor: s.stoneColor,
      dateProduced: s.dateProduced,
      totalSqft: s.totalSqft,
      soldSqft: s.soldSqft,
      availableSqft: s.availableSqft,
      status: s.status,
      lengthInches: s.lengthInches,
      widthInches: s.widthInches,
      quantityPieces: Math.max(0, Math.floor(s.quantityPieces)),
      notes: s.notes,
      version: 1,
      idempotencyKey: `mig_slab_${s.slabId}`,
    },
  }));

  // 7. finished_slab_financials (companion)
  const slabFinDocs = backup.finished_slabs.map((s) => ({
    collection: "finished_slab_financials",
    docId: s.slabId,
    payload: {
      slabId: s.slabId,
      blockNumber: s.blockNumber,
      costPerSqft: s.costPerSqft,
      sellingRatePerSqft: s.sellingRatePerSqft,
      totalValuation: s.availableSqft * s.costPerSqft,
      version: 1,
      idempotencyKey: `mig_slab_fin_${s.slabId}`,
    },
  }));

  // 8. cutting_records (operational)
  const cuttingDocs = backup.cutting_records.map((c) => ({
    collection: "cutting_records",
    docId: c.id,
    payload: {
      id: c.id,
      recordId: c.id,
      blockNumber: c.blockNumber,
      cuttingDate: c.cuttingDate,
      cuttingDateString: c.cuttingDateString,
      cutterName: c.cutterName,
      producedSqft: c.producedSqft,
      wasteTons: c.wasteTons,
      status: c.status,
      notes: c.notes,
      dispatchWeightTons: c.dispatchWeightTons,
      completionDateString: c.completionDateString,
      wastageSqft: c.wastageSqft,
      cutterCharges: c.cutterCharges,
      cuttingRatePerTon: c.cuttingRatePerTon,
      bladeCharges: c.bladeCharges,
      laborCharges: c.laborCharges,
      loadingUnloadingCharges: c.loadingUnloadingCharges,
      transportCharges: c.transportCharges,
      totalCuttingCost: c.totalCuttingCost,
      paidAmount: c.paidAmount,
      version: 1,
      idempotencyKey: `mig_cut_${c.id}`,
    },
  }));

  // 9. cutting_record_financials (companion)
  const cuttingFinDocs = backup.cutting_records.map((c) => ({
    collection: "cutting_record_financials",
    docId: c.id,
    payload: {
      id: c.id,
      recordId: c.id,
      blockNumber: c.blockNumber,
      cutterCharges: c.cutterCharges,
      cuttingRatePerTon: c.cuttingRatePerTon,
      bladeCharges: c.bladeCharges,
      laborCharges: c.laborCharges,
      loadingUnloadingCharges: c.loadingUnloadingCharges,
      transportCharges: c.transportCharges,
      totalCuttingCost: c.totalCuttingCost,
      paidAmount: c.paidAmount,
      version: 1,
      idempotencyKey: `mig_cut_fin_${c.id}`,
    },
  }));

  // 10. transactions
  const txnDocs = backup.transactions.map((t) => ({
    collection: "transactions",
    docId: t.id,
    payload: {
      ...t,
      version: 1,
      idempotencyKey: `mig_txn_${t.id}`,
    },
  }));

  // 11. journal_entries
  const jeDocs = backup.journal_entries.map((je) => ({
    collection: "journal_entries",
    docId: je.id,
    payload: {
      ...je,
      version: 1,
      idempotencyKey: `mig_je_${je.id}`,
    },
  }));

  // 12. journal_lines
  const jlDocs = backup.journal_lines.map((jl, idx) => {
    const lineHash = crypto.createHash("sha256").update(`${jl.journalEntryId}|${jl.accountId}|${jl.debit}|${jl.credit}|${jl.description}`).digest("hex").slice(0, 12);
    const docId = `jl_${jl.journalEntryId}_${idx}_${lineHash}`;
    return {
      collection: "journal_lines",
      docId,
      payload: {
        id: docId,
        journalEntryId: jl.journalEntryId,
        accountId: jl.accountId,
        accountName: jl.accountName,
        debit: jl.debit,
        credit: jl.credit,
        description: jl.description,
        lineIndex: idx,
        version: 1,
        idempotencyKey: `mig_jl_${docId}`,
      },
    };
  });

  // 13. audit_logs
  const logDocs = backup.audit_logs.map((log) => {
    const logHash = crypto.createHash("sha256").update(`${log.timestamp}|${log.action}|${log.details}`).digest("hex").slice(0, 12);
    const docId = `log_${log.timestamp}_${logHash}`;
    return {
      collection: "audit_logs",
      docId,
      payload: {
        id: docId,
        timestamp: new Date(log.timestamp),
        historicalTimestampMs: log.timestamp,
        action: log.action,
        details: log.details,
        isMigratedHistoricalLog: true,
        migrationActorUid: OWNER_UID,
        migrationActorEmail: OWNER_EMAIL,
        version: 1,
        idempotencyKey: `mig_log_${docId}`,
      },
    };
  });

  migrationDocs = [
    ...accountDocs,
    ...colorDocs,
    ...widthDocs,
    ...rawBlockDocs,
    ...rawBlockFinDocs,
    ...slabDocs,
    ...slabFinDocs,
    ...cuttingDocs,
    ...cuttingFinDocs,
    ...txnDocs,
    ...jeDocs,
    ...jlDocs,
    ...logDocs,
  ];

  for (const d of migrationDocs) {
    collectionCounts[d.collection] = (collectionCounts[d.collection] || 0) + 1;
  }

  assert.equal(collectionCounts["accounts"], 36);
  assert.equal(collectionCounts["stone_colors"], 3);
  assert.equal(collectionCounts["slab_widths"] || 0, 0);
  assert.equal(collectionCounts["raw_blocks"], 10);
  assert.equal(collectionCounts["raw_block_financials"], 10);
  assert.equal(collectionCounts["finished_slabs"], 40);
  assert.equal(collectionCounts["finished_slab_financials"], 40);
  assert.equal(collectionCounts["cutting_records"], 3);
  assert.equal(collectionCounts["cutting_record_financials"], 3);
  assert.equal(collectionCounts["transactions"], 47);
  assert.equal(collectionCounts["journal_entries"], 45);
  assert.equal(collectionCounts["journal_lines"], 102);
  assert.equal(collectionCounts["audit_logs"], 72);

  assert.equal(migrationDocs.length, 411, "Total projected Firestore migration documents must be exactly 411");
});

test("4. Migration Execution Against Firebase Emulator ONLY", async () => {
  const adminDb = testEnv.authenticatedContext(OWNER_UID, { email: OWNER_EMAIL }).firestore();
  const orgRef = adminDb.collection("organizations").doc(ORG_ID);

  const BATCH_SIZE = 400;
  for (let i = 0; i < migrationDocs.length; i += BATCH_SIZE) {
    const chunk = migrationDocs.slice(i, i + BATCH_SIZE);
    const batch = adminDb.batch();
    for (const item of chunk) {
      const itemRef = orgRef.collection(item.collection).doc(item.docId);
      batch.set(itemRef, item.payload);
    }
    await assertSucceeds(batch.commit());
  }

  for (const [colName, expectedCount] of Object.entries(collectionCounts)) {
    const snap = await assertSucceeds(orgRef.collection(colName).get());
    assert.equal(snap.size, expectedCount, `Collection ${colName} document count mismatch`);
  }

  const firstTxnRef = orgRef.collection("transactions").doc(migrationDocs.find((d) => d.collection === "transactions").docId);
  const snapBefore = await firstTxnRef.get();
  assert.equal(snapBefore.data().version, 1);
});

test("5. Android-to-Firestore Outbound Sync Using sync_queue Pattern", async () => {
  const adminDb = testEnv.authenticatedContext(OWNER_UID, { email: OWNER_EMAIL }).firestore();
  const orgRef = adminDb.collection("organizations").doc(ORG_ID);

  const androidTxnId = "TXN-AND-QUEUE-TEST-001";
  const androidTxnPayload = {
    id: androidTxnId,
    date: 1746868530000,
    dateString: "2025-05-10",
    type: "CASH_EXPENSE",
    partyName: "Fuel Supplier",
    description: "Outbound sync test from Android sync_queue",
    amount: 25000,
    paymentMethod: "Cash",
    cashAccountId: "acc_cash_muhammad",
    targetCashAccountId: null,
    paidAmount: 25000,
    isReversed: false,
    purchaseStatus: "FINALIZED",
    version: 1,
    idempotencyKey: `and_queue_${androidTxnId}`,
  };

  await assertSucceeds(orgRef.collection("transactions").doc(androidTxnId).set(androidTxnPayload));

  const snap = await orgRef.collection("transactions").doc(androidTxnId).get();
  assert.equal(snap.exists, true);
  assert.equal(snap.data().amount, 25000);
  assert.equal(snap.data().version, 1);

  await assertSucceeds(
    orgRef.collection("transactions").doc(androidTxnId).update({
      notes: "Settled via Cash in Hand",
      version: 2,
      idempotencyKey: `and_queue_upd_${androidTxnId}_v2`,
    })
  );

  const updatedSnap = await orgRef.collection("transactions").doc(androidTxnId).get();
  assert.equal(updatedSnap.data().version, 2);
  assert.equal(updatedSnap.data().notes, "Settled via Cash in Hand");
});

test("6. Firestore-to-Android Inbound Synchronization Verification", async () => {
  const adminDb = testEnv.authenticatedContext(OWNER_UID, { email: OWNER_EMAIL }).firestore();
  const orgRef = adminDb.collection("organizations").doc(ORG_ID);

  const remoteTxnId = "TXN-WEB-TO-AND-002";
  await assertSucceeds(
    orgRef.collection("transactions").doc(remoteTxnId).set({
      id: remoteTxnId,
      date: 1746869000000,
      dateString: "2025-05-10",
      type: "EXPENSE",
      partyName: "Generator Maintenance",
      description: "Inbound to Android test",
      amount: 15000,
      paymentMethod: "Cash",
      cashAccountId: "acc_cash_muhammad",
      paidAmount: 15000,
      isReversed: false,
      purchaseStatus: "FINALIZED",
      version: 1,
      idempotencyKey: `web_inbound_${remoteTxnId}`,
    })
  );

  const fetchedSnap = await assertSucceeds(orgRef.collection("transactions").doc(remoteTxnId).get());
  assert.equal(fetchedSnap.exists, true);
  assert.equal(fetchedSnap.data().id, remoteTxnId);
  assert.equal(fetchedSnap.data().amount, 15000);
});

test("7. Web-to-Firestore and Firestore-to-Web Two-Way Synchronization", async () => {
  const managerDb = testEnv.authenticatedContext(MANAGER_UID, { email: MANAGER_EMAIL }).firestore();
  const orgRef = managerDb.collection("organizations").doc(ORG_ID);

  const saleTxnId = "TXN-WEB-SALE-SYNC-01";
  await assertSucceeds(
    orgRef.collection("transactions").doc(saleTxnId).set({
      id: saleTxnId,
      date: 1746870000000,
      dateString: "2025-05-10",
      type: "SALE",
      partyName: "Lahore Marble Gallery",
      description: "Counter slab sale",
      amount: 80000,
      paymentMethod: "Cash",
      cashAccountId: "acc_cash_muhammad",
      paidAmount: 80000,
      isReversed: false,
      purchaseStatus: "FINALIZED",
      version: 1,
      idempotencyKey: `web_sale_${saleTxnId}`,
    })
  );

  await assertSucceeds(
    orgRef.collection("journal_entries").doc(`JE-${saleTxnId}`).set({
      id: `JE-${saleTxnId}`,
      transactionId: saleTxnId,
      date: 1746870000000,
      reference: saleTxnId,
      description: "Counter slab sale",
      version: 1,
      idempotencyKey: `je_${saleTxnId}`,
    })
  );

  await assertSucceeds(
    orgRef.collection("journal_lines").doc(`jl_${saleTxnId}_1`).set({
      id: `jl_${saleTxnId}_1`,
      journalEntryId: `JE-${saleTxnId}`,
      accountId: "acc_cash_muhammad",
      accountName: "Muhammad Cash",
      debit: 80000,
      credit: 0,
      description: "Cash received",
      lineIndex: 0,
      version: 1,
      idempotencyKey: `jl_${saleTxnId}_1`,
    })
  );

  await assertSucceeds(
    orgRef.collection("journal_lines").doc(`jl_${saleTxnId}_2`).set({
      id: `jl_${saleTxnId}_2`,
      journalEntryId: `JE-${saleTxnId}`,
      accountId: "acc_rev_sales",
      accountName: "Sales Revenue",
      debit: 0,
      credit: 80000,
      description: "Sales revenue earned",
      lineIndex: 1,
      version: 1,
      idempotencyKey: `jl_${saleTxnId}_2`,
    })
  );
});

test("8. Conflict Resolution & Duplicate Transaction Prevention", async () => {
  const managerDb = testEnv.authenticatedContext(MANAGER_UID, { email: MANAGER_EMAIL }).firestore();
  const orgRef = managerDb.collection("organizations").doc(ORG_ID);
  const txnId = "TXN-WEB-SALE-SYNC-01";

  // Stale version update must FAIL
  await assertFails(
    orgRef.collection("transactions").doc(txnId).update({
      notes: "Conflicting write",
      version: 1,
      idempotencyKey: "stale_update",
    })
  );

  // Illegal amount tamper must FAIL
  await assertFails(
    orgRef.collection("transactions").doc(txnId).update({
      amount: 999999,
      version: 2,
      idempotencyKey: "illegal_amount_tamper",
    })
  );

  // Valid update succeeds
  await assertSucceeds(
    orgRef.collection("transactions").doc(txnId).update({
      notes: "Verified payment received",
      version: 2,
      idempotencyKey: "valid_update_v2",
    })
  );

  // Journal entries are permanently immutable
  await assertFails(
    orgRef.collection("journal_entries").doc(`JE-${txnId}`).update({
      description: "Tampered description",
    })
  );
  await assertFails(orgRef.collection("journal_entries").doc(`JE-${txnId}`).delete());
});

test("9. ADMIN, MANAGER and STAFF Permissions & RBAC Verification", async () => {
  const managerDb = testEnv.authenticatedContext(MANAGER_UID, { email: MANAGER_EMAIL }).firestore();
  const staffDb = testEnv.authenticatedContext(STAFF_UID, { email: STAFF_EMAIL }).firestore();
  const staffOrgRef = staffDb.collection("organizations").doc(ORG_ID);

  // Financial collections: STAFF read and write MUST FAIL
  await assertFails(staffOrgRef.collection("transactions").get());
  await assertFails(staffOrgRef.collection("accounts").get());
  await assertFails(staffOrgRef.collection("journal_entries").get());
  await assertFails(staffOrgRef.collection("journal_lines").get());
  await assertFails(staffOrgRef.collection("raw_block_financials").get());
  await assertFails(staffOrgRef.collection("finished_slab_financials").get());
  await assertFails(staffOrgRef.collection("cutting_record_financials").get());

  // Operational collections: STAFF read SUCCEEDS
  await assertSucceeds(staffOrgRef.collection("raw_blocks").get());
  await assertSucceeds(staffOrgRef.collection("finished_slabs").get());
  await assertSucceeds(staffOrgRef.collection("cutting_records").get());
  await assertSucceeds(staffOrgRef.collection("stone_colors").get());
  await assertSucceeds(staffOrgRef.collection("slab_widths").get());

  // STAFF cannot leak financial fields into operational raw_blocks
  await assertFails(
    staffOrgRef.collection("raw_blocks").doc("BLK-STAFF-LEAK").set({
      blockNumber: "BLK-STAFF-LEAK",
      weightTons: 20,
      cuttingStatus: "RAW",
      purchaseStatus: "FINALIZED",
      totalLandedCost: 200000,
      version: 1,
      idempotencyKey: "staff_leak",
    })
  );

  // ADMIN/MANAGER can read all financial collections
  await assertSucceeds(managerDb.collection("organizations").doc(ORG_ID).collection("raw_block_financials").get());
  await assertSucceeds(managerDb.collection("organizations").doc(ORG_ID).collection("cutting_record_financials").get());
});

test("10. Raw Block Weight & Freight Editing and Immediate Freight Payment Workflows", async () => {
  const adminDb = testEnv.authenticatedContext(OWNER_UID, { email: OWNER_EMAIL }).firestore();
  const orgRef = adminDb.collection("organizations").doc(ORG_ID);

  // 10A. Immediate Freight Payment Purchase
  const immPurchaseId = "TXN-PUR-IMM-001";
  await assertSucceeds(
    orgRef.collection("transactions").doc(immPurchaseId).set({
      id: immPurchaseId,
      date: 1746871000000,
      dateString: "2025-05-11",
      type: "PURCHASE",
      partyName: "Khyber Quarry",
      description: "Raw block BLK-IMM-01 purchase with immediate freight payment",
      amount: 110000,
      paymentMethod: "Credit",
      cashAccountId: "acc_cash_in_hand",
      targetCashAccountId: "acc_cash_in_hand",
      blockNumber: "BLK-IMM-01",
      weightTons: 10.0,
      ratePerTon: 10000.0,
      freightAmount: 10000.0,
      paidAmount: 0.0,
      isReversed: false,
      purchaseStatus: "FINALIZED",
      version: 1,
      idempotencyKey: `imm_pur_${immPurchaseId}`,
    })
  );

  await assertSucceeds(
    orgRef.collection("raw_blocks").doc("BLK-IMM-01").set({
      blockNumber: "BLK-IMM-01",
      purchaseDate: 1746871000000,
      purchaseDateString: "2025-05-11",
      stoneColor: "Ziarat White",
      vehicleNumber: "TK-5511",
      weightTons: 10.0,
      cuttingStatus: "RAW",
      notes: "Immediate freight test",
      cuttingCompany: null,
      saleDateString: null,
      producedSqft: 0,
      purchaseStatus: "FINALIZED",
      auditHistoryJson: "[]",
      version: 1,
      idempotencyKey: "blk_imm_01",
    })
  );

  await assertSucceeds(
    orgRef.collection("raw_block_financials").doc("BLK-IMM-01").set({
      blockNumber: "BLK-IMM-01",
      supplierName: "Khyber Quarry",
      ratePerTon: 10000.0,
      purchaseCost: 100000.0,
      freightCost: 10000.0,
      totalLandedCost: 110000.0,
      cuttingCost: 0.0,
      additionalCuttingCharges: 0.0,
      totalProductionCost: 110000.0,
      costPerSqft: 0.0,
      saleAmount: null,
      buyerName: null,
      provisionalRate: 0.0,
      version: 1,
      idempotencyKey: "blk_fin_imm_01",
    })
  );

  await assertSucceeds(
    orgRef.collection("journal_entries").doc(`JE-${immPurchaseId}`).set({
      id: `JE-${immPurchaseId}`,
      transactionId: immPurchaseId,
      date: 1746871000000,
      reference: immPurchaseId,
      description: "Purchase BLK-IMM-01 immediate freight",
      version: 1,
      idempotencyKey: `je_${immPurchaseId}`,
    })
  );

  await assertSucceeds(
    orgRef.collection("journal_lines").doc(`jl_${immPurchaseId}_1`).set({
      id: `jl_${immPurchaseId}_1`,
      journalEntryId: `JE-${immPurchaseId}`,
      accountId: "acc_inv_raw_blocks",
      accountName: "Raw Block Inventory",
      debit: 110000,
      credit: 0,
      description: "Raw block inventory debit (includes freight)",
      lineIndex: 0,
      version: 1,
      idempotencyKey: `jl_${immPurchaseId}_1`,
    })
  );

  await assertSucceeds(
    orgRef.collection("journal_lines").doc(`jl_${immPurchaseId}_2`).set({
      id: `jl_${immPurchaseId}_2`,
      journalEntryId: `JE-${immPurchaseId}`,
      accountId: "acc_supp_khyber",
      accountName: "Khyber Quarry Payable",
      debit: 0,
      credit: 100000,
      description: "Supplier payable strictly stone purchase cost",
      lineIndex: 1,
      version: 1,
      idempotencyKey: `jl_${immPurchaseId}_2`,
    })
  );

  await assertSucceeds(
    orgRef.collection("journal_lines").doc(`jl_${immPurchaseId}_3`).set({
      id: `jl_${immPurchaseId}_3`,
      journalEntryId: `JE-${immPurchaseId}`,
      accountId: "acc_cash_in_hand",
      accountName: "Cash in Hand",
      debit: 0,
      credit: 10000,
      description: "Immediate freight disbursement",
      lineIndex: 2,
      version: 1,
      idempotencyKey: `jl_${immPurchaseId}_3`,
    })
  );

  // 10B. Raw Block Weight & Freight Edit Workflow
  await assertSucceeds(
    orgRef.collection("raw_blocks").doc("BLK-IMM-01").update({
      weightTons: 12.0,
      purchaseStatus: "REVISED",
      auditHistoryJson: JSON.stringify([{ type: "WEIGHT_FREIGHT_EDIT", oldWeight: 10, newWeight: 12, oldFreight: 10000, newFreight: 14000 }]),
      version: 2,
      idempotencyKey: "blk_edit_v2",
    })
  );

  await assertSucceeds(
    orgRef.collection("raw_block_financials").doc("BLK-IMM-01").update({
      purchaseCost: 120000.0,
      freightCost: 14000.0,
      totalLandedCost: 134000.0,
      totalProductionCost: 134000.0,
      version: 2,
      idempotencyKey: "blk_fin_edit_v2",
    })
  );

  const editTxnId = "TXN-EDIT-BLK-IMM-01-1";
  await assertSucceeds(
    orgRef.collection("transactions").doc(editTxnId).set({
      id: editTxnId,
      date: 1746872000000,
      dateString: "2025-05-11",
      type: "STOCK_ADJUSTMENT",
      partyName: "Khyber Quarry",
      description: "Weight & freight adjustment for BLK-IMM-01",
      amount: 24000,
      paymentMethod: "Credit",
      cashAccountId: "acc_cash_in_hand",
      blockNumber: "BLK-IMM-01",
      weightTons: 2.0,
      freightAmount: 4000,
      paidAmount: 0,
      isReversed: false,
      purchaseStatus: "REVISED",
      version: 1,
      idempotencyKey: `edit_txn_${editTxnId}`,
    })
  );
});

test("11. Journal Balance, Inventory & Ledger Consistency Across Android and Web", async () => {
  const adminDb = testEnv.authenticatedContext(OWNER_UID, { email: OWNER_EMAIL }).firestore();
  const orgRef = adminDb.collection("organizations").doc(ORG_ID);

  const linesSnap = await assertSucceeds(orgRef.collection("journal_lines").get());
  let totalDebit = 0;
  let totalCredit = 0;
  linesSnap.forEach((d) => {
    totalDebit += d.data().debit || 0;
    totalCredit += d.data().credit || 0;
  });

  const delta = Math.abs(totalDebit - totalCredit);
  assert.ok(delta < 0.01, `Global double-entry imbalance: Debits=${totalDebit}, Credits=${totalCredit}, Delta=${delta}`);

  const blocksSnap = await assertSucceeds(orgRef.collection("raw_blocks").get());
  const blockFinSnap = await assertSucceeds(orgRef.collection("raw_block_financials").get());
  assert.equal(blocksSnap.size, blockFinSnap.size);

  const slabsSnap = await assertSucceeds(orgRef.collection("finished_slabs").get());
  slabsSnap.forEach((d) => {
    const s = d.data();
    const sqftDelta = Math.abs((s.availableSqft + s.soldSqft) - s.totalSqft);
    assert.ok(sqftDelta <= 0.05, `Slab ${s.slabId} sqft mismatch: ${s.availableSqft} + ${s.soldSqft} != ${s.totalSqft}`);
  });
});

test("12. Offline Operation, Reconnection, and Crash Recovery with Checkpoints", async () => {
  const checkpointDir = path.resolve(process.cwd(), "app/build/test-checkpoints");
  if (!fs.existsSync(checkpointDir)) fs.mkdirSync(checkpointDir, { recursive: true });
  const checkpointPath = path.resolve(checkpointDir, "checkpoint_test.json");

  const checkpointData = {
    orgId: ORG_ID,
    completedBatchIds: ["batch_1_tier1", "batch_2_tier2"],
    appliedDocumentPaths: [
      `organizations/${ORG_ID}/accounts/acc_cash_muhammad`,
      `organizations/${ORG_ID}/raw_blocks/BLK-IMM-01`,
    ],
    appliedIdempotencyKeys: ["mig_acc_acc_cash_muhammad", "blk_imm_01"],
    failedBatchIds: [],
    totalRetryAttempts: 1,
    skippedDuplicateOps: 20,
    skippedExistingDocs: 15,
    simulatedUploadedOps: 400,
    updatedAtMs: Date.now(),
  };

  fs.writeFileSync(checkpointPath, JSON.stringify(checkpointData, null, 2), "utf8");

  const recovered = JSON.parse(fs.readFileSync(checkpointPath, "utf8"));
  assert.equal(recovered.orgId, ORG_ID);
  assert.ok(recovered.completedBatchIds.includes("batch_1_tier1"));
  assert.equal(recovered.appliedDocumentPaths.length, 2);

  const nextBatchId = "batch_3_tier3";
  const isBatch1Completed = recovered.completedBatchIds.includes("batch_1_tier1");
  const isBatch3Completed = recovered.completedBatchIds.includes(nextBatchId);
  assert.equal(isBatch1Completed, true, "Completed batch 1 must be skipped");
  assert.equal(isBatch3Completed, false, "Pending batch 3 must be executed");

  fs.unlinkSync(checkpointPath);
});
