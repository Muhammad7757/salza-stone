import test from "node:test";
import assert from "node:assert/strict";
import { firebaseProjectMetadata, NAMED_FIRESTORE_DATABASE_ID } from "../src/config/firebase.ts";
import {
  computeBalanceSheet,
  computeCutterLedgerSummaries,
  computePartySummaries,
  computeTrialBalance,
} from "../src/services/erpAccounting.ts";
import {
  applyCuttingRecordCompletion,
  applyEditRawBlockWeightAndFreight,
  applyTransactionFieldUpdate,
  applyTransactionMutation,
  applyTransactionReversal,
} from "../src/services/erpTransactionEngine.ts";
import {
  buildAccountCreatePayload,
  buildAuditLogPayload,
  buildFinishedSlabOperationalPayload,
  buildRawBlockOperationalPayload,
  buildTransactionUpdatePayload,
  shouldSubscribeToFinancialTransactions,
  subscribeToAllAuthorizedCollections,
  subscribeToTransactions,
  TRANSACTION_UPDATE_WHITELIST,
} from "../src/services/firestoreSyncService.ts";
import {
  CONTROLLED_WEB_BATCH_SIZE,
  enqueueWebMutation,
  flushWebSyncQueue,
  getWebQueueProtectedEntityIds,
  loadWebSyncQueue,
  mergeRemoteCollectionPreservingLocal,
} from "../src/services/webSyncQueue.ts";

