import type {
  ErpAccount,
  ErpAuditLog,
  ErpCuttingRecord,
  ErpFinishedSlab,
  ErpJournalEntry,
  ErpJournalLine,
  ErpRawBlock,
  ErpReadSnapshot,
  ErpSlabWidth,
  ErpStoneColor,
  ErpTransaction,
  ProducedSlabEntryInput,
} from "../types/erp";

export interface DispatchCuttingInput {
  readonly blockNumber: string;
  readonly cutterName: string;
  readonly dispatchDateString?: string | undefined;
  readonly dispatchWeightTons: number;
  readonly cuttingRatePerTon: number;
  readonly bladeCharges?: number | undefined;
  readonly laborCharges?: number | undefined;
  readonly loadingUnloadingCharges?: number | undefined;
  readonly transportCharges?: number | undefined;
  readonly paidNowAmount?: number | undefined;
  readonly cashAccountId?: string | undefined;
  readonly notes?: string | undefined;
}

export interface DispatchCuttingResult {
  readonly snapshot: ErpReadSnapshot;
  readonly cuttingRecord: ErpCuttingRecord;
  readonly updatedRawBlock: ErpRawBlock;
  readonly txn: ErpTransaction;
  readonly journalEntry: ErpJournalEntry;
  readonly journalLines: readonly ErpJournalLine[];
  readonly createdAccounts: readonly ErpAccount[];
  readonly auditLog: ErpAuditLog;
}

export interface MultiLotProductionInput {
  readonly recordId?: string | undefined;
  readonly blockNumber: string;
  readonly completionDateString?: string | undefined;
  readonly lots?: readonly ProducedSlabEntryInput[] | undefined;
  readonly aggregateLot?:
    | {
        readonly totalPieces: number;
        readonly producedSqft: number;
        readonly estimatedSellingRate?: number | undefined;
        readonly notes?: string | undefined;
      }
    | undefined;
  readonly wasteTons: number;
  readonly wasteSqft?: number | undefined;
  readonly isPartial?: boolean | undefined;
  readonly notes?: string | undefined;
}

export interface MultiLotProductionResult {
  readonly snapshot: ErpReadSnapshot;
  readonly updatedRecord: ErpCuttingRecord;
  readonly isNewRecord: boolean;
  readonly updatedRawBlock: ErpRawBlock;
  readonly createdSlabs: readonly ErpFinishedSlab[];
  readonly updatedExistingSlabs: readonly ErpFinishedSlab[];
  readonly journalEntry: ErpJournalEntry | null;
  readonly journalLines: readonly ErpJournalLine[];
  readonly auditLog: ErpAuditLog;
}

export interface SlabAdjustmentResult {
  readonly snapshot: ErpReadSnapshot;
  readonly updatedSlab: ErpFinishedSlab;
  readonly txn: ErpTransaction | null;
  readonly journalEntry: ErpJournalEntry | null;
  readonly journalLines: readonly ErpJournalLine[];
  readonly createdAccounts: readonly ErpAccount[];
  readonly auditLog: ErpAuditLog;
}

function ensureSystemAccountInList(accounts: ErpAccount[], candidate: ErpAccount): ErpAccount {
  const existing = accounts.find((a) => a.id === candidate.id);
  if (existing) return existing;
  accounts.push(candidate);
  return candidate;
}

function resolveCutterAccountInList(accounts: ErpAccount[], cutterName: string): ErpAccount {
  const clean = cutterName.trim() || "Cutting Company";
  const lower = clean.toLowerCase();
  const existing = accounts.find(
    (a) =>
      (a.partyType === "CUTTING_COMPANY" || a.id.startsWith("acc_cutter_")) &&
      a.name.toLowerCase().includes(lower)
  );
  if (existing) return existing;
  const sanitized = lower.replace(/[^a-z0-9]/g, "_");
  const acc: ErpAccount = {
    id: `acc_cutter_${sanitized}`,
    code: "2120",
    name: `${clean} – Cutting Payable`,
    category: "LIABILITY",
    subCategory: "PAYABLE",
    partyType: "CUTTING_COMPANY",
    isSystem: false,
    isActive: true,
    openingBalance: 0,
    version: 1,
    idempotencyKey: `web_acc_cutter_${sanitized}`,
  };
  accounts.push(acc);
  return acc;
}

function hasLinkedFreightExpense(snapshot: ErpReadSnapshot, blockNumber: string): boolean {
  const norm = blockNumber.trim().toUpperCase();
  return snapshot.transactions.some(
    (t) =>
      !t.isReversed &&
      !t.reversalOfTxnId &&
      !t.id.startsWith("REV-") &&
      (t.blockNumber ?? "").trim().toUpperCase() === norm &&
      (t.id === `TXN-FRT-${norm}` || (t.type === "FREIGHT" && Boolean(t.parentInvoiceId)))
  );
}

