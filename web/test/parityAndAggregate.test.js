import test from "node:test";
import assert from "node:assert/strict";
import { NAMED_FIRESTORE_DATABASE_ID } from "../src/config/firebase.ts";
import {
  computeBalanceSheet,
  computeCutterLedgerSummaries,
  computeLedgerReport,
  computePartySummaries,
  computeTrialBalance,
} from "../src/services/erpAccounting.ts";
import {
  applyTransactionMutation,
  applyTransactionReversal,
} from "../src/services/erpTransactionEngine.ts";
import {
  applyAdjustSlabInventory,
  applyDispatchBlockForCutting,
  applyMultiLotCuttingCompletion,
  applyUpsertSlabWidth,
  applyUpsertStoneColor,
} from "../src/services/erpProductionEngine.ts";
import {
  enqueueWebMutation,
  getWebQueueProtectedEntityIds,
  loadWebSyncQueue,
} from "../src/services/webSyncQueue.ts";
import {
  getCashBankAccounts,
  getCustomerDropdownOptions,
  getCutterDropdownOptions,
  getSupplierDropdownOptions,
} from "../src/utils/partyOptions.ts";
import {
  loadErpModePreferences,
  loadThemePreference,
  saveSlabProductionMode,
  saveSlabSaleMode,
  saveThemePreference,
} from "../src/services/erpPreferences.ts";
import {
  buildDefaultExpandedSettingsState,
  filterSettingsCategories,
  setAllSettingsExpanded,
  SETTINGS_CATEGORIES,
} from "../src/utils/settingsCatalog.ts";
import { buildTransactionInvoiceHtml } from "../src/utils/erpPrint.ts";
import {
  collectOtherSelectedSlabIds,
  computeMultiLineSalePreview,
  getSelectableSlabsForSaleLine,
  hasUnselectedStockLot,
  validateAndBuildMultiLineSale,
} from "../src/utils/slabSaleLines.ts";

function makeBaseSnapshot() {
  return {
    orgId: "salza_hq",
    databaseId: NAMED_FIRESTORE_DATABASE_ID,
    loadedAt: Date.now(),
    includesFinancials: true,
    accounts: [
      { id: "acc_cash_muhammad", code: "1010", name: "Muhammad Cash", category: "ASSET", subCategory: "CASH", partyType: "CASH_HOLDER", isSystem: true, isActive: true, openingBalance: 1000000, version: 1, idempotencyKey: "sys_cash_m" },
      { id: "acc_cash_salman", code: "1011", name: "Salman Cash", category: "ASSET", subCategory: "CASH", partyType: "CASH_HOLDER", isSystem: true, isActive: true, openingBalance: 500000, version: 1, idempotencyKey: "sys_cash_s" },
      { id: "acc_bank_hbl", code: "1050", name: "HBL Business Bank", category: "ASSET", subCategory: "BANK", partyType: null, isSystem: true, isActive: true, openingBalance: 2000000, version: 1, idempotencyKey: "sys_bank_hbl" },
      { id: "acc_equity_muhammad", code: "3010", name: "Muhammad Capital", category: "EQUITY", subCategory: "CAPITAL", partyType: null, isSystem: true, isActive: true, openingBalance: 3500000, version: 1, idempotencyKey: "sys_eq_m" },
      { id: "acc_inv_raw_blocks", code: "1310", name: "Raw Block Inventory", category: "ASSET", subCategory: "INVENTORY", partyType: null, isSystem: true, isActive: true, openingBalance: 0, version: 1, idempotencyKey: "sys_inv_raw" },
      { id: "acc_inv_finished_slabs", code: "1320", name: "Finished Slab Inventory", category: "ASSET", subCategory: "INVENTORY", partyType: null, isSystem: true, isActive: true, openingBalance: 0, version: 1, idempotencyKey: "sys_inv_slabs" },
      { id: "acc_rev_sales", code: "4010", name: "Finished Slab Sales Revenue", category: "REVENUE", subCategory: "SALES", partyType: null, isSystem: true, isActive: true, openingBalance: 0, version: 1, idempotencyKey: "sys_rev_slabs" },
      { id: "acc_rev_raw_blocks", code: "4020", name: "Raw Block Sales Revenue", category: "REVENUE", subCategory: "SALES", partyType: null, isSystem: true, isActive: true, openingBalance: 0, version: 1, idempotencyKey: "sys_rev_raw" },
      { id: "acc_cogs_stone", code: "5010", name: "Finished Slab Cost of Goods Sold", category: "COGS", subCategory: "DIRECT_COST", partyType: null, isSystem: true, isActive: true, openingBalance: 0, version: 1, idempotencyKey: "sys_cogs_stone" },
      { id: "acc_cogs_cutting", code: "5020", name: "Cutting & Processing Cost", category: "COGS", subCategory: "CUTTING_EXPENSE", partyType: null, isSystem: true, isActive: true, openingBalance: 0, version: 1, idempotencyKey: "sys_cogs_cut" },
      { id: "acc_cogs_raw_blocks", code: "5030", name: "Raw Block Cost of Goods Sold", category: "COGS", subCategory: "DIRECT_COST", partyType: null, isSystem: true, isActive: true, openingBalance: 0, version: 1, idempotencyKey: "sys_cogs_raw" },
      { id: "acc_freight_payable", code: "2130", name: "Freight Payable", category: "LIABILITY", subCategory: "PAYABLE", partyType: null, isSystem: true, isActive: true, openingBalance: 0, version: 1, idempotencyKey: "sys_frt_pay" },
      { id: "acc_supp_existing", code: "2100", name: "Ziarat Quarry Co – Supplier Payable", category: "LIABILITY", subCategory: "PAYABLE", partyType: "SUPPLIER", isSystem: false, isActive: true, openingBalance: 0, version: 1, idempotencyKey: "acc_supp_existing" },
      { id: "acc_cust_existing", code: "1200", name: "Lahore Builders – Customer Receivable", category: "ASSET", subCategory: "RECEIVABLE", partyType: "CUSTOMER", isSystem: false, isActive: true, openingBalance: 0, version: 1, idempotencyKey: "acc_cust_existing" },
      { id: "acc_cutter_existing", code: "2120", name: "Alps Saw Mill – Cutting Payable", category: "LIABILITY", subCategory: "PAYABLE", partyType: "CUTTING_COMPANY", isSystem: false, isActive: true, openingBalance: 0, version: 1, idempotencyKey: "acc_cutter_existing" },
    ],
    transactions: [],
    journalEntries: [],
    journalLines: [],
    rawBlocks: [],
    finishedSlabs: [],
    cuttingRecords: [],
    stoneColors: [
      { id: "color_ziarat_white", name: "Ziarat White", description: "Premium white", isActive: true, hexCode: "#F4F1EA" },
    ],
    slabWidths: [
      { id: "width_60", widthInches: 60, isCustom: false, isActive: true },
    ],
    auditLogs: [],
  };
}