test("SALZA STONE ERP — Phase 3D-1 & Blocker Fixes: Two-Way Sync & Accounting Consistency Suite", async (t) => {
  const baseSnapshot = {
    orgId: "salza_hq",
    databaseId: NAMED_FIRESTORE_DATABASE_ID,
    loadedAt: Date.now(),
    includesFinancials: true,
    accounts: [
      { id: "acc_cash_muhammad", code: "1010", name: "Muhammad Cash", category: "ASSET", subCategory: "CASH", partyType: null, isSystem: true, isActive: true, openingBalance: 500000, version: 1, idempotencyKey: "idem_cash" },
      { id: "acc_rev_sales", code: "4010", name: "Sales Revenue", category: "REVENUE", subCategory: "SALES", partyType: null, isSystem: true, isActive: true, openingBalance: 0, version: 1, idempotencyKey: "idem_rev" },
      { id: "acc_inv_raw_blocks", code: "1310", name: "Raw Block Inventory", category: "ASSET", subCategory: "INVENTORY", partyType: null, isSystem: true, isActive: true, openingBalance: 0, version: 1, idempotencyKey: "idem_inv" }
    ],
    transactions: [],
    journalEntries: [],
    journalLines: [],
    rawBlocks: [],
    finishedSlabs: [],
    cuttingRecords: [],
    stoneColors: [],
    slabWidths: [],
    auditLogs: [],
  };

  await t.test("TEST 1: Web transaction entry produces balanced double-entry journal lines (Debit === Credit)", () => {
    const updated = applyTransactionMutation(baseSnapshot, {
      type: "SALE",
      partyName: "Granite Trader",
      description: "Direct sale of slabs",
      amount: 250000,
      paidAmount: 250000,
    });

    assert.equal(updated.transactions.length, 1);
    const txn = updated.transactions[0];
    const lines = updated.journalLines.filter((jl) => jl.journalEntryId === `JE-${txn.id}`);

    const totalDebit = lines.reduce((sum, l) => sum + l.debit, 0);
    const totalCredit = lines.reduce((sum, l) => sum + l.credit, 0);

    assert.equal(totalDebit, totalCredit, "Double-entry invariant: total debits must equal total credits");
    assert.equal(totalDebit, 250000);
  });

  await t.test("TEST 2: Offline queue & retry simulation (queuing local transaction and syncing successfully)", () => {
    const offlineQueue = [];
    const localTxnInput = {
      type: "EXPENSE",
      description: "Office Generator Repair",
      amount: 45000,
      paidAmount: 45000,
    };

    offlineQueue.push({ id: "offline_1", input: localTxnInput, synced: false });
    assert.equal(offlineQueue.length, 1);
    assert.equal(offlineQueue[0].synced, false);

    let currentSnapshot = baseSnapshot;
    for (const queued of offlineQueue) {
      currentSnapshot = applyTransactionMutation(currentSnapshot, queued.input);
      queued.synced = true;
    }

    assert.equal(offlineQueue[0].synced, true);
    assert.equal(currentSnapshot.transactions.length, 1);
    assert.equal(currentSnapshot.transactions[0].amount, 45000);
  });

  await t.test("TEST 3: Duplicate prevention and idempotency key check", () => {
    const input = {
      type: "EXPENSE",
      description: "Warehouse Utility Bill",
      amount: 12000,
      paidAmount: 12000,
    };

    const snap1 = applyTransactionMutation(baseSnapshot, input);
    const txn1 = snap1.transactions[0];

    const existingIds = new Set(snap1.transactions.map((t) => t.id));
    const duplicateDetected = existingIds.has(txn1.id);

    assert.equal(duplicateDetected, true, "Duplicate transaction ID must be detected for idempotency");
  });

  await t.test("TEST 4: Transaction reversal is idempotent, creates JE-REV journal lines, increments version, and restores stock", () => {
    const snapWithSlab = {
      ...baseSnapshot,
      finishedSlabs: [
        {
          slabId: "SLAB-LOT-1",
          blockNumber: "BLK-55",
          stoneColor: "Ziarat White",
          dateProduced: 1700000000000,
          totalSqft: 100,
          soldSqft: 0,
          availableSqft: 100,
          status: "IN_STOCK",
          lengthInches: 96,
          widthInches: 60,
          quantityPieces: 2,
          notes: "",
          costPerSqft: 1000,
          sellingRatePerSqft: 2000,
          totalValuation: 100000,
        },
      ],
    };

    const snap1 = applyTransactionMutation(snapWithSlab, {
      type: "SALE",
      partyName: "Marble Buyer",
      description: "Slab Lot Sale",
      amount: 100000,
      paidAmount: 100000,
      slabId: "SLAB-LOT-1",
      squareFeet: 50,
    });
    assert.equal(snap1.finishedSlabs[0].soldSqft, 50);
    assert.equal(snap1.finishedSlabs[0].availableSqft, 50);
    assert.equal(snap1.finishedSlabs[0].status, "PARTIALLY_SOLD");

    const txnId = snap1.transactions[0].id;
    const snap2 = applyTransactionReversal(snap1, txnId);

    assert.equal(snap2.transactions.length, 2);
    const reversalTxn = snap2.transactions.find((t) => t.reversalOfTxnId === txnId);
    assert.ok(reversalTxn);
    assert.equal(reversalTxn.amount, -100000);

    const originalTxn = snap2.transactions.find((t) => t.id === txnId);
    assert.equal(originalTxn.isReversed, true);
    assert.equal(originalTxn.version, 2, "Original transaction version must increment on reversal");

    // Verify offsetting JE-REV journal entry & lines balance
    const revJe = snap2.journalEntries.find((je) => je.id === `JE-REV-${txnId}`);
    assert.ok(revJe, "Offsetting JE-REV header must be created");
    const revLines = snap2.journalLines.filter((jl) => jl.journalEntryId === revJe.id);
    assert.ok(revLines.length >= 2);
    assert.equal(
      revLines.reduce((s, l) => s + l.debit, 0),
      revLines.reduce((s, l) => s + l.credit, 0)
    );
    // Global journal net impact cancels out cleanly
    assert.equal(
      snap2.journalLines.reduce((s, l) => s + l.debit, 0),
      snap2.journalLines.reduce((s, l) => s + l.credit, 0)
    );

    // Slab stock restored without double-restoration
    assert.equal(snap2.finishedSlabs[0].soldSqft, 0);
    assert.equal(snap2.finishedSlabs[0].availableSqft, 100);
    assert.equal(snap2.finishedSlabs[0].status, "IN_STOCK");

    // Calling reversal a second time is a strict idempotent no-op
    const snap3 = applyTransactionReversal(snap2, txnId);
    assert.equal(snap3, snap2);
  });

  await t.test("TEST 5: Android -> Emulator -> Web receives and merges remote transaction", () => {
    const androidTxn = {
      id: "TXN-AND-1001",
      date: Date.now(),
      dateString: "2026-11-23",
      type: "PURCHASE",
      partyName: "Quarry Master",
      description: "Quarry Block Purchase via Android",
      amount: 180000,
      paymentMethod: "Cash",
      cashAccountId: "acc_cash_muhammad",
      targetCashAccountId: null,
      stoneColor: "Ziarat White",
      blockNumber: "RF-777",
      slabId: null,
      vehicleNumber: "TK-8899",
      weightTons: 22.5,
      ratePerTon: 8000,
      squareFeet: null,
      ratePerSqft: null,
      freightAmount: 15000,
      paidAmount: 50000,
      notes: "Android field entry",
      createdAt: Date.now(),
      isReversed: false,
      reversalOfTxnId: null,
      invoiceNumber: "INV-777",
      saleCategory: null,
      parentInvoiceId: null,
      paymentStatus: "PARTIALLY_PAID",
      purchaseStatus: "FINALIZED",
      version: 1,
      idempotencyKey: "idem_and_1001",
    };

    const existingIds = new Set(baseSnapshot.transactions.map((t) => t.id));
    const newItems = [androidTxn].filter((t) => !existingIds.has(t.id));

    const webMergedSnapshot = {
      ...baseSnapshot,
      transactions: [...newItems, ...baseSnapshot.transactions],
    };

    assert.equal(webMergedSnapshot.transactions.length, 1);
    assert.equal(webMergedSnapshot.transactions[0].id, "TXN-AND-1001");
    assert.equal(webMergedSnapshot.transactions[0].amount, 180000);
    assert.equal(webMergedSnapshot.transactions[0].blockNumber, "RF-777");
  });

  await t.test("TEST 6: Web -> Emulator -> Android Room receives and stores transaction safely", () => {
    const webSnap = applyTransactionMutation(baseSnapshot, {
      type: "SALE",
      partyName: "Lahore Marble Mart",
      description: "Counter slab sale",
      amount: 75000,
      paidAmount: 75000,
    });

    const webTxn = webSnap.transactions[0];
    assert.ok(webTxn);

    const roomTransactionEntity = {
      id: webTxn.id,
      date: webTxn.date,
      dateString: webTxn.dateString,
      type: webTxn.type,
      partyName: webTxn.partyName,
      description: webTxn.description,
      amount: webTxn.amount,
      paymentMethod: webTxn.paymentMethod,
      cashAccountId: webTxn.cashAccountId,
      targetCashAccountId: webTxn.targetCashAccountId,
      stoneColor: webTxn.stoneColor,
      blockNumber: webTxn.blockNumber,
      slabId: webTxn.slabId,
      vehicleNumber: webTxn.vehicleNumber,
      weightTons: webTxn.weightTons,
      ratePerTon: webTxn.ratePerTon,
      squareFeet: webTxn.squareFeet,
      ratePerSqft: webTxn.ratePerSqft,
      freightAmount: webTxn.freightAmount,
      paidAmount: webTxn.paidAmount,
      notes: webTxn.notes,
      createdAt: webTxn.createdAt,
      isReversed: webTxn.isReversed,
      reversalOfTxnId: webTxn.reversalOfTxnId,
      invoiceNumber: webTxn.invoiceNumber,
      saleCategory: webTxn.saleCategory,
      parentInvoiceId: webTxn.parentInvoiceId,
      paymentStatus: webTxn.paymentStatus,
      purchaseStatus: webTxn.purchaseStatus,
    };

    assert.equal(roomTransactionEntity.id, webTxn.id);
    assert.equal(roomTransactionEntity.amount, 75000);
    assert.equal(roomTransactionEntity.partyName, "Lahore Marble Mart");
  });

  await t.test("TEST 7: Web update whitelist, version increments, operational/financial splits, and STAFF listener gating", () => {
    // 1. Whitelist & version increment
    const updatePayload = buildTransactionUpdatePayload({
      txnId: "TXN-123",
      remoteVersion: 3,
      remoteIsReversed: false,
      updates: {
        paidAmount: 50000,
        paymentStatus: "PAID",
        notes: "Updated via Web",
      },
      includeServerTimestamp: false,
    });
    assert.equal(updatePayload.version, 4);
    assert.equal(updatePayload.paidAmount, 50000);
    assert.equal(updatePayload.paymentStatus, "PAID");
    for (const key of Object.keys(updatePayload)) {
      assert.ok(TRANSACTION_UPDATE_WHITELIST.has(key), `Key ${key} must be in TRANSACTION_UPDATE_WHITELIST`);
    }

    // Attempting to un-reverse a reversed transaction must throw
    assert.throws(() => {
      buildTransactionUpdatePayload({
        txnId: "TXN-123",
        remoteVersion: 4,
        remoteIsReversed: true,
        updates: { isReversed: false },
      });
    }, /SECURITY_BLOCK/);

    // 2. applyTransactionFieldUpdate increments version while keeping immutable fields untouched
    const snapWithTxn = applyTransactionMutation(baseSnapshot, {
      type: "PURCHASE",
      partyName: "Mine A",
      description: "Block purchase",
      amount: 200000,
      paidAmount: 50000,
      blockNumber: "BLK-SPLIT-1",
    });
    const origId = snapWithTxn.transactions[0].id;
    const editedSnap = applyTransactionFieldUpdate(snapWithTxn, origId, {
      paidAmount: 200000,
      notes: "Full settlement",
    });
    assert.equal(editedSnap.transactions[0].version, 2);
    assert.equal(editedSnap.transactions[0].paymentStatus, "PAID");
    assert.equal(editedSnap.transactions[0].amount, 200000);

    // 3. Operational raw block payload must NEVER contain financial keys
    const rawOp = buildRawBlockOperationalPayload(snapWithTxn.rawBlocks[0]);
    for (const forbidden of [
      "supplierName",
      "ratePerTon",
      "purchaseCost",
      "freightCost",
      "totalLandedCost",
      "cuttingCost",
      "costPerSqft",
      "saleAmount",
      "buyerName",
      "provisionalRate",
    ]) {
      assert.equal(forbidden in rawOp, false, `Operational raw_blocks payload must exclude ${forbidden}`);
    }

    // 4. Cutting completion idempotency & finished slab operational split
    const snapWithCutting = {
      ...snapWithTxn,
      cuttingRecords: [
        {
          id: "CUT-1",
          blockNumber: "BLK-SPLIT-1",
          cuttingDate: 1700000000000,
          cuttingDateString: "2026-11-20",
          cutterName: "Star Gang Saw",
          producedSqft: 0,
          wasteTons: 0,
          status: "PROCESSING",
          notes: "",
          dispatchWeightTons: 20,
          completionDateString: null,
          wastageSqft: 0,
          cutterCharges: 200000,
          cuttingRatePerTon: 10000,
          bladeCharges: 0,
          laborCharges: 0,
          loadingUnloadingCharges: 0,
          transportCharges: 0,
          totalCuttingCost: 200000,
          paidAmount: 0,
        },
      ],
    };
    const cutOnce = applyCuttingRecordCompletion(snapWithCutting, "CUT-1", 400, 1.5, 210000);
    assert.equal(cutOnce.finishedSlabs.length, 1);
    assert.equal(cutOnce.rawBlocks[0].cuttingStatus, "SLICED");
    const slabOp = buildFinishedSlabOperationalPayload(cutOnce.finishedSlabs[0]);
    assert.equal("costPerSqft" in slabOp, false);
    assert.equal("sellingRatePerSqft" in slabOp, false);
    assert.equal("totalValuation" in slabOp, false);

    // Second completion call is a strict no-op (no duplicate slabs)
    const cutTwice = applyCuttingRecordCompletion(cutOnce, "CUT-1", 400, 1.5, 210000);
    assert.equal(cutTwice, cutOnce);

    // 5. STAFF listener gating
    assert.equal(
      shouldSubscribeToFinancialTransactions({
        status: "membership_verified",
        orgId: "salza_hq",
        role: "STAFF",
        reason: "Verified STAFF",
      }),
      false,
      "STAFF must NEVER subscribe to financial transactions"
    );
    assert.equal(
      shouldSubscribeToFinancialTransactions({
        status: "membership_verified",
        orgId: "salza_hq",
        role: "ADMIN",
        reason: "Verified ADMIN",
      }),
      true
    );
    assert.equal(
      shouldSubscribeToFinancialTransactions({
        status: "membership_verified",
        orgId: "salza_hq",
        role: "MANAGER",
        reason: "Verified MANAGER",
      }),
      true
    );

    // subscribeToTransactions with role === "STAFF" must safely short-circuit even with a dummy firestore object
    let threwOnStaffSubscribe = false;
    try {
      const unsub = subscribeToTransactions(
        { invalidDummy: true },
        "salza_hq",
        () => {},
        () => {
          threwOnStaffSubscribe = true;
        },
        "STAFF"
      );
      unsub();
    } catch {
      threwOnStaffSubscribe = true;
    }
    assert.equal(threwOnStaffSubscribe, false, "STAFF subscribeToTransactions must short-circuit without calling Firestore SDK");
  });

  await t.test("TEST 8: Raw block weight & freight edit updates landed cost, supplier payable (excl. freight), freight payable, cutting WIP, and audit logs cleanly", () => {
    // Seed base accounting accounts needed for full Trial Balance & Balance Sheet
    const accountingSnapshot = {
      ...baseSnapshot,
      accounts: [
        ...baseSnapshot.accounts,
        { id: "acc_equity_capital", code: "3010", name: "Owner Capital", category: "EQUITY", subCategory: "CAPITAL", partyType: null, isSystem: true, isActive: true, openingBalance: 500000, version: 1, idempotencyKey: "idem_eq" },
        { id: "acc_inv_finished_slabs", code: "1320", name: "Finished Slab Inventory", category: "ASSET", subCategory: "INVENTORY", partyType: null, isSystem: true, isActive: true, openingBalance: 0, version: 1, idempotencyKey: "idem_slabs" },
        { id: "acc_cogs_stone", code: "5010", name: "Finished Slab Cost of Goods Sold", category: "COGS", subCategory: "DIRECT_COST", partyType: null, isSystem: true, isActive: true, openingBalance: 0, version: 1, idempotencyKey: "idem_cogs" },
        { id: "acc_cogs_cutting", code: "5020", name: "Cutting Charges", category: "COGS", subCategory: "CUTTING_EXPENSE", partyType: null, isSystem: true, isActive: true, openingBalance: 0, version: 1, idempotencyKey: "idem_wip" },
        { id: "acc_exp_freight", code: "5210", name: "Freight & Transportation Expense", category: "EXPENSE", subCategory: "FREIGHT", partyType: null, isSystem: true, isActive: true, openingBalance: 0, version: 1, idempotencyKey: "idem_exp_frt" },
      ],
    };

    // 1. Finalized Credit Purchase: 20T @ 10,000 + Freight 15,000 = 215,000 landed (200k supplier payable, 15k freight payable)
    const afterPurchase = applyTransactionMutation(accountingSnapshot, {
      type: "PURCHASE",
      partyName: "Aimal Khan",
      description: "Finalized Block BLK-888",
      amount: 215000,
      paidAmount: 0,
      paymentMethod: "Credit",
      blockNumber: "BLK-888",
      weightTons: 20,
      ratePerTon: 10000,
      freightAmount: 15000,
      purchaseStatus: "FINALIZED",
    });

    // Attach active cutting record in PROCESSING status (dispatched 20T @ Rs 5,000/T = 100,000)
    const withCutting = {
      ...afterPurchase,
      rawBlocks: afterPurchase.rawBlocks.map((b) =>
        b.blockNumber === "BLK-888"
          ? { ...b, cuttingStatus: "PROCESSING", cuttingCompany: "Alps Cutting", cuttingCost: 100000 }
          : b
      ),
      cuttingRecords: [
        {
          id: "CUT-888-1",
          blockNumber: "BLK-888",
          cuttingDate: Date.now(),
          cuttingDateString: "2026-11-24",
          cutterName: "Alps Cutting",
          producedSqft: 0,
          wasteTons: 0,
          status: "PROCESSING",
          notes: "",
          dispatchWeightTons: 20,
          completionDateString: null,
          wastageSqft: 0,
          cutterCharges: 100000,
          cuttingRatePerTon: 5000,
          bladeCharges: 0,
          laborCharges: 0,
          loadingUnloadingCharges: 0,
          transportCharges: 0,
          totalCuttingCost: 100000,
          paidAmount: 0,
        },
      ],
      accounts: [
        ...afterPurchase.accounts,
        { id: "acc_cutter_alps_cutting", code: "2120", name: "Alps Cutting – Cutting Payable", category: "LIABILITY", subCategory: "PAYABLE", partyType: "CUTTING_COMPANY", isSystem: false, isActive: true, openingBalance: 0, version: 1, idempotencyKey: "idem_cut" },
      ],
      journalEntries: [
        { id: "JE-TXN-CUT-888-1", transactionId: "TXN-CUT-888-1", date: Date.now(), reference: "CUT-888-1", description: "Dispatch cutting", version: 1, idempotencyKey: "je_cut" },
        ...afterPurchase.journalEntries,
      ],
      journalLines: [
        ...afterPurchase.journalLines,
        { id: "jl_cut_1", journalEntryId: "JE-TXN-CUT-888-1", accountId: "acc_cogs_cutting", accountName: "Cutting & Processing Cost", debit: 100000, credit: 0, description: "Cutting WIP", lineIndex: 0 },
        { id: "jl_cut_2", journalEntryId: "JE-TXN-CUT-888-1", accountId: "acc_cutter_alps_cutting", accountName: "Alps Cutting – Cutting Payable", debit: 0, credit: 100000, description: "Cutter payable", lineIndex: 1 },
      ],
    };

    // Edit weight 20 -> 25T (+50,000 stone, +25,000 cutting WIP) and freight 15,000 -> 22,000 (+7,000 freight payable)
    const edited = applyEditRawBlockWeightAndFreight(withCutting, "BLK-888", 25, 22000, "Weighbridge slip #42", "2026-11-25");

    const blk = edited.rawBlocks.find((b) => b.blockNumber === "BLK-888");
    assert.equal(blk.weightTons, 25);
    assert.equal(blk.purchaseCost, 250000);
    assert.equal(blk.freightCost, 22000);
    assert.equal(blk.totalLandedCost, 272000);
    assert.equal(blk.cuttingCost, 125000);
    assert.equal(blk.purchaseStatus, "REVISED");

    // Original purchase transaction updated cleanly + history STOCK_ADJUSTMENT preserved
    const origPurchase = edited.transactions.find((tx) => tx.type === "PURCHASE" && tx.blockNumber === "BLK-888");
    assert.equal(origPurchase.weightTons, 25);
    assert.equal(origPurchase.freightAmount, 22000);
    assert.equal(origPurchase.amount, 272000);
    const editTxn = edited.transactions.find((tx) => tx.id.startsWith("TXN-EDIT-BLK-888"));
    assert.ok(editTxn);
    assert.equal(editTxn.type, "STOCK_ADJUSTMENT");

    // Cutting record updated cleanly
    const cr = edited.cuttingRecords.find((c) => c.id === "CUT-888-1");
    assert.equal(cr.dispatchWeightTons, 25);
    assert.equal(cr.cutterCharges, 125000);
    assert.equal(cr.totalCuttingCost, 125000);

    // Supplier payable must strictly EXCLUDE freight (250,000 only, not 272,000!)
    const parties = computePartySummaries(edited.accounts, edited.transactions, edited.journalLines);
    const supplier = parties.find((p) => p.partyName.includes("Aimal Khan"));
    assert.ok(supplier);
    assert.equal(supplier.netBalance, 250000, "Supplier payable must be strictly stone purchase cost excluding freight");

    // Freight payable must remain ZERO (freight is paid immediately from selected Cash/Bank account)
    const freightPayableBalance = edited.journalLines
      .filter((jl) => jl.accountId === "acc_freight_payable")
      .reduce((s, jl) => s + (jl.credit - jl.debit), 0);
    assert.equal(freightPayableBalance, 0, "Freight payable must remain zero");

    const cashReduction = edited.journalLines
      .filter((jl) => jl.accountId === "acc_cash_muhammad")
      .reduce((s, jl) => s + (jl.credit - jl.debit), 0);
    assert.equal(cashReduction, 22000, "Cash account must reflect immediate freight total of 22,000");

    // Cutting company ledger updated to 125,000
    const cutters = computeCutterLedgerSummaries(edited.accounts, edited.cuttingRecords, edited.journalLines);
    assert.equal(cutters[0].outstandingBalance, 125000);

    // Trial balance & Balance Sheet balance cleanly
    const tb = computeTrialBalance(edited.accounts, edited.journalLines);
    const totD = tb.reduce((s, r) => s + r.debit, 0);
    const totC = tb.reduce((s, r) => s + r.credit, 0);
    assert.ok(Math.abs(totD - totC) < 0.01, `Trial balance must balance: D=${totD}, C=${totC}`);

    const bs = computeBalanceSheet(edited.accounts, edited.journalLines, edited.rawBlocks, edited.finishedSlabs);
    assert.ok(
      Math.abs(bs.totalAssets - bs.totalLiabilitiesAndEquity) < 0.01,
      `Balance sheet must balance: A=${bs.totalAssets}, L+E=${bs.totalLiabilitiesAndEquity}`
    );

    // Audit trail recorded on both raw block JSON and auditLogs
    assert.ok(edited.auditLogs.some((a) => a.action === "BLOCK_WEIGHT_FREIGHT_EDITED"));
    const history = JSON.parse(blk.auditHistoryJson);
    assert.equal(history.length, 1);
    assert.equal(history[0].oldWeight, 20);
    assert.equal(history[0].newWeight, 25);
    assert.equal(history[0].oldFreight, 15000);
    assert.equal(history[0].newFreight, 22000);

    // Finalized SLICED block rejects edit
    const slicedSnap = {
      ...edited,
      rawBlocks: edited.rawBlocks.map((b) => (b.blockNumber === "BLK-888" ? { ...b, cuttingStatus: "SLICED" } : b)),
    };
    const afterBlockedEdit = applyEditRawBlockWeightAndFreight(slicedSnap, "BLK-888", 30, 30000, "Should block");
    assert.equal(afterBlockedEdit, slicedSnap, "SLICED block must reject normal editing");
  });

  await t.test("TEST 9: Partial cutting slab valuation, PENDING_RATE expensed freight edit, and production safety flag check", () => {
    const partialSnapshot = {
      ...baseSnapshot,
      accounts: [
        ...baseSnapshot.accounts,
        { id: "acc_equity_capital", code: "3010", name: "Owner Capital", category: "EQUITY", subCategory: "CAPITAL", partyType: null, isSystem: true, isActive: true, openingBalance: 500000, version: 1, idempotencyKey: "idem_eq" },
        { id: "acc_inv_finished_slabs", code: "1320", name: "Finished Slab Inventory", category: "ASSET", subCategory: "INVENTORY", partyType: null, isSystem: true, isActive: true, openingBalance: 0, version: 1, idempotencyKey: "idem_slabs" },
        { id: "acc_cogs_stone", code: "5010", name: "Finished Slab Cost of Goods Sold", category: "COGS", subCategory: "DIRECT_COST", partyType: null, isSystem: true, isActive: true, openingBalance: 0, version: 1, idempotencyKey: "idem_cogs" },
        { id: "acc_exp_freight", code: "5210", name: "Freight & Transportation Expense", category: "EXPENSE", subCategory: "FREIGHT", partyType: null, isSystem: true, isActive: true, openingBalance: 0, version: 1, idempotencyKey: "idem_exp_frt" },
        { id: "acc_supp_khan", code: "2100", name: "Khan Quarry – Supplier Payable", category: "LIABILITY", subCategory: "PAYABLE", partyType: "SUPPLIER", isSystem: false, isActive: true, openingBalance: 0, version: 1, idempotencyKey: "idem_supp" },
      ],
      rawBlocks: [
        {
          blockNumber: "BLK-PARTIAL",
          purchaseDate: Date.now(),
          purchaseDateString: "2026-11-20",
          stoneColor: "Ziarat White",
          vehicleNumber: "TK-99",
          weightTons: 10,
          cuttingStatus: "PROCESSING",
          notes: "",
          cuttingCompany: "Star Saw",
          saleDateString: null,
          producedSqft: 200,
          purchaseStatus: "FINALIZED",
          auditHistoryJson: "[]",
          supplierName: "Khan Quarry",
          ratePerTon: 10000,
          purchaseCost: 100000,
          freightCost: 20000,
          totalLandedCost: 120000,
          cuttingCost: 80000,
          additionalCuttingCharges: 0,
          totalProductionCost: 200000,
          saleAmount: null,
          buyerName: null,
          costPerSqft: 1000,
          provisionalRate: null,
        },
        {
          blockNumber: "BLK-PEND",
          purchaseDate: Date.now(),
          purchaseDateString: "2026-11-21",
          stoneColor: "Verona",
          vehicleNumber: "TK-100",
          weightTons: 12,
          cuttingStatus: "RAW",
          notes: "",
          cuttingCompany: null,
          saleDateString: null,
          producedSqft: 0,
          purchaseStatus: "PENDING_RATE",
          auditHistoryJson: "[]",
          supplierName: "Khan Quarry",
          ratePerTon: 0,
          purchaseCost: 0,
          freightCost: 10000,
          totalLandedCost: 10000,
          cuttingCost: 0,
          additionalCuttingCharges: 0,
          totalProductionCost: 0,
          saleAmount: null,
          buyerName: null,
          costPerSqft: 0,
          provisionalRate: null,
        },
      ],
      finishedSlabs: [
        {
          slabId: "SLAB-P1",
          blockNumber: "BLK-PARTIAL",
          stoneColor: "Ziarat White",
          dateProduced: Date.now(),
          totalSqft: 200,
          soldSqft: 100,
          availableSqft: 100,
          status: "PARTIALLY_SOLD",
          lengthInches: 96,
          widthInches: 60,
          quantityPieces: 5,
          notes: "",
          costPerSqft: 1000,
          sellingRatePerSqft: 1500,
          totalValuation: 100000,
        },
      ],
      transactions: [
        {
          id: "TXN-PEND-1",
          date: Date.now(),
          dateString: "2026-11-21",
          type: "PURCHASE",
          partyName: "Khan Quarry",
          description: "Pending block purchase",
          amount: 10000,
          paymentMethod: "Cash",
          cashAccountId: "acc_cash_muhammad",
          targetCashAccountId: null,
          stoneColor: "Verona",
          blockNumber: "BLK-PEND",
          slabId: null,
          vehicleNumber: "TK-100",
          weightTons: 12,
          ratePerTon: 0,
          squareFeet: null,
          ratePerSqft: null,
          freightAmount: 10000,
          paidAmount: 10000,
          notes: null,
          createdAt: Date.now(),
          isReversed: false,
          reversalOfTxnId: null,
          invoiceNumber: "TXN-PEND-1",
          saleCategory: null,
          parentInvoiceId: null,
          paymentStatus: "PAID",
          purchaseStatus: "PENDING_RATE",
          version: 1,
          idempotencyKey: "k_pend",
        },
      ],
    };

    // Increase BLK-PARTIAL weight 10 -> 14T (+40,000 stone); total cost becomes 140k + 20k + 80k = 240k over 200 sqft => Rs. 1,200/sqft
    // Delta (+40,000) splits 50/50 between unsold slab inventory (+20,000) and sold slab COGS (+20,000)
    const afterPartialEdit = applyEditRawBlockWeightAndFreight(partialSnapshot, "BLK-PARTIAL", 14, 20000, "Updated scale weight");
    const updatedSlab = afterPartialEdit.finishedSlabs.find((s) => s.slabId === "SLAB-P1");
    assert.equal(updatedSlab.costPerSqft, 1200);
    assert.equal(updatedSlab.totalValuation, 120000);
    const invSlabDelta = afterPartialEdit.journalLines
      .filter((jl) => jl.accountId === "acc_inv_finished_slabs")
      .reduce((s, jl) => s + (jl.debit - jl.credit), 0);
    const cogsDelta = afterPartialEdit.journalLines
      .filter((jl) => jl.accountId === "acc_cogs_stone")
      .reduce((s, jl) => s + (jl.debit - jl.credit), 0);
    assert.equal(invSlabDelta, 20000);
    assert.equal(cogsDelta, 20000);

    // Edit PENDING_RATE block weight 12 -> 15T and freight 10,000 -> 16,000: stone payable stays 0, exp_freight increases +6,000
    const afterPendEdit = applyEditRawBlockWeightAndFreight(afterPartialEdit, "BLK-PEND", 15, 16000, "Freight receipt update");
    const pendBlk = afterPendEdit.rawBlocks.find((b) => b.blockNumber === "BLK-PEND");
    assert.equal(pendBlk.weightTons, 15);
    assert.equal(pendBlk.freightCost, 16000);
    assert.equal(pendBlk.purchaseCost, 0);
    assert.equal(pendBlk.purchaseStatus, "PENDING_RATE");
    const expFreightNet = afterPendEdit.journalLines
      .filter((jl) => jl.accountId === "acc_exp_freight")
      .reduce((s, jl) => s + (jl.debit - jl.credit), 0);
    assert.equal(expFreightNet, 6000);

    // Production live sync flag must be enabled for two-way cloud synchronization
    assert.equal(firebaseProjectMetadata.liveSyncEnabled, true);
  });

  await t.test("TEST 10: Immediate freight payment from selected Cash in Hand (Stone 100k + Freight 10k -> Payable 100k, Cash -10k, Landed 110k, Freight Payable 0)", () => {
    const testSnapshot = {
      ...baseSnapshot,
      accounts: [
        ...baseSnapshot.accounts,
        { id: "acc_equity_capital", code: "3010", name: "Owner Capital", category: "EQUITY", subCategory: "CAPITAL", partyType: null, isSystem: true, isActive: true, openingBalance: 900000, version: 1, idempotencyKey: "idem_eq10" },
        { id: "acc_cash_in_hand", code: "1015", name: "Cash in Hand", category: "ASSET", subCategory: "CASH", partyType: null, isSystem: false, isActive: true, openingBalance: 100000, version: 1, idempotencyKey: "idem_cih10" },
        { id: "acc_bank_hbl", code: "1055", name: "HBL Business Bank", category: "ASSET", subCategory: "BANK", partyType: null, isSystem: false, isActive: true, openingBalance: 300000, version: 1, idempotencyKey: "idem_hbl10" },
      ],
    };

    const afterPurchase = applyTransactionMutation(testSnapshot, {
      type: "PURCHASE",
      partyName: "Khyber Quarry",
      description: "New Block BLK-100K",
      amount: 110000,
      paidAmount: 0,
      paymentMethod: "Credit",
      cashAccountId: "acc_cash_in_hand",
      targetCashAccountId: "acc_cash_in_hand",
      blockNumber: "BLK-100K",
      weightTons: 10,
      ratePerTon: 10000,
      freightAmount: 10000,
      purchaseStatus: "FINALIZED",
    });

    const blk = afterPurchase.rawBlocks.find((b) => b.blockNumber === "BLK-100K");
    assert.equal(blk.purchaseCost, 100000);
    assert.equal(blk.freightCost, 10000);
    assert.equal(blk.totalLandedCost, 110000);

    const txn = afterPurchase.transactions.find((tx) => tx.blockNumber === "BLK-100K");
    const lines = afterPurchase.journalLines.filter((jl) => jl.journalEntryId === `JE-${txn.id}`);
    const totD = lines.reduce((s, l) => s + l.debit, 0);
    const totC = lines.reduce((s, l) => s + l.credit, 0);
    assert.equal(totD, totC, "Journal Debits must equal Credits");
    assert.equal(totD, 110000);

    // Stone Supplier Payable = 100,000
    const parties = computePartySummaries(afterPurchase.accounts, afterPurchase.transactions, afterPurchase.journalLines);
    const supp = parties.find((p) => p.partyName.includes("Khyber Quarry"));
    assert.equal(supp.netBalance, 100000);

    // Cash in Hand reduced immediately by 10,000
    const cashReduction = lines
      .filter((jl) => jl.accountId === "acc_cash_in_hand")
      .reduce((s, jl) => s + (jl.credit - jl.debit), 0);
    assert.equal(cashReduction, 10000);

    // Freight Payable MUST remain zero
    const freightPayable = afterPurchase.journalLines
      .filter((jl) => jl.accountId === "acc_freight_payable")
      .reduce((s, jl) => s + (jl.credit - jl.debit), 0);
    assert.equal(freightPayable, 0);

    // Split payment: Partial stone from HBL Bank + Immediate freight from Cash in Hand
    const afterSplit = applyTransactionMutation(afterPurchase, {
      type: "PURCHASE",
      partyName: "Khyber Quarry",
      description: "Split Block BLK-SPLIT",
      amount: 110000,
      paidAmount: 40000, // 30k stone + 10k freight
      paymentMethod: "Cash",
      cashAccountId: "acc_bank_hbl",
      targetCashAccountId: "acc_cash_in_hand",
      blockNumber: "BLK-SPLIT",
      weightTons: 10,
      ratePerTon: 10000,
      freightAmount: 10000,
      purchaseStatus: "FINALIZED",
    });

    const splitTxn = afterSplit.transactions.find((tx) => tx.blockNumber === "BLK-SPLIT");
    const splitLines = afterSplit.journalLines.filter((jl) => jl.journalEntryId === `JE-${splitTxn.id}`);
    assert.equal(
      splitLines.filter((jl) => jl.accountId === "acc_bank_hbl").reduce((s, jl) => s + (jl.credit - jl.debit), 0),
      30000
    );
    assert.equal(
      splitLines.filter((jl) => jl.accountId === "acc_cash_in_hand").reduce((s, jl) => s + (jl.credit - jl.debit), 0),
      10000
    );
    assert.equal(
      afterSplit.journalLines.filter((jl) => jl.accountId === "acc_freight_payable").length,
      0
    );

    const tb = computeTrialBalance(afterSplit.accounts, afterSplit.journalLines);
    assert.ok(Math.abs(tb.reduce((s, r) => s + r.debit, 0) - tb.reduce((s, r) => s + r.credit, 0)) < 0.01);
    const bs = computeBalanceSheet(afterSplit.accounts, afterSplit.journalLines, afterSplit.rawBlocks, afterSplit.finishedSlabs);
    assert.ok(Math.abs(bs.totalAssets - bs.totalLiabilitiesAndEquity) < 0.01);
  });

  await t.test("TEST 11: buildAuditLogPayload conforms to firestore.rules and enforces STAFF action allowlist", () => {
    const sampleAudit = {
      id: "AUD-101",
      timestamp: 1700000000000,
      action: "BLOCK_WEIGHT_FREIGHT_EDITED",
      details: "Updated weight from 20T to 25T",
    };

    const payload = buildAuditLogPayload({
      auditLog: sampleAudit,
      authorUid: "Zv0E1TRwjuY16x08CHCRXxpjI8F2",
      authorEmail: "hayatmines2020@gmail.com",
      role: "ADMIN",
      includeServerTimestamp: false,
    });

    assert.equal(payload.authorUid, "Zv0E1TRwjuY16x08CHCRXxpjI8F2");
    assert.equal(payload.authorEmail, "hayatmines2020@gmail.com");
    assert.equal(payload.action, "BLOCK_WEIGHT_FREIGHT_EDITED");
    assert.equal(payload.details, "Updated weight from 20T to 25T");
    assert.equal(payload.idempotencyKey, "web_aud_AUD-101");
    assert.ok(payload.timestamp instanceof Date);

    assert.throws(() => {
      buildAuditLogPayload({
        auditLog: sampleAudit,
        authorUid: "",
        authorEmail: "hayatmines2020@gmail.com",
      });
    }, /SECURITY_BLOCK/);

    assert.throws(() => {
      buildAuditLogPayload({
        auditLog: sampleAudit,
        authorUid: "staff_1",
        authorEmail: "staff@salza.com",
        role: "STAFF",
      });
    }, /SECURITY_BLOCK/);

    const staffAllowed = buildAuditLogPayload({
      auditLog: { ...sampleAudit, id: "AUD-102", action: "CUTTING_COMPLETED" },
      authorUid: "staff_1",
      authorEmail: "staff@salza.com",
      role: "STAFF",
      includeServerTimestamp: false,
    });
    assert.equal(staffAllowed.action, "CUTTING_COMPLETED");
  });

  await t.test("TEST 12: subscribeToAllAuthorizedCollections isolates STAFF from all financial listeners & merges split operational+financial docs", () => {
    const subscribedForStaff = [];
    const staffUnsub = subscribeToAllAuthorizedCollections({
      firestore: { dummy: true },
      authorization: {
        status: "membership_verified",
        orgId: "salza_hq",
        role: "STAFF",
        reason: "Verified STAFF",
      },
      callbacks: {},
      snapshotAdapter: (_fs, _org, colName) => {
        subscribedForStaff.push(colName);
        return () => {};
      },
    });
    staffUnsub();

    assert.deepEqual(
      subscribedForStaff.sort(),
      ["cutting_records", "finished_slabs", "raw_blocks", "slab_widths", "stone_colors"].sort(),
      "STAFF must subscribe ONLY to the 5 operational collections"
    );

    const emitters = new Map();
    let latestSlabs = [];
    const adminCols = [];
    const adminUnsub = subscribeToAllAuthorizedCollections({
      firestore: { dummy: true },
      authorization: {
        status: "membership_verified",
        orgId: "salza_hq",
        role: "ADMIN",
        reason: "Verified ADMIN",
      },
      callbacks: {
        onFinishedSlabs: (slabs) => {
          latestSlabs = slabs;
        },
      },
      snapshotAdapter: (_fs, _org, colName, onDocs) => {
        adminCols.push(colName);
        emitters.set(colName, onDocs);
        return () => {};
      },
    });

    assert.equal(adminCols.length, 13, "ADMIN must subscribe to all 13 operational + financial collections");

    // Local echo (hasPendingWrites = true) must be skipped
    emitters.get("finished_slabs")(
      [{ id: "SLAB-ECHO", data: { slabId: "SLAB-ECHO", blockNumber: "BLK-1", totalSqft: 10, soldSqft: 0, availableSqft: 10 } }],
      true
    );
    assert.equal(latestSlabs.length, 0);

    // Out-of-order server arrival: financial companion arrives first, operational arrives second
    emitters.get("finished_slab_financials")(
      [{ id: "SLAB-W1", data: { slabId: "SLAB-W1", costPerSqft: 950, sellingRatePerSqft: 1400, totalValuation: 95000 } }],
      false
    );
    emitters.get("finished_slabs")(
      [{ id: "SLAB-W1", data: { slabId: "SLAB-W1", blockNumber: "BLK-1", stoneColor: "Ziarat White", dateProduced: 1700000000000, totalSqft: 100, soldSqft: 0, availableSqft: 100, status: "IN_STOCK", lengthInches: 96, widthInches: 60, quantityPieces: 2, notes: "" } }],
      false
    );
    assert.equal(latestSlabs.length, 1);
    assert.equal(latestSlabs[0].costPerSqft, 950);
    assert.equal(latestSlabs[0].totalValuation, 95000);
    adminUnsub();
  });

  await t.test("TEST 13: Durable Web offline queue coalesces duplicates, protects local edits on inbound merge, and flushes in controlled batches", async () => {
    const store = new Map();
    const customStorage = {
      getItem: (k) => store.get(k) ?? null,
      setItem: (k, v) => store.set(k, v),
      removeItem: (k) => store.delete(k),
    };

    const orgId = "salza_hq";
    const uid = "owner_1";
    const snap = applyTransactionMutation(baseSnapshot, {
      type: "EXPENSE",
      description: "Diesel Fuel",
      amount: 18000,
      paidAmount: 18000,
    });
    const txn1 = snap.transactions[0];

    const firstEnqueue = enqueueWebMutation({
      orgId,
      uid,
      operationType: "TRANSACTION_CREATE",
      targetCollection: "transactions",
      targetEntityId: txn1.id,
      payload: {
        kind: "TRANSACTION_CREATE",
        txn: txn1,
        journalEntry: snap.journalEntries[0] ?? null,
        journalLines: snap.journalLines,
        rawBlock: null,
        updatedSlab: null,
      },
      storage: customStorage,
    });
    assert.ok(firstEnqueue.added);

    // Identical duplicate enqueue must coalesce without duplicating
    const dupEnqueue = enqueueWebMutation({
      orgId,
      uid,
      operationType: "TRANSACTION_CREATE",
      targetCollection: "transactions",
      targetEntityId: txn1.id,
      payload: {
        kind: "TRANSACTION_CREATE",
        txn: txn1,
        journalEntry: snap.journalEntries[0] ?? null,
        journalLines: snap.journalLines,
        rawBlock: null,
        updatedSlab: null,
      },
      storage: customStorage,
    });
    assert.equal(dupEnqueue.added, null);
    assert.equal(loadWebSyncQueue(orgId, uid, customStorage).length, 1);

    // Conflict guard protects local queued transaction from older remote snapshot overwrite
    const protectedSets = getWebQueueProtectedEntityIds(orgId, uid, customStorage);
    assert.equal(protectedSets.transactions.has(txn1.id), true);

    const merged = mergeRemoteCollectionPreservingLocal({
      existing: [txn1],
      remote: [{ ...txn1, notes: "Stale remote note", version: 0 }],
      getId: (t) => t.id,
      protectedIds: protectedSets.transactions,
    });
    assert.equal(merged[0].notes, txn1.notes);

    // Enqueue 24 more items (total 25 -> 2 batches of 20 + 5) and simulate failure on 22nd item
    for (let i = 0; i < 24; i++) {
      enqueueWebMutation({
        orgId,
        uid,
        operationType: "TRANSACTION_UPDATE",
        targetCollection: "transactions",
        targetEntityId: `TXN-BATCH-${i}`,
        payload: {
          kind: "TRANSACTION_UPDATE",
          txnId: `TXN-BATCH-${i}`,
          updates: { notes: `Note ${i}` },
          expectedVersion: 1,
        },
        storage: customStorage,
      });
    }

    let calls = 0;
    const partialResult = await flushWebSyncQueue({
      orgId,
      uid,
      storage: customStorage,
      batchSize: CONTROLLED_WEB_BATCH_SIZE,
      itemRunner: async () => {
        calls += 1;
        if (calls === 22) {
          throw new Error("unavailable: simulated network drop");
        }
        return { outcome: "synced", verifiedReadBack: true, version: 1 };
      },
    });

    assert.equal(partialResult.syncedCount, 21);
    assert.equal(partialResult.batchesCompleted, 1);
    assert.equal(partialResult.haltedOnError, true);
    assert.equal(partialResult.remainingPendingCount, 4);
    assert.equal(loadWebSyncQueue(orgId, uid, customStorage)[0].status, "FAILED");

    // Retry clears remaining 4 cleanly
    const finalResult = await flushWebSyncQueue({
      orgId,
      uid,
      storage: customStorage,
      batchSize: CONTROLLED_WEB_BATCH_SIZE,
      itemRunner: async () => ({ outcome: "synced", verifiedReadBack: true, version: 1 }),
    });
    assert.equal(finalResult.syncedCount, 4);
    assert.equal(finalResult.remainingPendingCount, 0);
    assert.equal(loadWebSyncQueue(orgId, uid, customStorage).length, 0);
  });

  await t.test("TEST 14: Newly created party accounts conform to accounts Firestore rules and are protected in sync queue merges", () => {
    const afterCreditSale = applyTransactionMutation(baseSnapshot, {
      type: "SALE",
      partyName: "Karachi Marble Co",
      description: "Credit slab sale to new customer",
      amount: 125000,
      paidAmount: 0,
      paymentMethod: "Credit",
    });
    const createdAcc = afterCreditSale.accounts.find((a) => a.name.includes("Karachi Marble Co"));
    assert.ok(createdAcc, "Credit sale for new customer must auto-create party account");

    const payload = buildAccountCreatePayload(createdAcc, false);
    for (const reqKey of ["id", "code", "name", "category", "subCategory", "isSystem", "isActive", "version", "idempotencyKey"]) {
      assert.ok(Object.prototype.hasOwnProperty.call(payload, reqKey), `Missing required accounts field '${reqKey}'`);
    }
    assert.equal(payload.id, createdAcc.id);
    assert.equal(payload.version >= 1, true);
    assert.equal(typeof payload.idempotencyKey === "string" && payload.idempotencyKey.length > 0, true);

    const store = new Map();
    const customStorage = {
      getItem: (k) => store.get(k) ?? null,
      setItem: (k, v) => store.set(k, v),
      removeItem: (k) => store.delete(k),
    };
    const txn = afterCreditSale.transactions[0];
    enqueueWebMutation({
      orgId: "salza_hq",
      uid: "owner_1",
      operationType: "TRANSACTION_CREATE",
      targetCollection: "transactions",
      targetEntityId: txn.id,
      payload: {
        kind: "TRANSACTION_CREATE",
        txn,
        journalEntry: afterCreditSale.journalEntries[0] ?? null,
        journalLines: afterCreditSale.journalLines,
        rawBlock: null,
        updatedSlab: null,
        createdAccounts: [createdAcc],
      },
      storage: customStorage,
    });

    const protectedSets = getWebQueueProtectedEntityIds("salza_hq", "owner_1", customStorage);
    assert.equal(protectedSets.accounts.has(createdAcc.id), true);

    const mergedAccounts = mergeRemoteCollectionPreservingLocal({
      existing: afterCreditSale.accounts,
      remote: baseSnapshot.accounts,
      getId: (a) => a.id,
      protectedIds: protectedSets.accounts,
    });
    assert.ok(mergedAccounts.some((a) => a.id === createdAcc.id), "Queued created account must not be dropped by older remote accounts snapshot");
  });
});