export function applyDispatchBlockForCutting(
  snapshot: ErpReadSnapshot,
  input: DispatchCuttingInput
): DispatchCuttingResult | null {
  const trimmedBlock = input.blockNumber.trim();
  const normBlock = trimmedBlock.toUpperCase();
  const block = snapshot.rawBlocks.find(
    (b) => b.blockNumber.trim().toUpperCase() === normBlock
  );
  if (!block) return null;
  const normStatus = block.cuttingStatus.trim().toUpperCase();
  if (
    normStatus === "SLICED" ||
    normStatus === "SOLD_RAW" ||
    normStatus === "REVERSED" ||
    block.purchaseStatus.trim().toUpperCase() === "REVERSED"
  ) {
    return null;
  }

  const now = Date.now();
  const dateStr = input.dispatchDateString?.trim() || new Date(now).toISOString().split("T")[0]!;
  const cutterName = input.cutterName.trim() || "Cutting Company";
  const weight = input.dispatchWeightTons > 0 ? input.dispatchWeightTons : block.weightTons;
  const rate = Math.max(0, input.cuttingRatePerTon || 0);
  const blade = Math.max(0, input.bladeCharges ?? 0);
  const labor = Math.max(0, input.laborCharges ?? 0);
  const loading = Math.max(0, input.loadingUnloadingCharges ?? 0);
  const transport = Math.max(0, input.transportCharges ?? 0);

  const cutterCharges = weight * rate;
  const addtl = blade + labor + loading + transport;
  const totalCuttingCost = cutterCharges + addtl;
  const paidNow = Math.min(totalCuttingCost, Math.max(0, input.paidNowAmount ?? 0));

  const rand = Math.random().toString(36).substring(2, 6).toUpperCase();
  const recordId = `CR-${normBlock}-${String(now).slice(-4)}-${rand}`;
  const txnId = `TXN-${recordId}`;
  const jeId = `JE-${txnId}`;

  const nextAccounts: ErpAccount[] = [...snapshot.accounts];
  const beforeAccountIds = new Set(nextAccounts.map((a) => a.id));

  const cutterAcc = resolveCutterAccountInList(nextAccounts, cutterName);
  const cuttingCogAcc = ensureSystemAccountInList(nextAccounts, {
    id: "acc_cogs_cutting",
    code: "5020",
    name: "Cutting & Processing Cost",
    category: "COGS",
    subCategory: "CUTTING_EXPENSE",
    partyType: null,
    isSystem: true,
    isActive: true,
    openingBalance: 0,
    version: 1,
    idempotencyKey: "sys_acc_cogs_cutting",
  });

  const cashAccId = input.cashAccountId?.trim() || "acc_cash_muhammad";
  const cashAcc = nextAccounts.find((a) => a.id === cashAccId);
  const cashAccName = cashAcc?.name ?? "Muhammad Cash";

  const createdAccounts = nextAccounts.filter((a) => !beforeAccountIds.has(a.id));

  const cuttingRecord: ErpCuttingRecord = {
    id: recordId,
    blockNumber: block.blockNumber,
    cuttingDate: now,
    cuttingDateString: dateStr,
    cutterName,
    producedSqft: 0,
    wasteTons: 0,
    status: "DISPATCHED",
    notes: input.notes?.trim() ?? "",
    dispatchWeightTons: weight,
    completionDateString: null,
    wastageSqft: 0,
    cutterCharges,
    cuttingRatePerTon: rate,
    bladeCharges: blade,
    laborCharges: labor,
    loadingUnloadingCharges: loading,
    transportCharges: transport,
    totalCuttingCost,
    paidAmount: paidNow,
  };

  const updatedRawBlock: ErpRawBlock = {
    ...block,
    cuttingStatus: "IN_CUTTING",
    cuttingCompany: cutterName,
    cuttingCost: (block.cuttingCost ?? 0) + totalCuttingCost,
    additionalCuttingCharges: (block.additionalCuttingCharges ?? 0) + addtl,
  };

  const paymentStatus =
    totalCuttingCost <= 0
      ? "PAID"
      : paidNow >= totalCuttingCost - 0.01
        ? "PAID"
        : paidNow > 0.01
          ? "PARTIALLY_PAID"
          : "UNPAID";

  const txn: ErpTransaction = {
    id: txnId,
    date: now,
    dateString: dateStr,
    type: "CUTTING_CHARGES",
    partyName: cutterName,
    description: `Cutting dispatched for block #${block.blockNumber} (${weight.toFixed(2)} t @ Rs. ${rate}/t + addtl Rs. ${addtl})`,
    amount: totalCuttingCost,
    paymentMethod: paidNow > 0 ? "Cash" : "Credit",
    cashAccountId: cashAccId,
    targetCashAccountId: null,
    stoneColor: block.stoneColor,
    blockNumber: block.blockNumber,
    slabId: null,
    vehicleNumber: block.vehicleNumber,
    weightTons: weight,
    ratePerTon: rate,
    squareFeet: null,
    ratePerSqft: null,
    freightAmount: null,
    paidAmount: paidNow,
    notes: input.notes?.trim() ?? null,
    createdAt: now,
    isReversed: false,
    reversalOfTxnId: null,
    invoiceNumber: txnId,
    saleCategory: null,
    parentInvoiceId: null,
    paymentStatus,
    purchaseStatus: "FINALIZED",
    version: 1,
    idempotencyKey: `web_idemp_${txnId}`,
  };

  const journalEntry: ErpJournalEntry = {
    id: jeId,
    transactionId: txnId,
    date: now,
    reference: txnId,
    description: txn.description,
    version: 1,
    idempotencyKey: `web_je_${txnId}`,
  };

  const journalLines: ErpJournalLine[] = [];
  if (totalCuttingCost > 0.001) {
    journalLines.push(
      {
        id: `jl_${txnId}_1`,
        journalEntryId: jeId,
        accountId: cuttingCogAcc.id,
        accountName: cuttingCogAcc.name,
        debit: totalCuttingCost,
        credit: 0,
        description: `Cutting charges for block ${block.blockNumber} at ${cutterName}`,
        lineIndex: 0,
      },
      {
        id: `jl_${txnId}_2`,
        journalEntryId: jeId,
        accountId: cutterAcc.id,
        accountName: cutterAcc.name,
        debit: 0,
        credit: totalCuttingCost,
        description: `Cutting bill for block ${block.blockNumber} at ${cutterName}`,
        lineIndex: 1,
      }
    );
  }
  if (paidNow > 0.001) {
    journalLines.push(
      {
        id: `jl_${txnId}_${journalLines.length + 1}`,
        journalEntryId: jeId,
        accountId: cutterAcc.id,
        accountName: cutterAcc.name,
        debit: paidNow,
        credit: 0,
        description: `Payment made for cutting to ${cutterName}`,
        lineIndex: journalLines.length,
      },
      {
        id: `jl_${txnId}_${journalLines.length + 2}`,
        journalEntryId: jeId,
        accountId: cashAccId,
        accountName: cashAccName,
        debit: 0,
        credit: paidNow,
        description: `Cash payment for cutting block ${block.blockNumber} to ${cutterName}`,
        lineIndex: journalLines.length + 1,
      }
    );
  }

  const auditLog: ErpAuditLog = {
    id: `AUD-DISP-${normBlock}-${now}`,
    timestamp: now,
    action: "BLOCK_DISPATCHED",
    details: `Dispatched Block #${block.blockNumber} (${weight.toFixed(2)} t) to ${cutterName} · Cost Rs. ${totalCuttingCost.toLocaleString("en-US")}`,
  };

  const nextSnapshot: ErpReadSnapshot = {
    ...snapshot,
    loadedAt: now,
    accounts: nextAccounts,
    cuttingRecords: [cuttingRecord, ...snapshot.cuttingRecords],
    rawBlocks: snapshot.rawBlocks.map((b) =>
      b.blockNumber.trim().toUpperCase() === normBlock ? updatedRawBlock : b
    ),
    transactions: [txn, ...snapshot.transactions],
    journalEntries: journalLines.length > 0 ? [journalEntry, ...snapshot.journalEntries] : snapshot.journalEntries,
    journalLines: [...snapshot.journalLines, ...journalLines],
    auditLogs: [auditLog, ...snapshot.auditLogs],
  };

  return {
    snapshot: nextSnapshot,
    cuttingRecord,
    updatedRawBlock,
    txn,
    journalEntry,
    journalLines,
    createdAccounts,
    auditLog,
  };
}