function assertJournalBalanced(snapshot, contextLabel) {
  const tb = computeTrialBalance(snapshot.accounts, snapshot.journalLines);
  const totD = tb.reduce((s, r) => s + r.debit, 0);
  const totC = tb.reduce((s, r) => s + r.credit, 0);
  assert.ok(Math.abs(totD - totC) < 0.01, `${contextLabel}: Trial balance imbalance D=${totD} C=${totC}`);

  const bs = computeBalanceSheet(snapshot.accounts, snapshot.journalLines, snapshot.rawBlocks, snapshot.finishedSlabs);
  assert.ok(
    Math.abs(bs.totalAssets - bs.totalLiabilitiesAndEquity) < 0.01,
    `${contextLabel}: Balance sheet imbalance A=${bs.totalAssets} L+E=${bs.totalLiabilitiesAndEquity}`
  );
}

test("SALZA STONE Web ERP — Android Parity, Production Workflows & Aggregate Sqft Suite", async (t) => {
  await t.test("PARITY 1: Role-filtered Supplier, Customer, Cutter & Cash/Bank dropdowns exclude unrelated accounts", () => {
    const snap = makeBaseSnapshot();
    const suppliers = getSupplierDropdownOptions(snap).map((o) => o.value);
    const customers = getCustomerDropdownOptions(snap).map((o) => o.value);
    const cutters = getCutterDropdownOptions(snap).map((o) => o.value);
    const cashBanks = getCashBankAccounts(snap).map((a) => a.id);

    assert.deepEqual(suppliers, ["Ziarat Quarry Co"]);
    assert.deepEqual(customers, ["Lahore Builders"]);
    assert.deepEqual(cutters, ["Alps Saw Mill"]);
    assert.equal(suppliers.includes("Freight Payable"), false);
    assert.equal(suppliers.includes("Alps Saw Mill"), false);
    assert.equal(suppliers.includes("Muhammad Cash"), false);
    assert.equal(customers.includes("Muhammad Cash"), false);
    assert.deepEqual(cashBanks.sort(), ["acc_bank_hbl", "acc_cash_muhammad", "acc_cash_salman"]);
  });

  await t.test("PARITY 2: All 14 Android voucher types + RAW_BLOCK_SALE produce balanced double-entry journals", () => {
    let snap = makeBaseSnapshot();

    // 1. PURCHASE (PENDING_RATE) then finalization without duplicate RawBlock
    snap = applyTransactionMutation(snap, {
      type: "PURCHASE",
      partyName: "Ziarat Quarry Co",
      description: "Pending rate arrival BLK-900",
      amount: 12000,
      paidAmount: 12000,
      paymentMethod: "Cash",
      cashAccountId: "acc_cash_muhammad",
      blockNumber: "BLK-900",
      weightTons: 20,
      ratePerTon: 0,
      freightAmount: 12000,
      purchaseStatus: "PENDING_RATE",
      stoneColor: "Ziarat White",
    });
    assert.equal(snap.rawBlocks.length, 1);
    assert.equal(snap.rawBlocks[0].purchaseStatus, "PENDING_RATE");

    snap = applyTransactionMutation(snap, {
      type: "PURCHASE",
      partyName: "Ziarat Quarry Co",
      description: "Finalize rate BLK-900",
      amount: 212000,
      paidAmount: 0,
      paymentMethod: "Credit",
      cashAccountId: "acc_cash_muhammad",
      blockNumber: "BLK-900",
      weightTons: 20,
      ratePerTon: 10000,
      freightAmount: 12000,
      purchaseStatus: "FINALIZED",
    });
    assert.equal(snap.rawBlocks.length, 1, "Finalizing PENDING_RATE must update existing RawBlock, not duplicate it");
    assert.equal(snap.rawBlocks[0].purchaseStatus, "FINALIZED");
    assert.equal(snap.rawBlocks[0].purchaseCost, 200000);

    // 2. PURCHASE second block for RAW_BLOCK_SALE
    snap = applyTransactionMutation(snap, {
      type: "PURCHASE",
      partyName: "Ziarat Quarry Co",
      description: "Raw block for resale BLK-RAW-2",
      amount: 110000,
      paidAmount: 10000,
      paymentMethod: "Credit",
      cashAccountId: "acc_cash_muhammad",
      blockNumber: "BLK-RAW-2",
      weightTons: 10,
      ratePerTon: 10000,
      freightAmount: 10000,
      purchaseStatus: "FINALIZED",
    });

    // 3. RAW_BLOCK_SALE
    snap = applyTransactionMutation(snap, {
      type: "RAW_BLOCK_SALE",
      partyName: "Lahore Builders",
      description: "Direct raw block sale BLK-RAW-2",
      amount: 160000,
      paidAmount: 60000,
      paymentMethod: "Credit",
      cashAccountId: "acc_cash_muhammad",
      blockNumber: "BLK-RAW-2",
      weightTons: 10,
      ratePerTon: 15000,
    });
    const soldRaw = snap.rawBlocks.find((b) => b.blockNumber === "BLK-RAW-2");
    assert.equal(soldRaw.cuttingStatus, "SOLD_RAW");
    assert.equal(soldRaw.buyerName, "Lahore Builders");
    assert.equal(soldRaw.saleAmount, 160000);

    // 4-15: Remaining Android voucher types
    const remainingVouchers = [
      { type: "CUSTOMER_PAYMENT", partyName: "Lahore Builders", description: "Receipt from Lahore Builders", amount: 50000, paidAmount: 50000, cashAccountId: "acc_bank_hbl" },
      { type: "SUPPLIER_PAYMENT", partyName: "Ziarat Quarry Co", description: "Payment to Ziarat Quarry Co", amount: 80000, paidAmount: 80000, cashAccountId: "acc_cash_muhammad" },
      { type: "CUTTING_CHARGES", partyName: "Alps Saw Mill", description: "Manual cutting charge", amount: 25000, paidAmount: 5000, cashAccountId: "acc_cash_muhammad", blockNumber: "BLK-900" },
      { type: "SUPPLIER_PAYMENT", partyName: "Alps Saw Mill", description: "Payment to cutter", amount: 15000, paidAmount: 15000, cashAccountId: "acc_cash_muhammad", notes: "Cutter settlement" },
      { type: "FREIGHT", description: "Standalone yard freight", amount: 9000, paidAmount: 9000, cashAccountId: "acc_cash_muhammad" },
      { type: "CASH_EXPENSE", description: "Diesel Fuel", amount: 7500, paidAmount: 7500, cashAccountId: "acc_cash_muhammad" },
      { type: "OTHER_EXPENSE", description: "Office Hospitality", amount: 2500, paidAmount: 2500, cashAccountId: "acc_cash_salman" },
      { type: "CASH_RECEIVED", partyName: "Scrap Buyer", description: "Scrap stone sale", amount: 14000, paidAmount: 14000, cashAccountId: "acc_cash_muhammad" },
      { type: "OTHER_INCOME", partyName: "Commission", description: "Misc commission income", amount: 6000, paidAmount: 6000, cashAccountId: "acc_bank_hbl" },
      { type: "OWNER_INVESTMENT", partyName: "Muhammad", description: "Capital top-up", amount: 300000, paidAmount: 300000, cashAccountId: "acc_cash_muhammad" },
      { type: "OWNER_WITHDRAWAL", partyName: "Salman", description: "Owner drawing", amount: 40000, paidAmount: 40000, cashAccountId: "acc_cash_salman" },
      { type: "CASH_TRANSFER", description: "Vault to HBL transfer", amount: 100000, paidAmount: 100000, cashAccountId: "acc_cash_muhammad", targetCashAccountId: "acc_bank_hbl" },
      { type: "STOCK_ADJUSTMENT", description: "Inventory shrinkage adj", amount: 5000, paidAmount: 0, blockNumber: "BLK-900" },
    ];

    for (const v of remainingVouchers) {
      snap = applyTransactionMutation(snap, v);
    }

    assertJournalBalanced(snap, "All 14 Android voucher types");
  });

  await t.test("PARITY 3: End-to-End Dimension Mode workflow (Raw Block -> Cutting Dispatch -> Multi-Lot Slabs -> Multi-Lot Sale -> Reversal)", () => {
    let snap = makeBaseSnapshot();

    // 1. Purchase block BLK-DIM (20T @ 10,000 + 20,000 freight = 220,000 landed)
    snap = applyTransactionMutation(snap, {
      type: "PURCHASE",
      partyName: "Ziarat Quarry Co",
      description: "Purchase BLK-DIM",
      amount: 220000,
      paidAmount: 20000,
      paymentMethod: "Credit",
      cashAccountId: "acc_cash_muhammad",
      blockNumber: "BLK-DIM",
      weightTons: 20,
      ratePerTon: 10000,
      freightAmount: 20000,
      purchaseStatus: "FINALIZED",
      stoneColor: "Ziarat White",
    });

    // 2. Dispatch block to Cutting (20T @ 4,000 + 5,000 blade + 3,000 labor = 88,000; paid 18,000 cash)
    const dispatchRes = applyDispatchBlockForCutting(snap, {
      blockNumber: "BLK-DIM",
      cutterName: "Alps Saw Mill",
      dispatchWeightTons: 20,
      cuttingRatePerTon: 4000,
      bladeCharges: 5000,
      laborCharges: 3000,
      paidNowAmount: 18000,
      cashAccountId: "acc_cash_muhammad",
    });
    assert.ok(dispatchRes);
    snap = dispatchRes.snapshot;
    assert.equal(dispatchRes.updatedRawBlock.cuttingStatus, "IN_CUTTING");
    assert.equal(dispatchRes.cuttingRecord.status, "DISPATCHED");
    assert.equal(dispatchRes.cuttingRecord.totalCuttingCost, 88000);
    assert.equal(dispatchRes.auditLog.action, "BLOCK_DISPATCHED");

    const cutters = computeCutterLedgerSummaries(snap.accounts, snap.cuttingRecords, snap.journalLines);
    assert.equal(cutters[0].outstandingBalance, 70000);
    assertJournalBalanced(snap, "After Dispatch to Cutting");

    // 3. Partial Multi-Lot Dimension Production: Lot A (96x60x5 = 200 sqft)
    // Total prod cost = 220,000 + 88,000 = 308,000; temporary cost/sqft = 1,540
    const partialRes = applyMultiLotCuttingCompletion(snap, {
      recordId: dispatchRes.cuttingRecord.id,
      blockNumber: "BLK-DIM",
      lots: [
        { lengthInches: 96, widthInches: 60, quantityPieces: 5, estimatedSellingRate: 2200 },
      ],
      wasteTons: 0.5,
      isPartial: true,
    });
    assert.ok(partialRes);
    snap = partialRes.snapshot;
    assert.equal(partialRes.updatedRecord.status, "PARTIAL");
    assert.equal(partialRes.updatedRawBlock.cuttingStatus, "PROCESSING");
    assert.equal(partialRes.createdSlabs.length, 1);
    assert.equal(partialRes.createdSlabs[0].totalSqft, 200);
    assert.equal(partialRes.createdSlabs[0].costPerSqft, 1540);
    assertJournalBalanced(snap, "After Partial Multi-Lot Dimension Completion");

    // 4. Final Multi-Lot Dimension Production: Lot B (72x60x4 = 120 sqft) + Lot C (48x48x4 = 64 sqft) -> total 384 sqft
    // Rebalanced cost/sqft = 308,000 / 384 = 802.0833...
    const finalRes = applyMultiLotCuttingCompletion(snap, {
      recordId: dispatchRes.cuttingRecord.id,
      blockNumber: "BLK-DIM",
      lots: [
        { lengthInches: 72, widthInches: 60, quantityPieces: 4, estimatedSellingRate: 2100 },
        { lengthInches: 48, widthInches: 48, quantityPieces: 4, estimatedSellingRate: 1900 },
      ],
      wasteTons: 1.5,
      isPartial: false,
    });
    assert.ok(finalRes);
    snap = finalRes.snapshot;
    assert.equal(finalRes.updatedRecord.status, "COMPLETED");
    assert.equal(finalRes.updatedRawBlock.cuttingStatus, "SLICED");
    assert.equal(snap.finishedSlabs.length, 3);
    assert.ok(Math.abs(finalRes.updatedRawBlock.producedSqft - 384) < 0.01);
    assert.ok(Math.abs(snap.finishedSlabs[0].costPerSqft - 308000 / 384) < 0.01);
    assertJournalBalanced(snap, "After Final Multi-Lot Dimension Completion");

    // 5. Multi-Slab Sale across Lot A (50 sqft) and Lot B (30 sqft)
    const lotA = snap.finishedSlabs.find((s) => Math.abs(s.totalSqft - 200) < 0.01);
    const lotB = snap.finishedSlabs.find((s) => Math.abs(s.totalSqft - 120) < 0.01);
    snap = applyTransactionMutation(snap, {
      type: "SALE",
      saleCategory: "SLAB_SALE",
      partyName: "Lahore Builders",
      description: "Multi-lot slab sale",
      amount: 160000,
      paidAmount: 100000,
      paymentMethod: "Credit",
      cashAccountId: "acc_bank_hbl",
      blockNumber: "BLK-DIM",
      slabId: lotA.slabId,
      squareFeet: 80,
      ratePerSqft: 2000,
      slabAllocations: [
        { slabId: lotA.slabId, sqft: 50 },
        { slabId: lotB.slabId, sqft: 30 },
      ],
    });
    const saleTxn = snap.transactions[0];
    assert.ok(saleTxn.notes.includes("[SLAB_ALLOC:"));
    assert.equal(snap.finishedSlabs.find((s) => s.slabId === lotA.slabId).availableSqft, 150);
    assert.equal(snap.finishedSlabs.find((s) => s.slabId === lotB.slabId).availableSqft, 90);
    assertJournalBalanced(snap, "After Multi-Slab Sale");

    // 6. Reverse multi-slab sale restores both slab lots cleanly
    snap = applyTransactionReversal(snap, saleTxn.id);
    assert.equal(snap.finishedSlabs.find((s) => s.slabId === lotA.slabId).availableSqft, 200);
    assert.equal(snap.finishedSlabs.find((s) => s.slabId === lotB.slabId).availableSqft, 120);
    assert.equal(snap.finishedSlabs.find((s) => s.slabId === lotA.slabId).status, "IN_STOCK");
    assertJournalBalanced(snap, "After Multi-Slab Sale Reversal");
  });

  await t.test("PARITY 4: Independent Aggregate Sqft Production & Sale Mode workflow + Stock Adjustment + Catalog Upserts", () => {
    let snap = makeBaseSnapshot();

    // Independent mode defaults (works cleanly in headless Node without window)
    const prefs = loadErpModePreferences();
    assert.equal(prefs.slabProductionMode, "DIMENSION");
    assert.equal(prefs.slabSaleMode, "DIMENSION");
    assert.equal(saveSlabProductionMode("AGGREGATE").slabProductionMode, "DIMENSION"); // no window.localStorage in Node
    assert.equal(saveSlabSaleMode("AGGREGATE").slabSaleMode, "DIMENSION");

    // 1. Purchase block BLK-AGG (15T @ 10,000 + 15,000 freight = 165,000)
    snap = applyTransactionMutation(snap, {
      type: "PURCHASE",
      partyName: "Ziarat Quarry Co",
      description: "Purchase BLK-AGG",
      amount: 165000,
      paidAmount: 165000,
      paymentMethod: "Cash",
      cashAccountId: "acc_cash_muhammad",
      blockNumber: "BLK-AGG",
      weightTons: 15,
      ratePerTon: 10000,
      freightAmount: 15000,
      purchaseStatus: "FINALIZED",
      stoneColor: "Ziarat White",
    });

    // 2. Dispatch to cutting (+ 35,000 cutting cost -> Total 200,000)
    const dispatchRes = applyDispatchBlockForCutting(snap, {
      blockNumber: "BLK-AGG",
      cutterName: "Alps Saw Mill",
      dispatchWeightTons: 15,
      cuttingRatePerTon: 2000,
      laborCharges: 5000,
      paidNowAmount: 35000,
      cashAccountId: "acc_cash_muhammad",
    });
    assert.ok(dispatchRes);
    snap = dispatchRes.snapshot;

    // 3. Aggregate Sqft Production: 25 pcs, 400 sqft total, no dimensions required
    // Cost/sqft = 200,000 / 400 = Rs. 500/sqft
    const aggProd = applyMultiLotCuttingCompletion(snap, {
      recordId: dispatchRes.cuttingRecord.id,
      blockNumber: "BLK-AGG",
      aggregateLot: {
        totalPieces: 25,
        producedSqft: 400,
        estimatedSellingRate: 1200,
      },
      wasteTons: 0.8,
      isPartial: false,
    });
    assert.ok(aggProd);
    snap = aggProd.snapshot;
    const aggSlab = aggProd.createdSlabs[0];
    assert.equal(aggSlab.lengthInches, 0);
    assert.equal(aggSlab.widthInches, 0);
    assert.equal(aggSlab.quantityPieces, 25);
    assert.equal(aggSlab.totalSqft, 400);
    assert.equal(aggSlab.costPerSqft, 500);
    assert.equal(aggSlab.totalValuation, 200000);
    assert.equal(aggProd.updatedRawBlock.cuttingStatus, "SLICED");
    assertJournalBalanced(snap, "After Aggregate Production");

    // 4. Aggregate Sqft Sale: 150 sqft @ Rs. 1,200/sqft = 180,000 (COGS = 150 * 500 = 75,000)
    snap = applyTransactionMutation(snap, {
      type: "SALE",
      saleCategory: "SLAB_SALE",
      partyName: "Lahore Builders",
      description: "Aggregate sqft sale 150 sqft",
      amount: 180000,
      paidAmount: 180000,
      paymentMethod: "Cash",
      cashAccountId: "acc_bank_hbl",
      blockNumber: "BLK-AGG",
      slabId: aggSlab.slabId,
      squareFeet: 150,
      ratePerSqft: 1200,
      slabAllocations: [{ slabId: aggSlab.slabId, sqft: 150 }],
    });
    const afterSaleSlab = snap.finishedSlabs.find((s) => s.slabId === aggSlab.slabId);
    assert.equal(afterSaleSlab.soldSqft, 150);
    assert.equal(afterSaleSlab.availableSqft, 250);
    assert.equal(afterSaleSlab.totalValuation, 125000);
    assertJournalBalanced(snap, "After Aggregate Sale");

    // 5. Stock Adjustment on finished slab: 250 -> 240 sqft (-10 sqft @ 500 = 5,000 expense)
    const adjRes = applyAdjustSlabInventory(snap, aggSlab.slabId, 240, "Edge breakage");
    assert.ok(adjRes);
    snap = adjRes.snapshot;
    assert.equal(adjRes.updatedSlab.availableSqft, 240);
    assert.equal(adjRes.updatedSlab.totalSqft, 390);
    assert.equal(adjRes.updatedSlab.totalValuation, 120000);
    assertJournalBalanced(snap, "After Slab Stock Adjustment");

    // 6. Stone Color & Slab Width catalog additions
    const colorRes = applyUpsertStoneColor(snap, "Botanica Onyx", "#8FBC8F", "Green onyx");
    snap = colorRes.snapshot;
    assert.ok(snap.stoneColors.some((c) => c.name === "Botanica Onyx"));

    const widthRes = applyUpsertSlabWidth(snap, 72, true);
    snap = widthRes.snapshot;
    assert.ok(snap.slabWidths.some((w) => w.widthInches === 72));
  });

  await t.test("PARITY 5: WebSyncQueue protects entities from DISPATCH_CUTTING, MULTI_CUTTING_COMPLETION & SLAB_ADJUSTMENT", () => {
    const store = new Map();
    const customStorage = {
      getItem: (k) => store.get(k) ?? null,
      setItem: (k, v) => store.set(k, v),
      removeItem: (k) => store.delete(k),
    };
    const orgId = "salza_hq";
    const uid = "admin_1";

    enqueueWebMutation({
      orgId,
      uid,
      operationType: "DISPATCH_CUTTING",
      targetCollection: "cutting_records",
      targetEntityId: "CR-BLK-1",
      payload: {
        kind: "DISPATCH_CUTTING",
        cuttingRecord: { id: "CR-BLK-1", blockNumber: "BLK-1" },
        updatedRawBlock: { blockNumber: "BLK-1" },
        txn: { id: "TXN-CR-1" },
        journalEntry: null,
        journalLines: [],
        createdAccounts: [],
        auditLog: { id: "AUD-1" },
      },
      storage: customStorage,
    });

    enqueueWebMutation({
      orgId,
      uid,
      operationType: "MULTI_CUTTING_COMPLETION",
      targetCollection: "cutting_records",
      targetEntityId: "CR-BLK-2",
      payload: {
        kind: "MULTI_CUTTING_COMPLETION",
        updatedRecord: { id: "CR-BLK-2", blockNumber: "BLK-2" },
        isNewRecord: false,
        updatedRawBlock: { blockNumber: "BLK-2" },
        createdSlabs: [{ slabId: "SLAB-NEW-1" }],
        updatedExistingSlabs: [{ slabId: "SLAB-OLD-1" }],
        journalEntry: null,
        journalLines: [],
        auditLog: { id: "AUD-2" },
      },
      storage: customStorage,
    });

    enqueueWebMutation({
      orgId,
      uid,
      operationType: "SLAB_ADJUSTMENT",
      targetCollection: "finished_slabs",
      targetEntityId: "SLAB-ADJ-1",
      payload: {
        kind: "SLAB_ADJUSTMENT",
        updatedSlab: { slabId: "SLAB-ADJ-1" },
        txn: { id: "TXN-ADJ-1" },
        journalEntry: null,
        journalLines: [],
        createdAccounts: [],
        auditLog: { id: "AUD-3" },
      },
      storage: customStorage,
    });

    assert.equal(loadWebSyncQueue(orgId, uid, customStorage).length, 3);
    const protectedSets = getWebQueueProtectedEntityIds(orgId, uid, customStorage);
    assert.equal(protectedSets.cuttingRecords.has("CR-BLK-1"), true);
    assert.equal(protectedSets.cuttingRecords.has("CR-BLK-2"), true);
    assert.equal(protectedSets.rawBlocks.has("BLK-1"), true);
    assert.equal(protectedSets.rawBlocks.has("BLK-2"), true);
    assert.equal(protectedSets.finishedSlabs.has("SLAB-NEW-1"), true);
    assert.equal(protectedSets.finishedSlabs.has("SLAB-OLD-1"), true);
    assert.equal(protectedSets.finishedSlabs.has("SLAB-ADJ-1"), true);
    assert.equal(protectedSets.transactions.has("TXN-CR-1"), true);
    assert.equal(protectedSets.transactions.has("TXN-ADJ-1"), true);
  });

  await t.test("PARITY 6: Print Sale Invoice HTML contains updated Taxila header info, non-overlapping QTY/WEIGHT column, and footer", () => {
    const html = buildTransactionInvoiceHtml({
      id: "TXN-PRINT-1",
      date: 1733700000000,
      dateString: "2026-12-09",
      type: "SALE",
      partyName: "Lahore Builders",
      description: "Aggregate Sqft Sale",
      amount: 180000,
      paymentMethod: "Cash",
      cashAccountId: "acc_bank_hbl",
      targetCashAccountId: null,
      stoneColor: "Ziarat White",
      blockNumber: "BLK-AGG",
      slabId: "BLK-AGG-001",
      vehicleNumber: null,
      weightTons: null,
      ratePerTon: null,
      squareFeet: 150,
      ratePerSqft: 1200,
      freightAmount: null,
      paidAmount: 180000,
      notes: "Dispatched morning [SLAB_ALLOC:BLK-AGG-001:150.0000]",
      createdAt: 1733700000000,
      isReversed: false,
      reversalOfTxnId: null,
      invoiceNumber: "INV-PRINT-1",
      saleCategory: "SLAB_SALE",
      parentInvoiceId: null,
      paymentStatus: "PAID",
      purchaseStatus: "FINALIZED",
      version: 1,
      idempotencyKey: "k_print",
    });

    assert.ok(html.includes("Plot 54-B Industrial Estate • Bhter Mor Taxila Wah Cantt | Phone: +92 300 4002117 | +92 310 8497786"));
    assert.ok(html.includes("Email: muhammadzafarb55@gmail.com | NTN/STRN:"));
    assert.ok(html.includes("QTY / WEIGHT"));
    assert.ok(html.includes("150.0 Sqft"));
    assert.ok(html.includes("Customer's Signature"));
    assert.ok(html.includes("For SalZa Stone (Authorized Signatory)"));
    assert.equal(html.includes("[SLAB_ALLOC:"), false);
  });

  await t.test("PARITY 7: Single-line and + Add Line multi-line finished stock sales validate, deduct stock, post COGS & customer ledger", () => {
    let snap = makeBaseSnapshot();

    // Seed two distinct finished stock lots via production workflow
    snap = applyTransactionMutation(snap, {
      type: "PURCHASE",
      partyName: "Ziarat Quarry Co",
      description: "Purchase BLK-ML-1",
      amount: 100000,
      paidAmount: 100000,
      paymentMethod: "Cash",
      cashAccountId: "acc_cash_muhammad",
      blockNumber: "BLK-ML-1",
      weightTons: 10,
      ratePerTon: 10000,
      freightAmount: 0,
      purchaseStatus: "FINALIZED",
      stoneColor: "Ziarat White",
    });
    const d1 = applyDispatchBlockForCutting(snap, {
      blockNumber: "BLK-ML-1",
      cutterName: "Alps Saw Mill",
      dispatchWeightTons: 10,
      cuttingRatePerTon: 2000,
      paidNowAmount: 20000,
      cashAccountId: "acc_cash_muhammad",
    });
    assert.ok(d1);
    snap = d1.snapshot;
    // Production Cost = 120,000 across 200 sqft => costPerSqft = 600
    const p1 = applyMultiLotCuttingCompletion(snap, {
      recordId: d1.cuttingRecord.id,
      blockNumber: "BLK-ML-1",
      aggregateLot: { totalPieces: 10, producedSqft: 200, estimatedSellingRate: 1200 },
      isPartial: false,
    });
    assert.ok(p1);
    snap = p1.snapshot;

    snap = applyTransactionMutation(snap, {
      type: "PURCHASE",
      partyName: "Ziarat Quarry Co",
      description: "Purchase BLK-ML-2",
      amount: 90000,
      paidAmount: 90000,
      paymentMethod: "Cash",
      cashAccountId: "acc_cash_muhammad",
      blockNumber: "BLK-ML-2",
      weightTons: 10,
      ratePerTon: 9000,
      freightAmount: 0,
      purchaseStatus: "FINALIZED",
      stoneColor: "Black Gold",
    });
    const d2 = applyDispatchBlockForCutting(snap, {
      blockNumber: "BLK-ML-2",
      cutterName: "Alps Saw Mill",
      dispatchWeightTons: 10,
      cuttingRatePerTon: 1000,
      paidNowAmount: 10000,
      cashAccountId: "acc_cash_muhammad",
    });
    assert.ok(d2);
    snap = d2.snapshot;
    // Production Cost = 100,000 across 125 sqft => costPerSqft = 800
    const p2 = applyMultiLotCuttingCompletion(snap, {
      recordId: d2.cuttingRecord.id,
      blockNumber: "BLK-ML-2",
      aggregateLot: { totalPieces: 8, producedSqft: 125, estimatedSellingRate: 1500 },
      isPartial: false,
    });
    assert.ok(p2);
    snap = p2.snapshot;

    const lot1 = snap.finishedSlabs.find((s) => s.blockNumber === "BLK-ML-1");
    const lot2 = snap.finishedSlabs.find((s) => s.blockNumber === "BLK-ML-2");
    assert.ok(lot1 && lot2);

    // 1. Single-line sale (no extra lines) preserves exact single-stock behavior
    const singleValidation = validateAndBuildMultiLineSale({
      primarySlabId: lot1.slabId,
      primarySqft: "40",
      primaryRate: "1200",
      extraLines: [],
      inStockSlabs: snap.finishedSlabs,
    });
    assert.equal(singleValidation.ok, true);
    if (!singleValidation.ok) return;
    assert.equal(singleValidation.totalSqft, 40);
    assert.equal(singleValidation.totalAmount, 48000);
    assert.equal(singleValidation.totalCogs, 24000);
    assert.equal(singleValidation.allocations.length, 1);

    snap = applyTransactionMutation(snap, {
      type: "SALE",
      saleCategory: "SLAB_SALE",
      partyName: "Lahore Builders",
      description: `Slab Sale (${lot1.slabId})`,
      amount: singleValidation.totalAmount,
      paidAmount: 48000,
      paymentMethod: "Cash",
      cashAccountId: "acc_bank_hbl",
      stoneColor: lot1.stoneColor,
      blockNumber: lot1.blockNumber,
      slabId: lot1.slabId,
      slabAllocations: singleValidation.allocations,
      squareFeet: singleValidation.totalSqft,
      ratePerSqft: singleValidation.weightedRatePerSqft,
    });
    assert.equal(snap.finishedSlabs.find((s) => s.slabId === lot1.slabId)?.availableSqft, 160);
    assertJournalBalanced(snap, "Single-Line Slab Sale");

    // 2. Duplicate & excessive stock guards on multi-line helpers
    const duplicateCheck = validateAndBuildMultiLineSale({
      primarySlabId: lot1.slabId,
      primarySqft: "20",
      primaryRate: "1200",
      extraLines: [{ id: "extra_1", slabId: lot1.slabId, sqft: "10", rate: "1200" }],
      inStockSlabs: snap.finishedSlabs,
    });
    assert.equal(duplicateCheck.ok, false);
    if (!duplicateCheck.ok) {
      assert.ok(duplicateCheck.error.includes("Duplicate stock lot"));
    }

    const excessiveCheck = validateAndBuildMultiLineSale({
      primarySlabId: lot1.slabId,
      primarySqft: "20",
      primaryRate: "1200",
      extraLines: [{ id: "extra_1", slabId: lot2.slabId, sqft: "200", rate: "1500" }],
      inStockSlabs: snap.finishedSlabs,
    });
    assert.equal(excessiveCheck.ok, false);
    if (!excessiveCheck.ok) {
      assert.ok(excessiveCheck.error.includes("exceeds available stock"));
    }

    // Selector exclusion prevents choosing already-selected lots or adding past stock count
    const extraLine = [{ id: "extra_1", slabId: lot2.slabId, sqft: "25", rate: "1500" }];
    const selectableForLine2 = getSelectableSlabsForSaleLine(
      snap.finishedSlabs,
      lot2.slabId,
      collectOtherSelectedSlabIds(lot1.slabId, extraLine, "extra_1")
    );
    assert.deepEqual(selectableForLine2.map((s) => s.slabId), [lot2.slabId]);
    assert.equal(hasUnselectedStockLot(snap.finishedSlabs, lot1.slabId, extraLine), false);

    // 3. Multi-line sale (+ Add Line): Lot 1 (60 sqft @ 1,250 = 75,000) + Lot 2 (25 sqft @ 1,500 = 37,500)
    // Grand Total = 112,500 (85 sqft); Partial payment 50,000 cash + 62,500 customer receivable
    const multiPreview = computeMultiLineSalePreview({
      primarySlabId: lot1.slabId,
      primarySqft: "60",
      primaryRate: "1250",
      extraLines: extraLine,
      inStockSlabs: snap.finishedSlabs,
    });
    assert.equal(multiPreview.line1.amount, 75000);
    assert.equal(multiPreview.extraLines[0]?.amount, 37500);
    assert.equal(multiPreview.totalSqft, 85);
    assert.equal(multiPreview.totalAmount, 112500);
    assert.equal(multiPreview.totalCogs, 60 * 600 + 25 * 800); // 36,000 + 20,000 = 56,000

    const multiValidation = validateAndBuildMultiLineSale({
      primarySlabId: lot1.slabId,
      primarySqft: "60",
      primaryRate: "1250",
      extraLines: extraLine,
      inStockSlabs: snap.finishedSlabs,
    });
    assert.equal(multiValidation.ok, true);
    if (!multiValidation.ok) return;

    snap = applyTransactionMutation(snap, {
      type: "SALE",
      saleCategory: "SLAB_SALE",
      partyName: "Lahore Builders",
      description: `Aggregate Slab Sale (2 lots · 85.0 sqft)`,
      amount: multiValidation.totalAmount,
      paidAmount: 50000,
      paymentMethod: "Cash",
      cashAccountId: "acc_bank_hbl",
      stoneColor: lot1.stoneColor,
      blockNumber: lot1.blockNumber,
      slabId: lot1.slabId,
      slabAllocations: multiValidation.allocations,
      squareFeet: multiValidation.totalSqft,
      ratePerSqft: multiValidation.weightedRatePerSqft,
    });

    const multiTxn = snap.transactions[0];
    assert.ok(multiTxn.notes?.includes(lot1.slabId) && multiTxn.notes?.includes(lot2.slabId));
    assert.equal(snap.finishedSlabs.find((s) => s.slabId === lot1.slabId)?.availableSqft, 100);
    assert.equal(snap.finishedSlabs.find((s) => s.slabId === lot2.slabId)?.availableSqft, 100);
    assert.equal(snap.finishedSlabs.find((s) => s.slabId === lot1.slabId)?.soldSqft, 100);
    assert.equal(snap.finishedSlabs.find((s) => s.slabId === lot2.slabId)?.soldSqft, 25);

    // Customer Receivable & Ledger reflects the unpaid Rs. 62,500
    const custSummary = computePartySummaries(snap.accounts, snap.transactions, snap.journalLines)
      .find((p) => p.partyName === "Lahore Builders");
    assert.ok(custSummary);
    assert.equal(custSummary.netBalance, 62500);
    const custLedger = computeLedgerReport(
      custSummary.accountId,
      snap.accounts,
      snap.journalEntries,
      snap.journalLines
    );
    assert.equal(custLedger.closingBalance, 62500);
    assertJournalBalanced(snap, "Multi-Line Slab Sale");

    // Reversal restores BOTH stock lots and clears customer receivable balance back to 0
    snap = applyTransactionReversal(snap, multiTxn.id);
    assert.equal(snap.finishedSlabs.find((s) => s.slabId === lot1.slabId)?.availableSqft, 160);
    assert.equal(snap.finishedSlabs.find((s) => s.slabId === lot2.slabId)?.availableSqft, 125);
    assert.equal(snap.finishedSlabs.find((s) => s.slabId === lot2.slabId)?.status, "IN_STOCK");
    const custAfterRev = computeLedgerReport(
      custSummary.accountId,
      snap.accounts,
      snap.journalEntries,
      snap.journalLines
    );
    assert.equal(custAfterRev.closingBalance, 0);
    assertJournalBalanced(snap, "Multi-Line Slab Sale Reversal");
  });

  await t.test("PARITY 8: Settings categories, search filter, expand/collapse state & persistent theme preference", () => {
    // 1. All 5 required categories are defined with sensible default open states
    assert.deepEqual(
      SETTINGS_CATEGORIES.map((c) => c.id),
      ["workflows", "appearance", "account_sync", "migration", "diagnostics"]
    );
    const defaults = buildDefaultExpandedSettingsState();
    assert.equal(defaults.workflows, true);
    assert.equal(defaults.appearance, true);
    assert.equal(defaults.account_sync, false);
    assert.equal(defaults.migration, false);
    assert.equal(defaults.diagnostics, false);

    // 2. Expand All / Collapse All
    const expandedAll = setAllSettingsExpanded(true);
    const collapsedAll = setAllSettingsExpanded(false);
    assert.equal(Object.values(expandedAll).every(Boolean), true);
    assert.equal(Object.values(collapsedAll).every((v) => v === false), true);

    // 3. Search filtering across titles, keywords & extra diagnostic metadata
    assert.equal(filterSettingsCategories("").length, 5);
    assert.deepEqual(
      filterSettingsCategories("aggregate").map((c) => c.id),
      ["workflows"]
    );
    assert.deepEqual(
      filterSettingsCategories("light theme").map((c) => c.id),
      ["appearance"]
    );
    assert.deepEqual(
      filterSettingsCategories("retry pending").map((c) => c.id),
      ["account_sync"]
    );
    assert.deepEqual(
      filterSettingsCategories("sha256").map((c) => c.id),
      ["migration"]
    );
    assert.deepEqual(
      filterSettingsCategories("vite_firebase_api_key").map((c) => c.id),
      ["diagnostics"]
    );
    assert.deepEqual(
      filterSettingsCategories("custom_db_hit", { diagnostics: "custom_db_hit" }).map((c) => c.id),
      ["diagnostics"]
    );
    assert.equal(filterSettingsCategories("nonexistent_xyz_setting").length, 0);

    // 4. Persistent theme & workflow mode preferences in browser localStorage
    const store = new Map();
    const prevWindow = globalThis.window;
    const prevCustomEvent = globalThis.CustomEvent;
    try {
      globalThis.CustomEvent = class MockCustomEvent {
        constructor(type) {
          this.type = type;
        }
      };
      globalThis.window = {
        localStorage: {
          getItem: (k) => (store.has(k) ? store.get(k) : null),
          setItem: (k, v) => {
            store.set(k, String(v));
          },
        },
        dispatchEvent: () => true,
        addEventListener: () => {},
        removeEventListener: () => {},
      };

      assert.equal(loadThemePreference(), "dark");
      assert.equal(saveThemePreference("light"), "light");
      assert.equal(loadThemePreference(), "light");
      assert.equal(saveThemePreference("dark"), "dark");
      assert.equal(loadThemePreference(), "dark");

      assert.equal(saveSlabProductionMode("AGGREGATE").slabProductionMode, "AGGREGATE");
      assert.equal(saveSlabSaleMode("AGGREGATE").slabSaleMode, "AGGREGATE");
      assert.deepEqual(loadErpModePreferences(), {
        slabProductionMode: "AGGREGATE",
        slabSaleMode: "AGGREGATE",
      });
    } finally {
      if (prevWindow === undefined) {
        delete globalThis.window;
      } else {
        globalThis.window = prevWindow;
      }
      if (prevCustomEvent === undefined) {
        delete globalThis.CustomEvent;
      } else {
        globalThis.CustomEvent = prevCustomEvent;
      }
    }
  });
});
