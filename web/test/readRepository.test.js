import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import {
  NAMED_FIRESTORE_DATABASE_ID,
  firebaseProjectMetadata,
} from "../src/config/firebase.ts";
import {
  canAccessModuleRoute,
  classifyFirestoreError,
  fetchReadOnlyErpSnapshot,
} from "../src/services/firestoreReadRepository.ts";
import {
  computeBalanceSheet,
  computeCutterLedgerSummaries,
  computeDashboardSummary,
  computeMonthlyTrends,
  computePartySummaries,
  computeProfitAndLoss,
  computeStoneBreakdown,
  computeTrialBalance,
} from "../src/services/erpAccounting.ts";
import { isEmulatorEnvironment } from "../src/services/firestoreSyncService.ts";

const VALID_DB = NAMED_FIRESTORE_DATABASE_ID;

const SAMPLE_COLLECTIONS = {
  accounts: [
    {
      id: "acc_cash_muhammad",
      data: {
        id: "acc_cash_muhammad",
        code: "1010",
        name: "Muhammad Account",
        category: "ASSET",
        subCategory: "CASH",
        partyType: "CASH_HOLDER",
        isSystem: true,
        isActive: true,
        openingBalance: 100000,
      },
    },
    {
      id: "acc_cash_salman",
      data: {
        id: "acc_cash_salman",
        code: "1020",
        name: "Salman Sb Account",
        category: "ASSET",
        subCategory: "CASH",
        partyType: "CASH_HOLDER",
        isSystem: true,
        isActive: true,
        openingBalance: 50000,
      },
    },
    {
      id: "acc_equity_muhammad",
      data: {
        id: "acc_equity_muhammad",
        code: "3010",
        name: "Muhammad Capital",
        category: "EQUITY",
        subCategory: "CAPITAL",
        isSystem: true,
        isActive: true,
        openingBalance: 150000,
      },
    },
    {
      id: "acc_inv_raw_blocks",
      data: {
        id: "acc_inv_raw_blocks",
        code: "1310",
        name: "Raw Block Inventory",
        category: "ASSET",
        subCategory: "INVENTORY_RAW",
        isSystem: true,
        isActive: true,
        openingBalance: 0,
      },
    },
    {
      id: "acc_inv_finished_slabs",
      data: {
        id: "acc_inv_finished_slabs",
        code: "1320",
        name: "Finished Slab Inventory",
        category: "ASSET",
        subCategory: "INVENTORY_FINISHED",
        isSystem: true,
        isActive: true,
        openingBalance: 0,
      },
    },
    {
      id: "acc_rev_sales",
      data: {
        id: "acc_rev_sales",
        code: "4010",
        name: "Sales Revenue",
        category: "REVENUE",
        subCategory: "SALES",
        isSystem: true,
        isActive: true,
        openingBalance: 0,
      },
    },
    {
      id: "acc_cogs_stone",
      data: {
        id: "acc_cogs_stone",
        code: "5010",
        name: "Stone Cost of Goods Sold",
        category: "COGS",
        subCategory: "PURCHASES",
        isSystem: true,
        isActive: true,
        openingBalance: 0,
      },
    },
    {
      id: "acc_supp_khan",
      data: {
        id: "acc_supp_khan",
        code: "2100-KHA",
        name: "Khan Quarry – Supplier Payable",
        category: "LIABILITY",
        subCategory: "PAYABLE",
        partyType: "SUPPLIER",
        isSystem: false,
        isActive: true,
        openingBalance: 0,
      },
    },
    {
      id: "acc_cust_ali",
      data: {
        id: "acc_cust_ali",
        code: "1200-ALI",
        name: "Ali Marble – Customer Receivable",
        category: "ASSET",
        subCategory: "RECEIVABLE",
        partyType: "CUSTOMER",
        isSystem: false,
        isActive: true,
        openingBalance: 0,
      },
    },
    {
      id: "acc_cutter_alps",
      data: {
        id: "acc_cutter_alps",
        code: "2200-ALP",
        name: "Alps Saw – Cutting Payable",
        category: "LIABILITY",
        subCategory: "PAYABLE",
        partyType: "CUTTING_COMPANY",
        isSystem: false,
        isActive: true,
        openingBalance: 0,
      },
    },
    {
      id: "acc_exp_freight",
      data: {
        id: "acc_exp_freight",
        code: "6010",
        name: "Freight & Transportation Expense",
        category: "EXPENSE",
        subCategory: "TRANSPORT_EXPENSE",
        isSystem: true,
        isActive: true,
        openingBalance: 0,
      },
    },
  ],
  raw_blocks: [
    {
      id: "RF-101",
      data: {
        blockNumber: "RF-101",
        purchaseDate: Date.UTC(2026, 10, 12),
        purchaseDateString: "2026-11-12",
        stoneColor: "Ziarat White",
        vehicleNumber: "LEJ-402",
        weightTons: 20,
        cuttingStatus: "RAW",
        purchaseStatus: "FINALIZED",
        // Even if embedded financial fields exist, STAFF must not receive them
        supplierName: "Khan Quarry",
        ratePerTon: 5000,
        totalLandedCost: 110000,
      },
    },
  ],
  raw_block_financials: [
    {
      id: "RF-101",
      data: {
        supplierName: "Khan Quarry",
        ratePerTon: 5000,
        purchaseCost: 100000,
        freightCost: 10000,
        totalLandedCost: 110000,
      },
    },
  ],
  finished_slabs: [
    {
      id: "SLAB-101-A",
      data: {
        slabId: "SLAB-101-A",
        blockNumber: "RF-100",
        stoneColor: "Ziarat White",
        dateProduced: Date.UTC(2026, 10, 14),
        totalSqft: 1000,
        soldSqft: 200,
        availableSqft: 800,
        status: "PARTIALLY_SOLD",
        lengthInches: 96,
        widthInches: 60,
        quantityPieces: 20,
      },
    },
  ],
  finished_slab_financials: [
    {
      id: "SLAB-101-A",
      data: {
        costPerSqft: 120,
        sellingRatePerSqft: 300,
        totalValuation: 96000,
      },
    },
  ],
  cutting_records: [
    {
      id: "CUT-01",
      data: {
        id: "CUT-01",
        blockNumber: "RF-100",
        cuttingDate: Date.UTC(2026, 10, 13),
        cuttingDateString: "2026-11-13",
        cutterName: "Alps Saw",
        producedSqft: 1000,
        wasteTons: 1.5,
        status: "COMPLETED",
        dispatchWeightTons: 18,
        wastageSqft: 40,
        cutterCharges: 180000,
        totalCuttingCost: 180000,
        paidAmount: 100000,
      },
    },
  ],
  transactions: [
    {
      id: "TXN-PUR-1",
      data: {
        id: "TXN-PUR-1",
        date: Date.UTC(2026, 10, 12),
        dateString: "2026-11-12",
        type: "PURCHASE",
        partyName: "Khan Quarry",
        description: "Purchase Block RF-101",
        amount: 110000,
        freightAmount: 10000,
        paidAmount: 10000,
        isReversed: false,
        purchaseStatus: "FINALIZED",
        paymentStatus: "PARTIALLY_PAID",
      },
    },
    {
      id: "TXN-SAL-1",
      data: {
        id: "TXN-SAL-1",
        date: Date.UTC(2026, 10, 15),
        dateString: "2026-11-15",
        type: "SALE",
        partyName: "Ali Marble",
        description: "Sold 200 sqft Ziarat White",
        amount: 60000,
        paidAmount: 25000,
        isReversed: false,
        purchaseStatus: "FINALIZED",
        paymentStatus: "PARTIALLY_PAID",
      },
    },
    {
      id: "TXN-REV-IGNORED",
      data: {
        id: "TXN-REV-IGNORED",
        date: Date.UTC(2026, 10, 15),
        dateString: "2026-11-15",
        type: "PURCHASE",
        partyName: "Khan Quarry",
        description: "Reversed purchase",
        amount: 999999,
        isReversed: true,
        purchaseStatus: "FINALIZED",
      },
    },
  ],
  journal_entries: [
    {
      id: "JE-TXN-PUR-1",
      data: {
        id: "JE-TXN-PUR-1",
        transactionId: "TXN-PUR-1",
        date: Date.UTC(2026, 10, 12),
        reference: "TXN-PUR-1",
        description: "Purchase RF-101",
      },
    },
    {
      id: "JE-TXN-SAL-1",
      data: {
        id: "JE-TXN-SAL-1",
        transactionId: "TXN-SAL-1",
        date: Date.UTC(2026, 10, 15),
        reference: "TXN-SAL-1",
        description: "Sale 200 sqft",
      },
    },
  ],
  journal_lines: [
    // Purchase JE: Dr Raw Inv 110k, Cr Cash 10k, Cr Supplier Payable 100k
    {
      id: "jl_1",
      data: {
        journalEntryId: "JE-TXN-PUR-1",
        accountId: "acc_inv_raw_blocks",
        accountName: "Raw Block Inventory",
        debit: 110000,
        credit: 0,
        description: "RF-101 landed",
        lineIndex: 0,
      },
    },
    {
      id: "jl_2",
      data: {
        journalEntryId: "JE-TXN-PUR-1",
        accountId: "acc_cash_muhammad",
        accountName: "Muhammad Account",
        debit: 0,
        credit: 10000,
        description: "Freight paid",
        lineIndex: 1,
      },
    },
    {
      id: "jl_3",
      data: {
        journalEntryId: "JE-TXN-PUR-1",
        accountId: "acc_supp_khan",
        accountName: "Khan Quarry – Supplier Payable",
        debit: 0,
        credit: 100000,
        description: "Payable for RF-101",
        lineIndex: 2,
      },
    },
    // Sale JE: Dr Cash 25k, Dr Ali Marble 35k, Cr Sales Revenue 60k; Dr COGS 24k, Cr Finished Slab Inv 24k
    {
      id: "jl_4",
      data: {
        journalEntryId: "JE-TXN-SAL-1",
        accountId: "acc_cash_muhammad",
        accountName: "Muhammad Account",
        debit: 25000,
        credit: 0,
        description: "Cash on sale",
        lineIndex: 0,
      },
    },
    {
      id: "jl_5",
      data: {
        journalEntryId: "JE-TXN-SAL-1",
        accountId: "acc_cust_ali",
        accountName: "Ali Marble – Customer Receivable",
        debit: 35000,
        credit: 0,
        description: "Receivable from Ali Marble",
        lineIndex: 1,
      },
    },
    {
      id: "jl_6",
      data: {
        journalEntryId: "JE-TXN-SAL-1",
        accountId: "acc_rev_sales",
        accountName: "Sales Revenue",
        debit: 0,
        credit: 60000,
        description: "Slab sale revenue",
        lineIndex: 2,
      },
    },
    {
      id: "jl_7",
      data: {
        journalEntryId: "JE-TXN-SAL-1",
        accountId: "acc_cogs_stone",
        accountName: "Stone Cost of Goods Sold",
        debit: 24000,
        credit: 0,
        description: "COGS 200 * 120",
        lineIndex: 3,
      },
    },
    {
      id: "jl_8",
      data: {
        journalEntryId: "JE-TXN-SAL-1",
        accountId: "acc_inv_finished_slabs",
        accountName: "Finished Slab Inventory",
        debit: 0,
        credit: 24000,
        description: "Inventory reduction",
        lineIndex: 4,
      },
    },
  ],
  stone_colors: [{ id: "c1", data: { name: "Ziarat White", hexCode: "#F5F5F5", isActive: true } }],
  slab_widths: [{ id: "w1", data: { widthInches: 60, isCustom: false, isActive: true } }],
  audit_logs: [{ id: "log1", data: { timestamp: Date.UTC(2026, 10, 12), action: "SYSTEM_INITIALIZED", details: "OK" } }],
};