export function applyMultiLotCuttingCompletion(
  snapshot: ErpReadSnapshot,
  input: MultiLotProductionInput
): MultiLotProductionResult | null {
  const normBlock = input.blockNumber.trim().toUpperCase();
  const block = snapshot.rawBlocks.find((b) => b.blockNumber.trim().toUpperCase() === normBlock);
  if (!block) return null;

  const isPartial = Boolean(input.isPartial);
  const now = Date.now();
  const completionDateStr =
    input.completionDateString?.trim() || new Date(now).toISOString().split("T")[0]!;
  const isAggregate = Boolean(input.aggregateLot);

  const existingRecord =
    (input.recordId
      ? snapshot.cuttingRecords.find((cr) => cr.id === input.recordId)
      : undefined) ??
    snapshot.cuttingRecords.find(
      (cr) =>
        cr.blockNumber.trim().toUpperCase() === normBlock &&
        cr.status.toUpperCase() !== "REVERSED"
    );

  const existingSlabs = snapshot.finishedSlabs.filter(
    (s) => s.blockNumber.trim().toUpperCase() === normBlock && s.status.toUpperCase() !== "REVERSED"
  );

  let batchSqft = 0;
  const lotEntries: Array<{
    slabId: string;
    sqft: number;
    lengthInches: number;
    widthInches: number;
    quantityPieces: number;
    estimatedSellingRate: number;
    notes: string;
  }> = [];

  if (input.aggregateLot) {
    const pieces = Math.max(1, Math.floor(input.aggregateLot.totalPieces));
    const sqft = Math.max(0, input.aggregateLot.producedSqft);
    if (sqft <= 0.001) return null;
    batchSqft = sqft;
    const suffix = Math.random().toString(36).substring(2, 6).toUpperCase();
    lotEntries.push({
      slabId: `${block.blockNumber}-AGG-${String(existingSlabs.length + 1).padStart(3, "0")}-${suffix}`,
      sqft,
      lengthInches: 0,
      widthInches: 0,
      quantityPieces: pieces,
      estimatedSellingRate: input.aggregateLot.estimatedSellingRate ?? 0,
      notes:
        input.aggregateLot.notes?.trim() ||
        input.notes?.trim() ||
        `Aggregate Sqft Lot: ${pieces} pcs, ${sqft.toFixed(1)} sqft`,
    });
  } else {
    const rawLots = input.lots ?? [];
    rawLots.forEach((lot, idx) => {
      const len = Math.max(0, Number(lot.lengthInches) || 0);
      const wid = Math.max(0, Number(lot.widthInches) || 0);
      const pcs = Math.max(1, Math.floor(Number(lot.quantityPieces) || 0));
      const sqft = ((len * wid) / 144) * pcs;
      if (sqft > 0.001) {
        batchSqft += sqft;
        const suffix = Math.random().toString(36).substring(2, 5).toUpperCase();
        lotEntries.push({
          slabId:
            lot.slabId?.trim() ||
            `${block.blockNumber}-${existingSlabs.length + idx + 1}-${suffix}`,
          sqft,
          lengthInches: len,
          widthInches: wid,
          quantityPieces: pcs,
          estimatedSellingRate: lot.estimatedSellingRate ?? 0,
          notes:
            lot.notes?.trim() ||
            input.notes?.trim() ||
            `Sliced from Block #${block.blockNumber} (${len}" × ${wid}" × ${pcs} pcs)`,
        });
      }
    });
  }

  if (lotEntries.length === 0 || batchSqft <= 0.001) return null;

  const hasExpensedFreight = hasLinkedFreightExpense(snapshot, block.blockNumber);
  const purchaseCost = block.purchaseCost ?? 0;
  const landedCost = block.totalLandedCost ?? purchaseCost + (block.freightCost ?? 0);
  const totalCuttingCost = block.cuttingCost ?? 0;
  const totalProductionCost = landedCost + totalCuttingCost;
  const capitalizedLandedCost = hasExpensedFreight ? purchaseCost : landedCost;
  const capitalizedProdCost = capitalizedLandedCost + totalCuttingCost;

  const cumulativeProducedSqft =
    existingSlabs.reduce((s, sl) => s + sl.totalSqft, 0) + batchSqft;
  const previouslyCapitalized = existingSlabs.reduce(
    (s, sl) => s + sl.totalSqft * (sl.costPerSqft ?? 0),
    0
  );
  const calculatedCostPerSqft =
    cumulativeProducedSqft > 0 ? capitalizedProdCost / cumulativeProducedSqft : 0;

  let cogsCostDelta = 0;
  const updatedExistingSlabs: ErpFinishedSlab[] = [];
  for (const oldSlab of existingSlabs) {
    const oldRate = oldSlab.costPerSqft ?? 0;
    if (oldSlab.soldSqft > 0.001) {
      cogsCostDelta += oldSlab.soldSqft * (calculatedCostPerSqft - oldRate);
    }
    updatedExistingSlabs.push({
      ...oldSlab,
      costPerSqft: calculatedCostPerSqft,
      totalValuation: oldSlab.availableSqft * calculatedCostPerSqft,
    });
  }

  const createdSlabs: ErpFinishedSlab[] = lotEntries.map((lot) => ({
    slabId: lot.slabId,
    blockNumber: block.blockNumber,
    stoneColor: block.stoneColor,
    dateProduced: now,
    totalSqft: lot.sqft,
    soldSqft: 0,
    availableSqft: lot.sqft,
    status: "IN_STOCK",
    lengthInches: lot.lengthInches,
    widthInches: lot.widthInches,
    quantityPieces: lot.quantityPieces,
    notes: lot.notes,
    costPerSqft: calculatedCostPerSqft,
    sellingRatePerSqft:
      lot.estimatedSellingRate > 0 ? lot.estimatedSellingRate : calculatedCostPerSqft * 1.4,
    totalValuation: lot.sqft * calculatedCostPerSqft,
  }));

  const updatedRawBlock: ErpRawBlock = {
    ...block,
    cuttingStatus: isPartial ? "PROCESSING" : "SLICED",
    producedSqft: cumulativeProducedSqft,
    totalProductionCost,
    costPerSqft: calculatedCostPerSqft,
  };

  let isNewRecord = false;
  let updatedRecord: ErpCuttingRecord;
  if (existingRecord) {
    updatedRecord = {
      ...existingRecord,
      status: isPartial ? "PARTIAL" : "COMPLETED",
      completionDateString: completionDateStr,
      producedSqft: cumulativeProducedSqft,
      wasteTons: Math.max(0, input.wasteTons),
      wastageSqft: Math.max(0, input.wasteSqft ?? 0),
      notes: input.notes?.trim() || existingRecord.notes,
    };
  } else {
    isNewRecord = true;
    const suffix = Math.random().toString(36).substring(2, 6).toUpperCase();
    updatedRecord = {
      id: `CR-${normBlock}-${String(now).slice(-4)}-${suffix}`,
      blockNumber: block.blockNumber,
      cuttingDate: now,
      cuttingDateString: completionDateStr,
      cutterName: block.cuttingCompany?.trim() || "Factory Yard",
      producedSqft: cumulativeProducedSqft,
      wasteTons: Math.max(0, input.wasteTons),
      status: isPartial ? "PARTIAL" : "COMPLETED",
      notes: input.notes?.trim() || "Direct slab production entry",
      dispatchWeightTons: block.weightTons,
      completionDateString: completionDateStr,
      wastageSqft: Math.max(0, input.wasteSqft ?? 0),
      cutterCharges: 0,
      cuttingRatePerTon: 0,
      bladeCharges: 0,
      laborCharges: 0,
      loadingUnloadingCharges: 0,
      transportCharges: 0,
      totalCuttingCost,
      paidAmount: 0,
    };
  }

  const nextAccounts: ErpAccount[] = [...snapshot.accounts];
  const invSlabsAcc = ensureSystemAccountInList(nextAccounts, {
    id: "acc_inv_finished_slabs",
    code: "1320",
    name: "Finished Slab Inventory",
    category: "ASSET",
    subCategory: "INVENTORY",
    partyType: null,
    isSystem: true,
    isActive: true,
    openingBalance: 0,
    version: 1,
    idempotencyKey: "sys_acc_inv_finished_slabs",
  });
  const invRawAcc = ensureSystemAccountInList(nextAccounts, {
    id: "acc_inv_raw_blocks",
    code: "1310",
    name: "Raw Block Inventory",
    category: "ASSET",
    subCategory: "INVENTORY",
    partyType: null,
    isSystem: true,
    isActive: true,
    openingBalance: 0,
    version: 1,
    idempotencyKey: "sys_acc_inv_raw_blocks",
  });
  const cuttingCogAcc = ensureSystemAccountInList(nextAccounts, {
    id: "acc_cogs_cutting",
    code: "5020",
    name: "Cutting & Processing Cost",
    category: "COGS",
    subCategory: "CUTTING_EXPENSE",
    partyType: null,
    isSystem: true,
    isActive: true,
    openingBalance: 0,
    version: 1,
    idempotencyKey: "sys_acc_cogs_cutting",
  });
  const cogsStoneAcc = ensureSystemAccountInList(nextAccounts, {
    id: "acc_cogs_stone",
    code: "5010",
    name: "Finished Slab Cost of Goods Sold",
    category: "COGS",
    subCategory: "DIRECT_COST",
    partyType: null,
    isSystem: true,
    isActive: true,
    openingBalance: 0,
    version: 1,
    idempotencyKey: "sys_acc_cogs_stone",
  });

  const jeId = `JE-COMPLETION-${normBlock}-${String(now).slice(-4)}-${Math.floor(100 + Math.random() * 900)}`;
  const capitalLines: ErpJournalLine[] = [];
  const pushLine = (
    accountId: string,
    accountName: string,
    debit: number,
    credit: number,
    description: string
  ) => {
    capitalLines.push({
      id: `jl_${jeId}_${capitalLines.length + 1}`,
      journalEntryId: jeId,
      accountId,
      accountName,
      debit,
      credit,
      description,
      lineIndex: capitalLines.length,
    });
  };

  if (existingSlabs.length === 0) {
    if (capitalizedProdCost > 0.001) {
      pushLine(
        invSlabsAcc.id,
        invSlabsAcc.name,
        capitalizedProdCost,
        0,
        `Production output: ${batchSqft.toFixed(1)} sqft from Block #${block.blockNumber} @ Rs. ${calculatedCostPerSqft.toFixed(1)}/sqft`
      );
    }
    if (capitalizedLandedCost > 0.001) {
      pushLine(
        invRawAcc.id,
        invRawAcc.name,
        0,
        capitalizedLandedCost,
        `Raw Block #${block.blockNumber} transferred to finished production`
      );
    }
    if (totalCuttingCost > 0.001) {
      pushLine(
        cuttingCogAcc.id,
        cuttingCogAcc.name,
        0,
        totalCuttingCost,
        `Cutting charges capitalized into Finished Slabs (#${block.blockNumber})`
      );
    }
  } else {
    const deltaCost = Math.max(0, capitalizedProdCost - previouslyCapitalized);
    if (deltaCost > 0.001) {
      pushLine(
        invSlabsAcc.id,
        invSlabsAcc.name,
        deltaCost,
        0,
        `Additional capitalized cost for Block #${block.blockNumber}`
      );
      pushLine(
        cuttingCogAcc.id,
        cuttingCogAcc.name,
        0,
        deltaCost,
        `Additional cutting charges capitalized into Finished Slabs (#${block.blockNumber})`
      );
    }
    if (Math.abs(cogsCostDelta) > 0.001) {
      const absDelta = Math.abs(cogsCostDelta);
      pushLine(
        cogsStoneAcc.id,
        cogsStoneAcc.name,
        cogsCostDelta > 0 ? absDelta : 0,
        cogsCostDelta < 0 ? absDelta : 0,
        `Reallocate COGS for previously sold slabs after batch from #${block.blockNumber}`
      );
      pushLine(
        invSlabsAcc.id,
        invSlabsAcc.name,
        cogsCostDelta < 0 ? absDelta : 0,
        cogsCostDelta > 0 ? absDelta : 0,
        `Reallocate slab inventory valuation after batch from #${block.blockNumber}`
      );
    }
  }

  const journalEntry: ErpJournalEntry | null =
    capitalLines.length > 0
      ? {
          id: jeId,
          transactionId: `COMPLETION-${normBlock}`,
          date: now,
          reference: block.blockNumber,
          description: `${isAggregate ? "Aggregate" : "Cutting"} completion for #${block.blockNumber}: ${batchSqft.toFixed(1)} sqft`,
          version: 1,
          idempotencyKey: `web_je_${jeId}`,
        }
      : null;

  const updatedExistingMap = new Map(updatedExistingSlabs.map((s) => [s.slabId, s]));
  const nextFinishedSlabs = [
    ...createdSlabs,
    ...snapshot.finishedSlabs.map((s) => updatedExistingMap.get(s.slabId) ?? s),
  ];

  const nextCuttingRecords = isNewRecord
    ? [updatedRecord, ...snapshot.cuttingRecords]
    : snapshot.cuttingRecords.map((cr) => (cr.id === updatedRecord.id ? updatedRecord : cr));

  const auditLog: ErpAuditLog = {
    id: `AUD-CUT-${normBlock}-${now}`,
    timestamp: now,
    action: "CUTTING_COMPLETED",
    details: `${isAggregate ? "Aggregate Sqft" : "Multi-Lot Dimension"} production on Block #${block.blockNumber}: +${batchSqft.toFixed(1)} sqft across ${createdSlabs.length} lot(s).`,
  };

  return {
    snapshot: {
      ...snapshot,
      loadedAt: now,
      accounts: nextAccounts,
      rawBlocks: snapshot.rawBlocks.map((b) =>
        b.blockNumber.trim().toUpperCase() === normBlock ? updatedRawBlock : b
      ),
      finishedSlabs: nextFinishedSlabs,
      cuttingRecords: nextCuttingRecords,
      journalEntries: journalEntry
        ? [journalEntry, ...snapshot.journalEntries]
        : snapshot.journalEntries,
      journalLines: [...snapshot.journalLines, ...capitalLines],
      auditLogs: [auditLog, ...snapshot.auditLogs],
    },
    updatedRecord,
    isNewRecord,
    updatedRawBlock,
    createdSlabs,
    updatedExistingSlabs,
    journalEntry,
    journalLines: capitalLines,
    auditLog,
  };
}