test("Phase 3C-6 Read-Only Firestore Integration & Security Suite", async (t) => {
  await t.test("TEST 1: Unauthenticated or unverified membership executes ZERO Firestore reads", async () => {
    let called = 0;
    const reader = async () => {
      called++;
      return [];
    };

    for (const status of ["not_checked", "pending_membership", "denied"]) {
      await assert.rejects(
        () =>
          fetchReadOnlyErpSnapshot({
            authorization: { status, orgId: null, role: null, reason: "Unverified" },
            firestore: null,
            boundDatabaseId: VALID_DB,
            collectionReader: reader,
          }),
        /Access denied/
      );
    }

    // Wrong organization ID is also blocked
    await assert.rejects(
      () =>
        fetchReadOnlyErpSnapshot({
          authorization: {
            status: "membership_verified",
            orgId: "other_org",
            role: "ADMIN",
            reason: "Wrong org",
          },
          firestore: null,
          boundDatabaseId: VALID_DB,
          collectionReader: reader,
        }),
      /Access denied/
    );

    assert.equal(called, 0);
  });

  await t.test("TEST 2: Default Firestore database '(default)' is strictly rejected", async () => {
    await assert.rejects(
      () =>
        fetchReadOnlyErpSnapshot({
          authorization: {
            status: "membership_verified",
            orgId: "salza_hq",
            role: "ADMIN",
            reason: "Verified",
          },
          firestore: null,
          boundDatabaseId: "(default)",
          collectionReader: async () => [],
        }),
      /Must exclusively use/
    );
  });

  await t.test("TEST 3: STAFF role is blocked from financial routes & financial collections", async () => {
    const queriedCollections = [];
    const reader = async (orgId, collectionName) => {
      assert.equal(orgId, "salza_hq");
      queriedCollections.push(collectionName);
      return SAMPLE_COLLECTIONS[collectionName] ?? [];
    };

    const staffAuth = {
      status: "membership_verified",
      orgId: "salza_hq",
      role: "STAFF",
      reason: "Active STAFF",
    };

    // Route access checks
    assert.equal(canAccessModuleRoute(staffAuth, "dashboard"), false);
    assert.equal(canAccessModuleRoute(staffAuth, "transactions"), false);
    assert.equal(canAccessModuleRoute(staffAuth, "accounts_ledgers"), false);
    assert.equal(canAccessModuleRoute(staffAuth, "customers_suppliers"), false);
    assert.equal(canAccessModuleRoute(staffAuth, "reports"), false);
    assert.equal(canAccessModuleRoute(staffAuth, "raw_blocks"), true);
    assert.equal(canAccessModuleRoute(staffAuth, "finished_slabs"), true);
    assert.equal(canAccessModuleRoute(staffAuth, "cutting_production"), true);

    const snapshot = await fetchReadOnlyErpSnapshot({
      authorization: staffAuth,
      firestore: null,
      boundDatabaseId: VALID_DB,
      collectionReader: reader,
    });

    assert.equal(snapshot.includesFinancials, false);
    assert.deepEqual(
      queriedCollections.sort(),
      ["cutting_records", "finished_slabs", "raw_blocks", "slab_widths", "stone_colors"]
    );
    assert.equal(snapshot.accounts.length, 0);
    assert.equal(snapshot.transactions.length, 0);
    assert.equal(snapshot.auditLogs.length, 0);

    // Financial fields strictly stripped even if present on operational docs
    assert.equal(snapshot.rawBlocks[0]?.supplierName, null);
    assert.equal(snapshot.rawBlocks[0]?.ratePerTon, null);
    assert.equal(snapshot.rawBlocks[0]?.totalLandedCost, null);
    assert.equal(snapshot.finishedSlabs[0]?.costPerSqft, null);
    assert.equal(snapshot.finishedSlabs[0]?.sellingRatePerSqft, null);
    assert.equal(snapshot.cuttingRecords[0]?.cutterCharges, null);
    assert.equal(snapshot.cuttingRecords[0]?.totalCuttingCost, null);
  });

  await t.test("TEST 4: ADMIN full snapshot merges companion financials & computes Android-parity reports", async () => {
    const queriedCollections = [];
    const reader = async (orgId, collectionName) => {
      assert.equal(orgId, "salza_hq");
      queriedCollections.push(collectionName);
      return SAMPLE_COLLECTIONS[collectionName] ?? [];
    };

    const adminAuth = {
      status: "membership_verified",
      orgId: "salza_hq",
      role: "ADMIN",
      isRootOwner: true,
      reason: "Root Owner",
    };

    const snap = await fetchReadOnlyErpSnapshot({
      authorization: adminAuth,
      firestore: null,
      boundDatabaseId: VALID_DB,
      collectionReader: reader,
    });

    assert.equal(snap.includesFinancials, true);
    assert.equal(snap.rawBlocks[0]?.supplierName, "Khan Quarry");
    assert.equal(snap.rawBlocks[0]?.totalLandedCost, 110000);
    assert.equal(snap.finishedSlabs[0]?.costPerSqft, 120);
    assert.equal(snap.finishedSlabs[0]?.sellingRatePerSqft, 300);
    assert.equal(snap.cuttingRecords[0]?.totalCuttingCost, 180000);

    const dash = computeDashboardSummary(
      snap.accounts,
      snap.transactions,
      snap.journalLines,
      snap.rawBlocks,
      snap.finishedSlabs
    );
    assert.equal(dash.totalSales, 60000);
    assert.equal(dash.totalPurchases, 110000); // Reversed txn excluded
    assert.equal(dash.grossProfit, 36000); // 60000 - 24000 COGS
    assert.equal(dash.netProfit, 36000);
    assert.equal(dash.muhammadCash, 115000); // 100k - 10k + 25k
    assert.equal(dash.salmanCash, 50000);
    assert.equal(dash.cashInHand, 165000);
    assert.equal(dash.totalReceivables, 35000);
    assert.equal(dash.totalPayables, 100000);
    assert.equal(dash.rawBlockStockValue, 110000);
    assert.equal(dash.finishedSlabStockValue, 96000); // 800 * 120
    assert.equal(dash.activeTransactionCount, 2);

    const pnl = computeProfitAndLoss(
      snap.accounts,
      snap.journalLines,
      snap.rawBlocks,
      snap.finishedSlabs
    );
    assert.equal(pnl.salesRevenue, 60000);
    assert.equal(pnl.costOfGoodsSold, 24000);
    assert.equal(pnl.netProfit, 36000);

    const bs = computeBalanceSheet(
      snap.accounts,
      snap.journalLines,
      snap.rawBlocks,
      snap.finishedSlabs
    );
    assert.equal(bs.retainedEarnings, 36000);

    const tb = computeTrialBalance(snap.accounts, snap.journalLines);
    const tbDebits = tb.reduce((s, r) => s + r.debit, 0);
    const tbCredits = tb.reduce((s, r) => s + r.credit, 0);
    assert.ok(Math.abs(tbDebits - tbCredits) < 0.01);

    const parties = computePartySummaries(snap.accounts, snap.transactions, snap.journalLines);
    const ali = parties.find((p) => p.accountId === "acc_cust_ali");
    const khan = parties.find((p) => p.accountId === "acc_supp_khan");
    assert.equal(ali?.netBalance, 35000);
    assert.equal(khan?.netBalance, 100000);

    const cutters = computeCutterLedgerSummaries(
      snap.accounts,
      snap.cuttingRecords,
      snap.journalLines
    );
    assert.equal(cutters[0]?.cutterName, "Alps Saw");

    const colors = computeStoneBreakdown(snap.rawBlocks, snap.finishedSlabs);
    assert.equal(colors[0]?.color, "Ziarat White");
    assert.equal(colors[0]?.rawTons, 20);
    assert.equal(colors[0]?.slabSqft, 800);

    const trends = computeMonthlyTrends(
      snap.accounts,
      snap.journalEntries,
      snap.journalLines,
      snap.transactions
    );
    assert.equal(trends.length, 1);
    assert.equal(trends[0]?.sales, 60000);
  });

  await t.test("TEST 5: Firestore permission-denied error is classified safely", async () => {
    const reader = async () => {
      const err = new Error("Missing or insufficient permissions.");
      err.code = "permission-denied";
      throw err;
    };

    try {
      await fetchReadOnlyErpSnapshot({
        authorization: {
          status: "membership_verified",
          orgId: "salza_hq",
          role: "ADMIN",
          reason: "Verified",
        },
        firestore: null,
        boundDatabaseId: VALID_DB,
        collectionReader: reader,
      });
      assert.fail("Expected rejection");
    } catch (err) {
      const classified = classifyFirestoreError(err);
      assert.equal(classified.kind, "permission_denied");
      assert.equal(classified.code, "permission-denied");
    }
  });

  await t.test("TEST 6: Static Cloud Sync Audit — liveSyncEnabled === true on Spark Free named DB", () => {
    assert.equal(firebaseProjectMetadata.liveSyncEnabled, true, "liveSyncEnabled must be true for two-way cloud sync");
    assert.equal(firebaseProjectMetadata.sparkPlanOnly, true, "Must remain on Spark Free plan");
    assert.equal(
      firebaseProjectMetadata.firestoreDatabaseId,
      "ai-studio-android-salzasto-e3ac1931-709d-4d25-9d9c-4261ba312a17"
    );
  });
});

test("Phase 3C-8 Production Backup Parity, Accounting Fixes & STAFF Financial Isolation", async (t) => {
  const candidates = [
    path.resolve(process.cwd(), "public/assets/aistudio/SalZaStone_Backup_20261122_170320_76723845.json"),
    path.resolve(process.cwd(), "../public/assets/aistudio/SalZaStone_Backup_20261122_170320_76723845.json"),
  ];
  const backupPath = candidates.find((p) => fs.existsSync(p));
  assert.ok(backupPath, "Production backup JSON must exist");
  const backup = JSON.parse(fs.readFileSync(backupPath, "utf8"));

  // Build simulated Firestore collections mirroring Phase 3C-8 financial companion separation
  const collections = {
    accounts: backup.accounts.map((a) => ({ id: a.id, data: { ...a } })),
    stone_colors: backup.stone_colors.map((c) => ({ id: `color_${c.name}`, data: { ...c } })),
    slab_widths: backup.slab_widths.map((w) => ({ id: `width_${w.widthInches}`, data: { ...w } })),
    raw_blocks: backup.raw_blocks.map((b) => ({
      id: b.blockNumber,
      data: {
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
      },
    })),
    raw_block_financials: backup.raw_blocks.map((b) => ({
      id: b.blockNumber,
      data: {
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
      },
    })),
    finished_slabs: backup.finished_slabs.map((s) => ({
      id: s.slabId,
      data: {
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
        quantityPieces: s.quantityPieces,
        notes: s.notes,
      },
    })),
    finished_slab_financials: backup.finished_slabs.map((s) => ({
      id: s.slabId,
      data: {
        slabId: s.slabId,
        blockNumber: s.blockNumber,
        costPerSqft: s.costPerSqft,
        sellingRatePerSqft: s.sellingRatePerSqft,
        totalValuation: s.availableSqft * s.costPerSqft,
      },
    })),
    cutting_records: backup.cutting_records.map((c) => ({ id: c.id, data: { ...c } })),
    transactions: backup.transactions.map((tx) => ({ id: tx.id, data: { ...tx } })),
    journal_entries: backup.journal_entries.map((je) => ({ id: je.id, data: { ...je } })),
    journal_lines: backup.journal_lines.map((jl, idx) => ({
      id: `jl_${jl.journalEntryId}_${idx}`,
      data: { ...jl, id: `jl_${jl.journalEntryId}_${idx}`, lineIndex: idx },
    })),
    audit_logs: backup.audit_logs.map((l, idx) => ({
      id: `log_${l.timestamp}_${idx}`,
      data: {
        id: `log_${l.timestamp}_${idx}`,
        historicalTimestampMs: l.timestamp,
        timestamp: { toMillis: () => 1795400000000 },
        action: l.action,
        details: l.details,
        isMigratedHistoricalLog: true,
        migrationActorUid: "Zv0E1TRwjuY16x08CHCRXxpjI8F2",
        migrationActorEmail: "hayatmines2020@gmail.com",
      },
    })),
  };

  await t.test("TEST 7: Web accounting matches Android 1:1 on production backup (Balance Sheet 0.00 delta, Cash-in-Hand fix, Stone color merge)", async () => {
    const adminSnap = await fetchReadOnlyErpSnapshot({
      authorization: {
        status: "membership_verified",
        orgId: "salza_hq",
        role: "ADMIN",
        isRootOwner: true,
        reason: "Root Owner",
      },
      firestore: null,
      boundDatabaseId: VALID_DB,
      collectionReader: async (_orgId, col) => collections[col] ?? [],
    });

    assert.equal(adminSnap.includesFinancials, true);
    assert.equal(adminSnap.rawBlocks.length, 10);
    assert.equal(adminSnap.finishedSlabs.length, 40);
    assert.equal(adminSnap.auditLogs.length, 72);
    // Migrated audit_logs retain historicalTimestampMs without inventing historical authorUid
    assert.equal(adminSnap.auditLogs[0]?.authorUid, undefined);

    const dash = computeDashboardSummary(
      adminSnap.accounts,
      adminSnap.transactions,
      adminSnap.journalLines,
      adminSnap.rawBlocks,
      adminSnap.finishedSlabs
    );
    assert.ok(Math.abs(dash.cashInHand - -1356360) < 0.01, `Expected -1356360 got ${dash.cashInHand}`);
    assert.ok(Math.abs(dash.muhammadCash - -654731) < 0.01);
    assert.ok(Math.abs(dash.salmanCash - -701629) < 0.01);

    const pnl = computeProfitAndLoss(
      adminSnap.accounts,
      adminSnap.journalLines,
      adminSnap.rawBlocks,
      adminSnap.finishedSlabs
    );
    assert.ok(Math.abs(pnl.netProfit - -116840) < 0.01);

    const bs = computeBalanceSheet(
      adminSnap.accounts,
      adminSnap.journalLines,
      adminSnap.rawBlocks,
      adminSnap.finishedSlabs
    );
    assert.ok(Math.abs(bs.totalAssets - -70130) < 0.01);
    assert.ok(Math.abs(bs.totalLiabilitiesAndEquity - -70130) < 0.01);
    assert.ok(Math.abs(bs.totalAssets - bs.totalLiabilitiesAndEquity) < 0.01);
    const wip = bs.currentAssets.find((a) => a.name === "Cutting Work-in-Progress (Unallocated)");
    assert.ok(wip && Math.abs(wip.amount - 561450) < 0.01);

    const tb = computeTrialBalance(adminSnap.accounts, adminSnap.journalLines);
    const tbDebits = tb.reduce((s, r) => s + r.debit, 0);
    const tbCredits = tb.reduce((s, r) => s + r.credit, 0);
    assert.ok(Math.abs(tbDebits - tbCredits) < 0.01);

    const cutters = computeCutterLedgerSummaries(
      adminSnap.accounts,
      adminSnap.cuttingRecords,
      adminSnap.journalLines
    );
    const active = new Set(cutters.flatMap((c) => c.activeBlocks));
    assert.equal(active.has("PR005"), true);
    assert.equal(active.has("RF003"), true);
    assert.equal(active.has("GR001"), true);

    const stoneBreakdown = computeStoneBreakdown(adminSnap.rawBlocks, adminSnap.finishedSlabs);
    const redRows = stoneBreakdown.filter((r) => r.color.toLowerCase() === "red fantasy");
    assert.equal(redRows.length, 1);
    assert.equal(redRows[0]?.color, "Red Fantasy");
  });

  await t.test("TEST 8: STAFF role never queries companion financials and receives null financial values across production snapshot", async () => {
    const queried = [];
    const staffSnap = await fetchReadOnlyErpSnapshot({
      authorization: {
        status: "membership_verified",
        orgId: "salza_hq",
        role: "STAFF",
        reason: "Staff member",
      },
      firestore: null,
      boundDatabaseId: VALID_DB,
      collectionReader: async (_orgId, col) => {
        queried.push(col);
        return collections[col] ?? [];
      },
    });

    assert.equal(staffSnap.includesFinancials, false);
    assert.equal(queried.includes("raw_block_financials"), false);
    assert.equal(queried.includes("finished_slab_financials"), false);
    assert.equal(queried.includes("transactions"), false);
    assert.equal(queried.includes("accounts"), false);
    assert.equal(staffSnap.rawBlocks.length, 10);
    assert.equal(staffSnap.finishedSlabs.length, 40);
    for (const b of staffSnap.rawBlocks) {
      assert.equal(b.supplierName, null);
      assert.equal(b.totalLandedCost, null);
      assert.equal(b.cuttingCost, null);
    }
    for (const s of staffSnap.finishedSlabs) {
      assert.equal(s.costPerSqft, null);
      assert.equal(s.sellingRatePerSqft, null);
      assert.equal(s.totalValuation, null);
    }
  });

  await t.test("TEST 9: Exact failing collection path is surfaced on permission-denied & liveSync is active while emulator flag stays off", async () => {
    assert.equal(isEmulatorEnvironment(), false, "Emulator mode must be false unless VITE_USE_EMULATOR === 'true'");
    assert.equal(firebaseProjectMetadata.liveSyncEnabled, true);

    const reader = async (_orgId, col) => {
      if (col === "cutting_record_financials") {
        const err = new Error("Missing or insufficient permissions.");
        err.code = "permission-denied";
        throw err;
      }
      return collections[col] ?? [];
    };

    try {
      await fetchReadOnlyErpSnapshot({
        authorization: {
          status: "membership_verified",
          orgId: "salza_hq",
          role: "ADMIN",
          isRootOwner: true,
          reason: "Owner",
        },
        firestore: null,
        boundDatabaseId: VALID_DB,
        collectionReader: reader,
      });
      assert.fail("Expected permission-denied rejection");
    } catch (err) {
      const classified = classifyFirestoreError(err);
      assert.equal(classified.kind, "permission_denied");
      assert.equal(classified.code, "permission-denied");
      assert.match(classified.message, /organizations\/salza_hq\/cutting_record_financials/);
    }
  });

  await t.test("TEST 10: Owner (hayatmines2020@gmail.com) reads all 13 collections & all Web ERP modules on Nov 26 production backup", async () => {
    const nov26Candidates = [
      path.resolve(process.cwd(), "public/assets/aistudio/SalZaStone_Backup_20261126_082205_a50885f1.json"),
      path.resolve(process.cwd(), "../public/assets/aistudio/SalZaStone_Backup_20261126_082205_a50885f1.json"),
    ];
    const nov26Path = nov26Candidates.find((p) => fs.existsSync(p));
    assert.ok(nov26Path, "Nov 26 fresh production backup JSON must exist");
    const nov26 = JSON.parse(fs.readFileSync(nov26Path, "utf8"));

    const nov26Collections = {
      accounts: nov26.accounts.map((a) => ({ id: a.id, data: { ...a } })),
      stone_colors: nov26.stone_colors.map((c) => ({ id: `color_${c.name}`, data: { ...c } })),
      slab_widths: nov26.slab_widths.map((w) => ({ id: `width_${w.widthInches}`, data: { ...w } })),
      raw_blocks: nov26.raw_blocks.map((b) => ({
        id: b.blockNumber,
        data: {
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
        },
      })),
      raw_block_financials: nov26.raw_blocks.map((b) => ({
        id: b.blockNumber,
        data: {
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
        },
      })),
      finished_slabs: nov26.finished_slabs.map((s) => ({
        id: s.slabId,
        data: {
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
          quantityPieces: s.quantityPieces,
          notes: s.notes,
        },
      })),
      finished_slab_financials: nov26.finished_slabs.map((s) => ({
        id: s.slabId,
        data: {
          slabId: s.slabId,
          blockNumber: s.blockNumber,
          costPerSqft: s.costPerSqft,
          sellingRatePerSqft: s.sellingRatePerSqft,
          totalValuation: s.availableSqft * s.costPerSqft,
        },
      })),
      cutting_records: nov26.cutting_records.map((c) => ({
        id: c.id,
        data: {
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
        },
      })),
      cutting_record_financials: nov26.cutting_records.map((c) => ({
        id: c.id,
        data: {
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
        },
      })),
      transactions: nov26.transactions.map((tx) => ({ id: tx.id, data: { ...tx } })),
      journal_entries: nov26.journal_entries.map((je) => ({ id: je.id, data: { ...je } })),
      journal_lines: nov26.journal_lines.map((jl, idx) => ({
        id: `jl_${jl.journalEntryId}_${idx}`,
        data: { ...jl, id: `jl_${jl.journalEntryId}_${idx}`, lineIndex: idx },
      })),
      audit_logs: nov26.audit_logs.map((l, idx) => ({
        id: `log_${l.timestamp}_${idx}`,
        data: {
          id: `log_${l.timestamp}_${idx}`,
          historicalTimestampMs: l.timestamp,
          timestamp: { toMillis: () => l.timestamp },
          action: l.action,
          details: l.details,
        },
      })),
    };

    const readCols = [];
    const ownerSnap = await fetchReadOnlyErpSnapshot({
      authorization: {
        status: "membership_verified",
        orgId: "salza_hq",
        role: "ADMIN",
        isRootOwner: true,
        reason: "Active ADMIN and verified Root Owner of salza_hq.",
      },
      firestore: null,
      boundDatabaseId: VALID_DB,
      collectionReader: async (_orgId, col) => {
        readCols.push(col);
        return nov26Collections[col] ?? [];
      },
    });

    assert.equal(readCols.length, 13);
    assert.equal(ownerSnap.includesFinancials, true);
    assert.equal(ownerSnap.accounts.length, 36);
    assert.equal(ownerSnap.transactions.length, 47);
    assert.equal(ownerSnap.journalEntries.length, 45);
    assert.equal(ownerSnap.journalLines.length, 102);
    assert.equal(ownerSnap.rawBlocks.length, 10);
    assert.equal(ownerSnap.finishedSlabs.length, 40);
    assert.equal(ownerSnap.cuttingRecords.length, 3);
    assert.equal(ownerSnap.auditLogs.length, 76);

    // Verify cutting_record_financials companion merge worked cleanly
    const cutTotal = ownerSnap.cuttingRecords.reduce((s, r) => s + (r.totalCuttingCost ?? 0), 0);
    assert.ok(Math.abs(cutTotal - 783050) < 0.01, `Expected 783050 cutting cost, got ${cutTotal}`);

    // Verify all Web ERP module engines execute without errors on Nov 26 production data
    const dash = computeDashboardSummary(
      ownerSnap.accounts,
      ownerSnap.transactions,
      ownerSnap.journalLines,
      ownerSnap.rawBlocks,
      ownerSnap.finishedSlabs
    );
    const pnl = computeProfitAndLoss(
      ownerSnap.accounts,
      ownerSnap.journalLines,
      ownerSnap.rawBlocks,
      ownerSnap.finishedSlabs
    );
    const bs = computeBalanceSheet(
      ownerSnap.accounts,
      ownerSnap.journalLines,
      ownerSnap.rawBlocks,
      ownerSnap.finishedSlabs
    );
    const tb = computeTrialBalance(ownerSnap.accounts, ownerSnap.journalLines);
    const tbDebits = tb.reduce((s, r) => s + r.debit, 0);
    const tbCredits = tb.reduce((s, r) => s + r.credit, 0);
    assert.ok(Math.abs(tbDebits - tbCredits) < 0.01, "Trial balance delta must be 0.00");
    assert.ok(Math.abs(bs.totalAssets - bs.totalLiabilitiesAndEquity) < 0.01, "Balance sheet delta must be 0.00");

    const cutters = computeCutterLedgerSummaries(ownerSnap.accounts, ownerSnap.cuttingRecords, ownerSnap.journalLines);
    assert.ok(cutters.length > 0);
    const parties = computePartySummaries(ownerSnap.accounts, ownerSnap.transactions, ownerSnap.journalLines);
    assert.ok(parties.length > 0);
    const stones = computeStoneBreakdown(ownerSnap.rawBlocks, ownerSnap.finishedSlabs);
    assert.ok(stones.length > 0);
    const trends = computeMonthlyTrends(ownerSnap.accounts, ownerSnap.journalEntries, ownerSnap.journalLines, ownerSnap.transactions);
    assert.ok(trends.length > 0);
    assert.ok(Number.isFinite(dash.totalSales) && Number.isFinite(pnl.netProfit));
  });
});