export function applyAdjustSlabInventory(
  snapshot: ErpReadSnapshot,
  slabId: string,
  newAvailableSqft: number,
  reason: string
): SlabAdjustmentResult | null {
  const existing = snapshot.finishedSlabs.find((s) => s.slabId === slabId);
  if (!existing || !Number.isFinite(newAvailableSqft) || newAvailableSqft < 0) {
    return null;
  }

  const now = Date.now();
  const dateStr = new Date(now).toISOString().split("T")[0]!;
  const safeReason = reason.trim() || "Physical stock audit adjustment";
  const clampedAvail = Math.max(0, newAvailableSqft);
  const deltaAvail = clampedAvail - existing.availableSqft;
  const nextTotal = Math.max(existing.soldSqft, existing.soldSqft + clampedAvail);

  const nextPieces =
    clampedAvail <= 0.01
      ? 0
      : existing.lengthInches > 0 && existing.widthInches > 0
        ? Math.max(
            1,
            Math.round(clampedAvail / ((existing.lengthInches * existing.widthInches) / 144))
          )
        : existing.availableSqft > 0
          ? Math.max(1, Math.round(existing.quantityPieces * (clampedAvail / existing.availableSqft)))
          : existing.quantityPieces;

  const nextStatus =
    clampedAvail <= 0.01
      ? "SOLD_OUT"
      : existing.soldSqft > 0.01
        ? "PARTIALLY_SOLD"
        : "IN_STOCK";
  const unitCost = existing.costPerSqft ?? 0;

  const updatedSlab: ErpFinishedSlab = {
    ...existing,
    totalSqft: nextTotal,
    availableSqft: clampedAvail,
    quantityPieces: nextPieces,
    status: nextStatus,
    totalValuation: clampedAvail * unitCost,
    notes: existing.notes ? `${existing.notes} | Adj: ${safeReason}` : safeReason,
  };

  const valueDelta = Math.abs(deltaAvail * unitCost);
  const nextAccounts = [...snapshot.accounts];
  const beforeIds = new Set(nextAccounts.map((a) => a.id));

  let txn: ErpTransaction | null = null;
  let journalEntry: ErpJournalEntry | null = null;
  const journalLines: ErpJournalLine[] = [];

  if (Math.abs(deltaAvail) > 0.001) {
    const txnId = `TXN-ADJ-${existing.slabId}-${String(now).slice(-5)}`;
    const jeId = `JE-${txnId}`;
    txn = {
      id: txnId,
      date: now,
      dateString: dateStr,
      type: "STOCK_ADJUSTMENT",
      partyName: null,
      description: `Slab #${existing.slabId} adjustment (${existing.availableSqft.toFixed(1)} -> ${clampedAvail.toFixed(1)} sqft): ${safeReason}`,
      amount: valueDelta,
      paymentMethod: "Credit",
      cashAccountId: null,
      targetCashAccountId: null,
      stoneColor: existing.stoneColor,
      blockNumber: existing.blockNumber,
      slabId: existing.slabId,
      vehicleNumber: null,
      weightTons: null,
      ratePerTon: null,
      squareFeet: deltaAvail,
      ratePerSqft: unitCost,
      freightAmount: null,
      paidAmount: 0,
      notes: safeReason,
      createdAt: now,
      isReversed: false,
      reversalOfTxnId: null,
      invoiceNumber: txnId,
      saleCategory: null,
      parentInvoiceId: null,
      paymentStatus: "PAID",
      purchaseStatus: "FINALIZED",
      version: 1,
      idempotencyKey: `web_idemp_${txnId}`,
    };

    if (valueDelta > 0.001) {
      const adjAcc = ensureSystemAccountInList(nextAccounts, {
        id: "acc_exp_stock_adjustment",
        code: "5300",
        name: "Stock Adjustment Expense",
        category: "EXPENSE",
        subCategory: "OTHER",
        partyType: null,
        isSystem: true,
        isActive: true,
        openingBalance: 0,
        version: 1,
        idempotencyKey: "sys_acc_exp_stock_adjustment",
      });
      const slabInvAcc = ensureSystemAccountInList(nextAccounts, {
        id: "acc_inv_finished_slabs",
        code: "1320",
        name: "Finished Slab Inventory",
        category: "ASSET",
        subCategory: "INVENTORY",
        partyType: null,
        isSystem: true,
        isActive: true,
        openingBalance: 0,
        version: 1,
        idempotencyKey: "sys_acc_inv_finished_slabs",
      });
      const isIncrease = deltaAvail > 0;
      journalEntry = {
        id: jeId,
        transactionId: txnId,
        date: now,
        reference: existing.slabId,
        description: txn.description,
        version: 1,
        idempotencyKey: `web_je_${txnId}`,
      };
      journalLines.push(
        {
          id: `jl_${txnId}_1`,
          journalEntryId: jeId,
          accountId: adjAcc.id,
          accountName: adjAcc.name,
          debit: isIncrease ? 0 : valueDelta,
          credit: isIncrease ? valueDelta : 0,
          description: txn.description,
          lineIndex: 0,
        },
        {
          id: `jl_${txnId}_2`,
          journalEntryId: jeId,
          accountId: slabInvAcc.id,
          accountName: slabInvAcc.name,
          debit: isIncrease ? valueDelta : 0,
          credit: isIncrease ? 0 : valueDelta,
          description: txn.description,
          lineIndex: 1,
        }
      );
    }
  }

  const createdAccounts = nextAccounts.filter((a) => !beforeIds.has(a.id));
  const auditLog: ErpAuditLog = {
    id: `AUD-SLAB-${existing.slabId}-${now}`,
    timestamp: now,
    action: "SLAB_INVENTORY_ADJUSTED",
    details: `Adjusted slab #${existing.slabId}: ${existing.availableSqft.toFixed(1)} -> ${clampedAvail.toFixed(1)} sqft (${safeReason})`,
  };

  return {
    snapshot: {
      ...snapshot,
      loadedAt: now,
      accounts: nextAccounts,
      finishedSlabs: snapshot.finishedSlabs.map((s) =>
        s.slabId === existing.slabId ? updatedSlab : s
      ),
      transactions: txn ? [txn, ...snapshot.transactions] : snapshot.transactions,
      journalEntries: journalEntry ? [journalEntry, ...snapshot.journalEntries] : snapshot.journalEntries,
      journalLines: [...snapshot.journalLines, ...journalLines],
      auditLogs: [auditLog, ...snapshot.auditLogs],
    },
    updatedSlab,
    txn,
    journalEntry,
    journalLines,
    createdAccounts,
    auditLog,
  };
}

export function applyUpsertStoneColor(
  snapshot: ErpReadSnapshot,
  name: string,
  hexCode: string,
  description = ""
): { readonly snapshot: ErpReadSnapshot; readonly stoneColor: ErpStoneColor } {
  const cleanName = name.trim();
  const existing = snapshot.stoneColors.find(
    (sc) => sc.name.trim().toLowerCase() === cleanName.toLowerCase()
  );
  const stoneColor: ErpStoneColor = {
    id: existing?.id ?? `color_${cleanName.toLowerCase().replace(/[^a-z0-9]/g, "_")}`,
    name: cleanName,
    description: description.trim() || existing?.description || "",
    isActive: true,
    hexCode: hexCode.trim() || existing?.hexCode || "#D4AF37",
  };
  const nextColors = existing
    ? snapshot.stoneColors.map((sc) => (sc.id === existing.id ? stoneColor : sc))
    : [...snapshot.stoneColors, stoneColor].sort((a, b) => a.name.localeCompare(b.name));
  return {
    snapshot: { ...snapshot, loadedAt: Date.now(), stoneColors: nextColors },
    stoneColor,
  };
}

export function applyUpsertSlabWidth(
  snapshot: ErpReadSnapshot,
  widthInches: number,
  isActive = true
): { readonly snapshot: ErpReadSnapshot; readonly slabWidth: ErpSlabWidth } {
  const normalized = Math.round(widthInches * 100) / 100;
  const existing = snapshot.slabWidths.find((w) => Math.abs(w.widthInches - normalized) < 0.01);
  const slabWidth: ErpSlabWidth = {
    id: existing?.id ?? `width_${String(normalized).replace(/\./g, "_")}`,
    widthInches: normalized,
    isCustom: existing?.isCustom ?? true,
    isActive,
  };
  const nextWidths = existing
    ? snapshot.slabWidths.map((w) => (w.id === existing.id ? slabWidth : w))
    : [...snapshot.slabWidths, slabWidth].sort((a, b) => a.widthInches - b.widthInches);
  return {
    snapshot: { ...snapshot, loadedAt: Date.now(), slabWidths: nextWidths },
    slabWidth,
  };
}
