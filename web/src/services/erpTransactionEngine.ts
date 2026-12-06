import type {
  ErpAccount,
  ErpAuditLog,
  ErpCuttingRecord,
  ErpFinishedSlab,
  ErpJournalEntry,
  ErpJournalLine,
  ErpRawBlock,
  ErpReadSnapshot,
  ErpTransaction,
} from "../types/erp";

/**
 * Salza Stone Web ERP — Interactive Transaction & Inventory Engine (Phase 3D Blocker Fixes)
 *
 * Implements local state mutation matching Android AccountingEngine logic for:
 * - Transaction creation with balanced double-entry journal headers & lines
 * - Raw block purchase creation and finished slab sale stock deduction
 * - Whitelisted field edits with optimistic version increment
 * - Idempotent transaction reversal with offsetting JE-REV-* journal lines & stock restoration
 * - Idempotent cutting completion & finished slab lot generation
 * - Raw block Weight & Freight editing with full ledger, inventory, cutting WIP & slab cost reconciliation
 */

export interface TransactionInput {
  readonly type: string;
  readonly partyName?: string | null;
  readonly description: string;
  readonly amount: number;
  readonly paymentMethod?: string;
  readonly cashAccountId?: string | null;
  readonly targetCashAccountId?: string | null;
  readonly stoneColor?: string | null;
  readonly blockNumber?: string | null;
  readonly slabId?: string | null;
  readonly vehicleNumber?: string | null;
  readonly weightTons?: number | null;
  readonly ratePerTon?: number | null;
  readonly squareFeet?: number | null;
  readonly ratePerSqft?: number | null;
  readonly freightAmount?: number | null;
  readonly paidAmount?: number | null;
  readonly notes?: string | null;
  readonly saleCategory?: string | null;
  readonly parentInvoiceId?: string | null;
  readonly purchaseStatus?: string;
}

export interface TransactionFieldUpdate {
  readonly paidAmount?: number | null;
  readonly paymentStatus?: string | null;
  readonly notes?: string | null;
}

export function applyTransactionMutation(
  snapshot: ErpReadSnapshot,
  input: TransactionInput
): ErpReadSnapshot {
  const now = Date.now();
  const dateStr = new Date(now).toISOString().split("T")[0]!;
  const txnId = "TXN-WEB-" + Math.random().toString(36).substring(2, 8).toUpperCase();
  const jeId = "JE-" + txnId;

  const paymentStatus =
    (input.paidAmount ?? 0) >= input.amount - 0.01
      ? "PAID"
      : (input.paidAmount ?? 0) <= 0.01
        ? "UNPAID"
        : "PARTIALLY_PAID";

  const newTxn: ErpTransaction = {
    id: txnId,
    date: now,
    dateString: dateStr,
    type: input.type,
    partyName: input.partyName ?? null,
    description: input.description,
    amount: input.amount,
    paymentMethod: input.paymentMethod ?? "Cash",
    cashAccountId: input.cashAccountId ?? "acc_cash_muhammad",
    targetCashAccountId: input.targetCashAccountId ?? null,
    stoneColor: input.stoneColor ?? null,
    blockNumber: input.blockNumber ?? null,
    slabId: input.slabId ?? null,
    vehicleNumber: input.vehicleNumber ?? null,
    weightTons: input.weightTons ?? null,
    ratePerTon: input.ratePerTon ?? null,
    squareFeet: input.squareFeet ?? null,
    ratePerSqft: input.ratePerSqft ?? null,
    freightAmount: input.freightAmount ?? null,
    paidAmount: input.paidAmount ?? 0,
    notes: input.notes ?? null,
    createdAt: now,
    isReversed: false,
    reversalOfTxnId: null,
    invoiceNumber: txnId,
    saleCategory: input.saleCategory ?? null,
    parentInvoiceId: input.parentInvoiceId ?? null,
    paymentStatus,
    purchaseStatus: input.purchaseStatus ?? "FINALIZED",
    version: 1,
    idempotencyKey: "web_idemp_" + txnId,
  };

  let finalTxn: ErpTransaction = newTxn;

  const newJe: ErpJournalEntry = {
    id: jeId,
    transactionId: txnId,
    date: now,
    reference: txnId,
    description: input.description,
    version: 1,
    idempotencyKey: "web_je_" + txnId,
  };

  const newLines: ErpJournalLine[] = [];
  const nextAccounts: ErpAccount[] = [...snapshot.accounts];
  const ensureAccount = (acc: ErpAccount) => {
    if (!nextAccounts.some((a) => a.id === acc.id)) {
      nextAccounts.push(acc);
    }
  };

  const cashAccId = input.cashAccountId ?? "acc_cash_muhammad";
  const cashAcc = nextAccounts.find((a) => a.id === cashAccId);
  const cashAccName = cashAcc?.name ?? "Muhammad Cash";

  let blockPurchaseCost = input.amount;
  const blockFreightCost = Math.max(0, input.freightAmount ?? 0);

  if (input.type === "PURCHASE" && input.blockNumber) {
    const isPending = (input.purchaseStatus ?? "FINALIZED") === "PENDING_RATE";
    const wTons = input.weightTons ?? 0;
    const rPerTon = input.ratePerTon ?? 0;
    const stoneAmount = isPending
      ? 0
      : wTons > 0 && rPerTon > 0
        ? wTons * rPerTon
        : blockFreightCost > 0 && input.amount > blockFreightCost
          ? input.amount - blockFreightCost
          : input.amount;
    const totalLanded = isPending ? blockFreightCost : stoneAmount + blockFreightCost;
    blockPurchaseCost = stoneAmount;

    if (isPending) {
      if (blockFreightCost > 0) {
        ensureAccount({
          id: "acc_exp_freight",
          code: "5210",
          name: "Freight & Transportation Expense",
          category: "EXPENSE",
          subCategory: "FREIGHT",
          partyType: null,
          isSystem: true,
          isActive: true,
          openingBalance: 0,
          version: 1,
          idempotencyKey: "sys_acc_exp_freight",
        });
        newLines.push({
          id: `jl_${txnId}_1`,
          journalEntryId: jeId,
          accountId: "acc_exp_freight",
          accountName: "Freight & Transportation Expense",
          debit: blockFreightCost,
          credit: 0,
          description: `Freight for pending block ${input.blockNumber}`,
          lineIndex: 0,
        });
        newLines.push({
          id: `jl_${txnId}_2`,
          journalEntryId: jeId,
          accountId: cashAccId,
          accountName: cashAccName,
          debit: 0,
          credit: blockFreightCost,
          description: `Freight cash paid for pending block ${input.blockNumber}`,
          lineIndex: 1,
        });
      }
    } else {
      // Freight on every normal raw block purchase is ALWAYS paid immediately from the
      // selected Cash/Bank account (Freight Payable must remain 0).
      const freightCashAccId =
        input.targetCashAccountId && input.targetCashAccountId.trim().length > 0
          ? input.targetCashAccountId
          : cashAccId;
      const freightCashAcc = nextAccounts.find((a) => a.id === freightCashAccId);
      const freightCashAccName = freightCashAcc?.name ?? cashAccName;
      const freightPaid = blockFreightCost;

      const totalPaid = Math.max(0, input.paidAmount ?? 0);
      const isCreditStone = (input.paymentMethod ?? "Cash").toLowerCase() === "credit";
      const paidForStone =
        totalPaid >= totalLanded - 0.01
          ? stoneAmount
          : isCreditStone && totalPaid <= freightPaid + 0.01
            ? 0
            : Math.min(stoneAmount, Math.max(0, totalPaid - freightPaid));
      const supplierPayable = Math.max(0, stoneAmount - paidForStone);
      const effectiveTotalPaid = Math.min(totalLanded, paidForStone + freightPaid);
      const effectivePaymentStatus =
        totalLanded > 0 && supplierPayable <= 0.01
          ? "PAID"
          : effectiveTotalPaid > 0.01
            ? "PARTIALLY_PAID"
            : "UNPAID";
      const effectivePrimaryCashId =
        paidForStone <= 0.01 && freightPaid > 0.01 ? freightCashAccId : finalTxn.cashAccountId;
      const effectiveFreightTargetId =
        freightPaid > 0.01 ? freightCashAccId : finalTxn.targetCashAccountId;

      finalTxn = {
        ...finalTxn,
        amount: totalLanded,
        paidAmount: effectiveTotalPaid,
        paymentStatus: effectivePaymentStatus,
        cashAccountId: effectivePrimaryCashId,
        targetCashAccountId: effectiveFreightTargetId,
      };

      newLines.push({
        id: `jl_${txnId}_1`,
        journalEntryId: jeId,
        accountId: "acc_inv_raw_blocks",
        accountName: "Raw Block Inventory",
        debit: totalLanded,
        credit: 0,
        description: `Purchase block ${input.blockNumber}`,
        lineIndex: 0,
      });

      let idx = 1;
      if (supplierPayable > 0.01) {
        const supplierName = input.partyName || "Supplier";
        const supplierAcc =
          nextAccounts.find((a) => a.name.includes(supplierName) && !a.id.startsWith("acc_cutter_") && a.id !== "acc_freight_payable") ?? {
            id: "acc_supp_web_" + supplierName.toLowerCase().replace(/[^a-z0-9]/g, "_"),
            code: "2100",
            name: `${supplierName} – Supplier Payable`,
            category: "LIABILITY",
            subCategory: "PAYABLE",
            partyType: "SUPPLIER",
            isSystem: false,
            isActive: true,
            openingBalance: 0,
            version: 1,
            idempotencyKey: "web_acc_" + supplierName,
          };
        ensureAccount(supplierAcc);
        newLines.push({
          id: `jl_${txnId}_${idx + 1}`,
          journalEntryId: jeId,
          accountId: supplierAcc.id,
          accountName: supplierAcc.name,
          debit: 0,
          credit: supplierPayable,
          description: "Supplier payable balance (Excl. Freight)",
          lineIndex: idx++,
        });
      }
      if (paidForStone > 0.001) {
        newLines.push({
          id: `jl_${txnId}_${idx + 1}`,
          journalEntryId: jeId,
          accountId: cashAccId,
          accountName: cashAccName,
          debit: 0,
          credit: paidForStone,
          description: "Cash paid to stone supplier on purchase",
          lineIndex: idx++,
        });
      }
      if (freightPaid > 0.001) {
        newLines.push({
          id: `jl_${txnId}_${idx + 1}`,
          journalEntryId: jeId,
          accountId: freightCashAccId,
          accountName: freightCashAccName,
          debit: 0,
          credit: freightPaid,
          description: `Immediate freight paid from ${freightCashAccName}`,
          lineIndex: idx++,
        });
      }
    }
  } else if (input.type === "SALE") {
    const saleAmount = input.amount;
    if ((input.paidAmount ?? 0) > 0) {
      newLines.push({
        id: `jl_${txnId}_1`,
        journalEntryId: jeId,
        accountId: cashAccId,
        accountName: cashAccName,
        debit: input.paidAmount ?? 0,
        credit: 0,
        description: "Cash received on sale",
        lineIndex: 0,
      });
    }
    const receivable = saleAmount - (input.paidAmount ?? 0);
    if (receivable > 0.01) {
      const custName = input.partyName || "Customer";
      const custAcc = nextAccounts.find((a) => a.name.includes(custName)) ?? {
        id: "acc_cust_web_" + custName.toLowerCase().replace(/[^a-z0-9]/g, "_"),
        code: "1200",
        name: `${custName} – Customer Receivable`,
        category: "ASSET",
        subCategory: "RECEIVABLE",
        partyType: "CUSTOMER",
        isSystem: false,
        isActive: true,
        openingBalance: 0,
        version: 1,
        idempotencyKey: "web_acc_" + custName,
      };
      ensureAccount(custAcc);
      newLines.push({
        id: `jl_${txnId}_2`,
        journalEntryId: jeId,
        accountId: custAcc.id,
        accountName: custAcc.name,
        debit: receivable,
        credit: 0,
        description: "Customer receivable balance",
        lineIndex: 1,
      });
    }
    newLines.push({
      id: `jl_${txnId}_3`,
      journalEntryId: jeId,
      accountId: "acc_rev_sales",
      accountName: "Sales Revenue",
      debit: 0,
      credit: saleAmount,
      description: "Slab sale revenue",
      lineIndex: 2,
    });
  } else {
    newLines.push({
      id: `jl_${txnId}_1`,
      journalEntryId: jeId,
      accountId: cashAccId,
      accountName: cashAccName,
      debit: input.type === "CUSTOMER_PAYMENT" ? input.amount : 0,
      credit: input.type === "SUPPLIER_PAYMENT" || input.type === "EXPENSE" ? input.amount : 0,
      description: input.description,
      lineIndex: 0,
    });
    newLines.push({
      id: `jl_${txnId}_2`,
      journalEntryId: jeId,
      accountId: "acc_rev_other",
      accountName: "Other Income / Expense",
      debit: input.type === "SUPPLIER_PAYMENT" || input.type === "EXPENSE" ? input.amount : 0,
      credit: input.type === "CUSTOMER_PAYMENT" ? input.amount : 0,
      description: input.description,
      lineIndex: 1,
    });
  }

  const updatedRawBlocks = [...snapshot.rawBlocks];
  if (input.type === "PURCHASE" && input.blockNumber) {
    const newBlock: ErpRawBlock = {
      blockNumber: input.blockNumber,
      purchaseDate: now,
      purchaseDateString: dateStr,
      stoneColor: input.stoneColor ?? "Ziarat White",
      vehicleNumber: input.vehicleNumber ?? "",
      weightTons: input.weightTons ?? 20,
      cuttingStatus: "RAW",
      notes: input.notes ?? "",
      cuttingCompany: null,
      saleDateString: null,
      producedSqft: 0,
      purchaseStatus: input.purchaseStatus ?? "FINALIZED",
      auditHistoryJson: "[]",
      supplierName: input.partyName ?? "Supplier",
      ratePerTon: input.ratePerTon ?? (input.purchaseStatus === "PENDING_RATE" ? 0 : 10000),
      purchaseCost: blockPurchaseCost,
      freightCost: blockFreightCost,
      totalLandedCost: blockPurchaseCost + blockFreightCost,
      cuttingCost: 0,
      additionalCuttingCharges: 0,
      totalProductionCost: 0,
      saleAmount: null,
      buyerName: null,
      costPerSqft: 120,
      provisionalRate: null,
    };
    updatedRawBlocks.unshift(newBlock);
  }

  let updatedFinishedSlabs = [...snapshot.finishedSlabs];
  if (input.type === "SALE" && input.slabId && (input.squareFeet ?? 0) > 0) {
    const qtySqft = input.squareFeet ?? 0;
    updatedFinishedSlabs = updatedFinishedSlabs.map((slab) => {
      if (slab.slabId !== input.slabId) return slab;
      const newSold = Math.min(slab.totalSqft, slab.soldSqft + qtySqft);
      const newAvailable = Math.max(0, slab.totalSqft - newSold);
      const newStatus = newAvailable <= 0.01 ? "SOLD_OUT" : "PARTIALLY_SOLD";
      return {
        ...slab,
        soldSqft: newSold,
        availableSqft: newAvailable,
        status: newStatus,
      };
    });
  }

  return {
    ...snapshot,
    loadedAt: now,
    accounts: nextAccounts,
    transactions: [finalTxn, ...snapshot.transactions],
    journalEntries: newLines.length > 0 ? [newJe, ...snapshot.journalEntries] : snapshot.journalEntries,
    journalLines: [...snapshot.journalLines, ...newLines],
    rawBlocks: updatedRawBlocks,
    finishedSlabs: updatedFinishedSlabs,
  };
}

export function applyTransactionFieldUpdate(
  snapshot: ErpReadSnapshot,
  txnId: string,
  updates: TransactionFieldUpdate
): ErpReadSnapshot {
  const existing = snapshot.transactions.find((t) => t.id === txnId);
  if (!existing) return snapshot;

  const nextVersion = Math.max(1, existing.version) + 1;
  const nextPaid = updates.paidAmount !== undefined ? updates.paidAmount : existing.paidAmount;
  const nextPaymentStatus =
    updates.paymentStatus !== undefined
      ? updates.paymentStatus
      : updates.paidAmount !== undefined && existing.amount > 0
        ? (nextPaid ?? 0) >= existing.amount - 0.01
          ? "PAID"
          : (nextPaid ?? 0) <= 0.01
            ? "UNPAID"
            : "PARTIALLY_PAID"
        : existing.paymentStatus;
  const nextNotes = updates.notes !== undefined ? updates.notes : existing.notes;

  const updatedTransactions = snapshot.transactions.map((t) =>
    t.id === txnId
      ? {
          ...t,
          paidAmount: nextPaid,
          paymentStatus: nextPaymentStatus,
          notes: nextNotes,
          version: nextVersion,
          idempotencyKey: `web_upd_${txnId}_v${nextVersion}`,
        }
      : t
  );

  return {
    ...snapshot,
    loadedAt: Date.now(),
    transactions: updatedTransactions,
  };
}

export function applyTransactionReversal(
  snapshot: ErpReadSnapshot,
  txnIdToReverse: string
): ErpReadSnapshot {
  const now = Date.now();
  const dateStr = new Date(now).toISOString().split("T")[0]!;
  const targetTxn = snapshot.transactions.find((t) => t.id === txnIdToReverse);
  const revId = "REV-" + txnIdToReverse;
  const revJeId = "JE-" + revId;

  if (
    !targetTxn ||
    targetTxn.isReversed ||
    snapshot.transactions.some((t) => t.id === revId || t.reversalOfTxnId === txnIdToReverse)
  ) {
    return snapshot;
  }

  const nextOrigVersion = Math.max(1, targetTxn.version) + 1;
  const revTxn: ErpTransaction = {
    ...targetTxn,
    id: revId,
    date: now,
    dateString: dateStr,
    description: `Reversal of ${txnIdToReverse}: ${targetTxn.description}`,
    amount: -targetTxn.amount,
    paidAmount: -(targetTxn.paidAmount ?? 0),
    createdAt: now,
    isReversed: false,
    reversalOfTxnId: txnIdToReverse,
    paymentStatus: "REVERSED",
    purchaseStatus: "REVERSED",
    version: 1,
    idempotencyKey: `web_rev_voucher_${revId}`,
  };

  const updatedTransactions = snapshot.transactions.map((t) =>
    t.id === txnIdToReverse
      ? {
          ...t,
          isReversed: true,
          paymentStatus: "REVERSED",
          version: nextOrigVersion,
          idempotencyKey: `web_rev_${txnIdToReverse}_v${nextOrigVersion}`,
        }
      : t
  );

  const jeAlreadyExists = snapshot.journalEntries.some(
    (je) => je.id === revJeId || je.transactionId === revId
  );
  const origEntryIds = new Set(
    snapshot.journalEntries
      .filter((je) => je.transactionId === txnIdToReverse)
      .map((je) => je.id)
  );
  const origLines = snapshot.journalLines.filter((jl) => origEntryIds.has(jl.journalEntryId));

  const nextJournalEntries = [...snapshot.journalEntries];
  const nextJournalLines = [...snapshot.journalLines];
  if (!jeAlreadyExists) {
    const revJe: ErpJournalEntry = {
      id: revJeId,
      transactionId: revId,
      date: now,
      reference: revId,
      description: `Reversal of ${txnIdToReverse}`,
      version: 1,
      idempotencyKey: `web_je_${revId}`,
    };
    nextJournalEntries.unshift(revJe);
    origLines.forEach((line, idx) => {
      nextJournalLines.push({
        id: `jl_${revId}_${idx + 1}`,
        journalEntryId: revJeId,
        accountId: line.accountId,
        accountName: line.accountName,
        debit: line.credit,
        credit: line.debit,
        description: `Reversal: ${line.description}`,
        lineIndex: idx,
      });
    });
  }

  const updatedRawBlocks =
    targetTxn.type === "PURCHASE" && targetTxn.blockNumber
      ? snapshot.rawBlocks.map((b) =>
          b.blockNumber === targetTxn.blockNumber && b.cuttingStatus !== "REVERSED"
            ? {
                ...b,
                cuttingStatus: "REVERSED",
                purchaseStatus: "REVERSED",
              }
            : b
        )
      : snapshot.rawBlocks;

  const updatedFinishedSlabs =
    targetTxn.type === "SALE" && targetTxn.slabId && (targetTxn.squareFeet ?? 0) > 0
      ? snapshot.finishedSlabs.map((slab) => {
          if (slab.slabId !== targetTxn.slabId) return slab;
          const restoredSold = Math.max(0, slab.soldSqft - (targetTxn.squareFeet ?? 0));
          const restoredAvail = Math.min(slab.totalSqft, slab.totalSqft - restoredSold);
          const restoredStatus = restoredSold <= 0.01 ? "IN_STOCK" : "PARTIALLY_SOLD";
          return {
            ...slab,
            soldSqft: restoredSold,
            availableSqft: restoredAvail,
            status: restoredStatus,
          };
        })
      : snapshot.finishedSlabs;

  return {
    ...snapshot,
    loadedAt: now,
    transactions: [revTxn, ...updatedTransactions],
    journalEntries: nextJournalEntries,
    journalLines: nextJournalLines,
    rawBlocks: updatedRawBlocks,
    finishedSlabs: updatedFinishedSlabs,
  };
}

export function applyCuttingRecordCompletion(
  snapshot: ErpReadSnapshot,
  recordId: string,
  producedSqft: number,
  wasteTons: number,
  totalCuttingCost: number
): ErpReadSnapshot {
  const now = Date.now();
  const targetCr = snapshot.cuttingRecords.find((cr) => cr.id === recordId);
  if (!targetCr || targetCr.status === "COMPLETED") {
    return snapshot;
  }

  const completionDateStr = new Date(now).toISOString().split("T")[0]!;
  const updatedCutting = snapshot.cuttingRecords.map((cr) => {
    if (cr.id === recordId) {
      return {
        ...cr,
        status: "COMPLETED",
        producedSqft,
        wasteTons,
        totalCuttingCost,
        completionDateString: completionDateStr,
      };
    }
    return cr;
  });

  const matchingBlock = snapshot.rawBlocks.find((b) => b.blockNumber === targetCr.blockNumber);
  const updatedRawBlocks = snapshot.rawBlocks.map((b) =>
    b.blockNumber === targetCr.blockNumber
      ? {
          ...b,
          cuttingStatus: "SLICED",
          producedSqft: b.producedSqft + producedSqft,
        }
      : b
  );

  const safeSqft = Math.max(1, producedSqft);
  const newSlab: ErpFinishedSlab = {
    slabId: `SLAB-WEB-${recordId}-${Math.random().toString(36).substring(2, 6).toUpperCase()}`,
    blockNumber: targetCr.blockNumber,
    stoneColor: matchingBlock?.stoneColor ?? "Ziarat White",
    dateProduced: now,
    totalSqft: producedSqft,
    soldSqft: 0,
    availableSqft: producedSqft,
    status: "IN_STOCK",
    lengthInches: 96,
    widthInches: 60,
    quantityPieces: Math.max(1, Math.round(producedSqft / 50)),
    notes: `Produced from cutting record ${recordId}`,
    costPerSqft: totalCuttingCost > 0 ? totalCuttingCost / safeSqft : 120,
    sellingRatePerSqft: 220,
    totalValuation: totalCuttingCost > 0 ? totalCuttingCost : producedSqft * 120,
  };

  return {
    ...snapshot,
    loadedAt: now,
    cuttingRecords: updatedCutting,
    rawBlocks: updatedRawBlocks,
    finishedSlabs: [newSlab, ...snapshot.finishedSlabs],
  };
}

function getOrCreateAccountInList(
  accounts: ErpAccount[],
  opts: {
    idPrefix: string;
    partyName: string;
    partyType: "SUPPLIER" | "CUTTING_COMPANY" | "FREIGHT_VENDOR";
    category: string;
    subCategory: string;
    code: string;
    displayName: string;
  }
): ErpAccount {
  const existingByName = accounts.find(
    (a) =>
      a.partyType === opts.partyType ||
      (a.id.startsWith(opts.idPrefix) && a.name.toLowerCase().includes(opts.partyName.toLowerCase()))
  );
  if (existingByName) return existingByName;
  const sanitized = opts.partyName.toLowerCase().replace(/[^a-z0-9]/g, "_");
  const acc: ErpAccount = {
    id: `${opts.idPrefix}${sanitized}`,
    code: opts.code,
    name: opts.displayName,
    category: opts.category,
    subCategory: opts.subCategory,
    partyType: opts.partyType,
    isSystem: false,
    isActive: true,
    openingBalance: 0,
    version: 1,
    idempotencyKey: `web_acc_${opts.idPrefix}${sanitized}`,
  };
  accounts.push(acc);
  return acc;
}

export function applyEditRawBlockWeightAndFreight(
  snapshot: ErpReadSnapshot,
  blockNumber: string,
  newWeightTons: number,
  newFreightCost: number,
  reason: string,
  dateString?: string
): ErpReadSnapshot {
  if (
    !Number.isFinite(newWeightTons) ||
    !Number.isFinite(newFreightCost) ||
    newWeightTons <= 0 ||
    newFreightCost < 0
  ) {
    return snapshot;
  }

  const trimmedNum = blockNumber.trim();
  const block = snapshot.rawBlocks.find(
    (b) => b.blockNumber.trim().toLowerCase() === trimmedNum.toLowerCase()
  );
  if (!block) return snapshot;

  const normCs = block.cuttingStatus.trim().toUpperCase();
  const normPs = block.purchaseStatus.trim().toUpperCase();
  if (
    normCs === "SLICED" ||
    normCs === "SOLD_RAW" ||
    normCs === "REVERSED" ||
    normPs === "REVERSED"
  ) {
    return snapshot;
  }

  const oldWeight = block.weightTons;
  const oldFreight = block.freightCost ?? 0;
  const rate = block.ratePerTon ?? 0;
  const isPendingRate = normPs === "PENDING_RATE";
  const oldPurchaseAmount = isPendingRate ? 0 : (block.purchaseCost ?? 0);
  const oldLandedCost = block.totalLandedCost ?? oldPurchaseAmount + oldFreight;

  const actualNewPurchaseAmount = isPendingRate ? 0 : newWeightTons * rate;
  const newLandedCost = actualNewPurchaseAmount + newFreightCost;

  const weightDiff = newWeightTons - oldWeight;
  const stoneAmountDiff = actualNewPurchaseAmount - oldPurchaseAmount;
  const freightDiff = newFreightCost - oldFreight;
  const landedCostDiff = newLandedCost - oldLandedCost;

  if (Math.abs(weightDiff) < 0.0001 && Math.abs(freightDiff) < 0.01) {
    return snapshot;
  }

  const now = Date.now();
  const dateStr = dateString ?? new Date(now).toISOString().split("T")[0]!;
  const normBlock = block.blockNumber.trim().toUpperCase();
  const randomSuffix = Math.floor(100 + Math.random() * 900);
  const editTxnId = `TXN-EDIT-${normBlock}-${String(now).slice(-5)}-${randomSuffix}`;
  const jeId = `JE-${editTxnId}`;
  const safeReason = reason.trim() || "Weight & Freight Correction";
  const editDesc = `Weight & Freight Edit for Block #${block.blockNumber}: Wt ${oldWeight.toFixed(2)} -> ${newWeightTons.toFixed(2)}t, Frt Rs. ${Math.round(oldFreight).toLocaleString("en-US")} -> Rs. ${Math.round(newFreightCost).toLocaleString("en-US")} (${safeReason})`;

  const nextAccounts: ErpAccount[] = [...snapshot.accounts];
  const ensureSystemAccount = (acc: ErpAccount): ErpAccount => {
    const existing = nextAccounts.find((a) => a.id === acc.id);
    if (existing) return existing;
    nextAccounts.push(acc);
    return acc;
  };

  const blockTxns = snapshot.transactions.filter(
    (t) =>
      !t.isReversed &&
      !t.reversalOfTxnId &&
      !t.id.startsWith("REV-") &&
      (t.blockNumber ?? "").trim().toUpperCase() === normBlock
  );

  const linkedFreightTxnId = `TXN-FRT-${normBlock}`;
  const existingFreightTxn =
    blockTxns.find((t) => t.id === linkedFreightTxnId) ??
    blockTxns.find((t) => t.type === "FREIGHT" && Boolean(t.parentInvoiceId));
  const useExpensedFreightMode = isPendingRate || existingFreightTxn != null;

  const finTxn = blockTxns.find(
    (t) => t.id === `TXN-FIN-${normBlock}` || (t.type === "PURCHASE" && t.id.startsWith("TXN-FIN-"))
  );
  const origPurchaseTxn = blockTxns.find(
    (t) => t.type === "PURCHASE" && !t.id.startsWith("TXN-FIN-")
  );

  const supplierName = (block.supplierName ?? "").trim() || "Supplier";
  const supplierAcc =
    nextAccounts.find(
      (a) =>
        (a.partyType === "SUPPLIER" || a.subCategory === "PAYABLE") &&
        a.partyType !== "CUTTING_COMPANY" &&
        !a.id.startsWith("acc_cutter_") &&
        a.id !== "acc_freight_payable" &&
        a.name.toLowerCase().includes(supplierName.toLowerCase())
    ) ??
    getOrCreateAccountInList(nextAccounts, {
      idPrefix: "acc_supp_",
      partyName: supplierName,
      partyType: "SUPPLIER",
      category: "LIABILITY",
      subCategory: "PAYABLE",
      code: "2100",
      displayName: `${supplierName} – Supplier Payable`,
    });

  const newLines: ErpJournalLine[] = [];
  const addLine = (
    accountId: string,
    accountName: string,
    debit: number,
    credit: number,
    description: string
  ) => {
    newLines.push({
      id: `jl_${editTxnId}_${newLines.length + 1}`,
      journalEntryId: jeId,
      accountId,
      accountName,
      debit,
      credit,
      description,
      lineIndex: newLines.length,
    });
  };

  // 1. Stone Supplier Payable adjustment (freight must NEVER be added to stone supplier payable)
  if (Math.abs(stoneAmountDiff) > 0.001) {
    const isStoneIncrease = stoneAmountDiff > 0;
    addLine(
      supplierAcc.id,
      supplierAcc.name,
      isStoneIncrease ? 0 : Math.abs(stoneAmountDiff),
      isStoneIncrease ? Math.abs(stoneAmountDiff) : 0,
      `Stone Payable adjustment for Block #${block.blockNumber} weight edit (Excl. Freight)`
    );
  }

  // 2. Freight Ledger / Expense & Settlement adjustment
  let directCashFreightDelta = 0;
  const defaultCashAccId =
    (origPurchaseTxn?.targetCashAccountId && origPurchaseTxn.targetCashAccountId.trim().length > 0
      ? origPurchaseTxn.targetCashAccountId
      : null) ??
    (existingFreightTxn?.cashAccountId && existingFreightTxn.cashAccountId.trim().length > 0
      ? existingFreightTxn.cashAccountId
      : null) ??
    (origPurchaseTxn?.cashAccountId && origPurchaseTxn.cashAccountId.trim().length > 0
      ? origPurchaseTxn.cashAccountId
      : null) ??
    "acc_cash_muhammad";
  const defaultCashAccName =
    nextAccounts.find((a) => a.id === defaultCashAccId)?.name ?? "Cash/Bank Account";

  if (Math.abs(freightDiff) > 0.001) {
    const absFreight = Math.abs(freightDiff);
    if (useExpensedFreightMode) {
      const expFrtAcc = ensureSystemAccount({
        id: "acc_exp_freight",
        code: "5210",
        name: "Freight & Transportation Expense",
        category: "EXPENSE",
        subCategory: "FREIGHT",
        partyType: null,
        isSystem: true,
        isActive: true,
        openingBalance: 0,
        version: 1,
        idempotencyKey: "sys_acc_exp_freight",
      });
      const isFrtIncrease = freightDiff > 0;
      addLine(
        expFrtAcc.id,
        expFrtAcc.name,
        isFrtIncrease ? absFreight : 0,
        isFrtIncrease ? 0 : absFreight,
        `Freight Expense adjustment for Block #${block.blockNumber}`
      );
      addLine(
        defaultCashAccId,
        defaultCashAccName,
        isFrtIncrease ? 0 : absFreight,
        isFrtIncrease ? absFreight : 0,
        `Freight cash adjustment for Block #${block.blockNumber}`
      );
    } else {
      const origJe = origPurchaseTxn
        ? snapshot.journalEntries.find((je) => je.transactionId === origPurchaseTxn.id)
        : undefined;
      const origLines = origJe
        ? snapshot.journalLines.filter((jl) => jl.journalEntryId === origJe.id)
        : [];
      const origFreightPayable = origLines
        .filter((jl) => jl.accountId === "acc_freight_payable")
        .reduce((s, jl) => s + (jl.credit - jl.debit), 0);
      const hasOrigFreightPayable = origFreightPayable > 0.01;

      if (!hasOrigFreightPayable) {
        // Immediate freight policy: adjust Cash/Bank directly, never create Freight Payable
        if (freightDiff > 0) {
          directCashFreightDelta = freightDiff;
          addLine(
            defaultCashAccId,
            defaultCashAccName,
            0,
            freightDiff,
            `Additional freight paid from ${defaultCashAccName} for Block #${block.blockNumber}`
          );
        } else {
          directCashFreightDelta = -absFreight;
          addLine(
            defaultCashAccId,
            defaultCashAccName,
            absFreight,
            0,
            `Freight cash reduction refund/adjustment for Block #${block.blockNumber}`
          );
        }
      } else {
        // Legacy historical block that already had acc_freight_payable on file
        const freightPayableAcc = ensureSystemAccount({
          id: "acc_freight_payable",
          code: "2150",
          name: "Freight & Transport Payable",
          category: "LIABILITY",
          subCategory: "PAYABLE",
          partyType: "FREIGHT_VENDOR",
          isSystem: false,
          isActive: true,
          openingBalance: 0,
          version: 1,
          idempotencyKey: "sys_acc_freight_payable",
        });

        if (freightDiff > 0) {
          addLine(
            freightPayableAcc.id,
            freightPayableAcc.name,
            0,
            freightDiff,
            `Freight Payable increase for Block #${block.blockNumber} (Excl. Stone Supplier)`
          );
        } else {
          const currentTotalFreightPayable = Math.max(
            0,
            snapshot.journalLines
              .filter((jl) => jl.accountId === "acc_freight_payable")
              .reduce((s, jl) => s + (jl.credit - jl.debit), 0)
          );
          if (currentTotalFreightPayable >= absFreight - 0.01) {
            addLine(
              freightPayableAcc.id,
              freightPayableAcc.name,
              absFreight,
              0,
              `Freight Payable reduction for Block #${block.blockNumber}`
            );
          } else {
            if (currentTotalFreightPayable > 0.01) {
              addLine(
                freightPayableAcc.id,
                freightPayableAcc.name,
                currentTotalFreightPayable,
                0,
                `Freight Payable reduction for Block #${block.blockNumber}`
              );
            }
            const cashRefund = Math.max(0, absFreight - currentTotalFreightPayable);
            if (cashRefund > 0.001) {
              directCashFreightDelta = -cashRefund;
              addLine(
                defaultCashAccId,
                defaultCashAccName,
                cashRefund,
                0,
                `Freight cash adjustment for Block #${block.blockNumber}`
              );
            }
          }
        }
      }
    }
  }

  // 3. Active Cutting Records & Cutting WIP / Cutter Payable adjustments
  let totalCuttingCostDiff = 0;
  const cuttingTxnUpdates = new Map<string, { amount: number; weightTons: number; paidAmount: number; paymentStatus: string }>();
  const updatedCuttingRecords: ErpCuttingRecord[] = snapshot.cuttingRecords.map((cr) => {
    if (
      cr.blockNumber.trim().toUpperCase() !== normBlock ||
      cr.status.toUpperCase() === "REVERSED" ||
      cr.status.toUpperCase() === "COMPLETED" ||
      Math.abs(weightDiff) <= 0.0001
    ) {
      return cr;
    }

    const newDispatchWeight =
      (oldWeight > 0 && Math.abs(cr.dispatchWeightTons - oldWeight) < 0.01) || cr.dispatchWeightTons <= 0
        ? newWeightTons
        : Math.max(0.01, cr.dispatchWeightTons + weightDiff);
    const ratePerTonCut = cr.cuttingRatePerTon ?? 0;
    const addtl =
      (cr.bladeCharges ?? 0) +
      (cr.laborCharges ?? 0) +
      (cr.loadingUnloadingCharges ?? 0) +
      (cr.transportCharges ?? 0);
    const newCutterCharges = newDispatchWeight * ratePerTonCut;
    const newCrTotalCost = newCutterCharges + addtl;
    const crDiff = newCrTotalCost - (cr.totalCuttingCost ?? 0);
    totalCuttingCostDiff += crDiff;

    const clampedPaid = Math.min(cr.paidAmount ?? 0, newCrTotalCost);
    const cutPayStatus =
      newCrTotalCost <= 0
        ? "PAID"
        : clampedPaid >= newCrTotalCost - 0.01
          ? "PAID"
          : clampedPaid > 0.01
            ? "PARTIALLY_PAID"
            : "UNPAID";
    cuttingTxnUpdates.set(`TXN-${cr.id}`, {
      amount: newCrTotalCost,
      weightTons: newDispatchWeight,
      paidAmount: clampedPaid,
      paymentStatus: cutPayStatus,
    });

    if (Math.abs(crDiff) > 0.001) {
      const cutterName = cr.cutterName.trim() || "Cutting Company";
      const cutterAcc =
        nextAccounts.find(
          (a) =>
            (a.partyType === "CUTTING_COMPANY" || a.id.startsWith("acc_cutter_")) &&
            a.name.toLowerCase().includes(cutterName.toLowerCase())
        ) ??
        getOrCreateAccountInList(nextAccounts, {
          idPrefix: "acc_cutter_",
          partyName: cutterName,
          partyType: "CUTTING_COMPANY",
          category: "LIABILITY",
          subCategory: "PAYABLE",
          code: "2120",
          displayName: `${cutterName} – Cutting Payable`,
        });
      const isCutIncrease = crDiff > 0;
      addLine(
        cutterAcc.id,
        cutterAcc.name,
        isCutIncrease ? 0 : Math.abs(crDiff),
        isCutIncrease ? Math.abs(crDiff) : 0,
        `Cutter Payable weight adjustment for Block #${block.blockNumber}`
      );
    }

    return {
      ...cr,
      dispatchWeightTons: newDispatchWeight,
      cutterCharges: newCutterCharges,
      totalCuttingCost: newCrTotalCost,
      paidAmount: clampedPaid,
    };
  });

  const oldBlockCuttingCost = block.cuttingCost ?? 0;
  const newBlockCuttingCost = Math.max(0, oldBlockCuttingCost + totalCuttingCostDiff);

  // 4. Inventory / Cutting WIP / Finished Slab Cost Valuation & COGS adjustment
  const blockSlabs = snapshot.finishedSlabs.filter(
    (s) => s.blockNumber.trim().toUpperCase() === normBlock && s.status.toUpperCase() !== "REVERSED"
  );
  const newTotalProductionCost =
    newBlockCuttingCost > 0 || blockSlabs.length > 0
      ? newLandedCost + newBlockCuttingCost
      : (block.totalProductionCost ?? 0);
  const capitalizedProdCost =
    newBlockCuttingCost > 0 || blockSlabs.length > 0
      ? (useExpensedFreightMode ? actualNewPurchaseAmount : newLandedCost) + newBlockCuttingCost
      : 0;
  const totalProducedSqft = blockSlabs.reduce((s, sl) => s + sl.totalSqft, 0);
  const newCostPerSqft =
    totalProducedSqft > 0 ? capitalizedProdCost / totalProducedSqft : (block.costPerSqft ?? 0);

  const capitalizedLandedDelta = useExpensedFreightMode ? stoneAmountDiff : landedCostDiff;
  let updatedFinishedSlabs = snapshot.finishedSlabs;

  if (blockSlabs.length > 0 && totalProducedSqft > 0) {
    updatedFinishedSlabs = snapshot.finishedSlabs.map((slab) =>
      slab.blockNumber.trim().toUpperCase() === normBlock && slab.status.toUpperCase() !== "REVERSED"
        ? {
            ...slab,
            costPerSqft: newCostPerSqft,
            totalValuation: slab.availableSqft * newCostPerSqft,
          }
        : slab
    );
    const totalSlabDelta = capitalizedLandedDelta + totalCuttingCostDiff;
    if (Math.abs(totalSlabDelta) > 0.001) {
      const totalSoldSqft = blockSlabs.reduce((s, sl) => s + sl.soldSqft, 0);
      const soldRatio = Math.min(1, Math.max(0, totalSoldSqft / totalProducedSqft));
      const soldPortion = totalSlabDelta * soldRatio;
      const unsoldPortion = totalSlabDelta - soldPortion;

      if (Math.abs(unsoldPortion) > 0.001) {
        const invSlabsAcc = ensureSystemAccount({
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
        addLine(
          invSlabsAcc.id,
          invSlabsAcc.name,
          unsoldPortion > 0 ? unsoldPortion : 0,
          unsoldPortion < 0 ? Math.abs(unsoldPortion) : 0,
          `Slab inventory valuation adjustment for Block #${block.blockNumber}`
        );
      }
      if (Math.abs(soldPortion) > 0.001) {
        const cogsStoneAcc = ensureSystemAccount({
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
        addLine(
          cogsStoneAcc.id,
          cogsStoneAcc.name,
          soldPortion > 0 ? soldPortion : 0,
          soldPortion < 0 ? Math.abs(soldPortion) : 0,
          `Sold slab COGS adjustment for Block #${block.blockNumber}`
        );
      }
    }
  } else {
    if (Math.abs(capitalizedLandedDelta) > 0.001) {
      const isInvIncrease = capitalizedLandedDelta > 0;
      addLine(
        "acc_inv_raw_blocks",
        "Raw Block Inventory",
        isInvIncrease ? Math.abs(capitalizedLandedDelta) : 0,
        isInvIncrease ? 0 : Math.abs(capitalizedLandedDelta),
        `Raw Block Inventory weight/freight adjustment for Block #${block.blockNumber}`
      );
    }
    if (Math.abs(totalCuttingCostDiff) > 0.001) {
      const wipAcc = ensureSystemAccount({
        id: "acc_cogs_cutting",
        code: "5020",
        name: "Cutting Charges",
        category: "COGS",
        subCategory: "CUTTING_EXPENSE",
        partyType: null,
        isSystem: true,
        isActive: true,
        openingBalance: 0,
        version: 1,
        idempotencyKey: "sys_acc_cogs_cutting",
      });
      const isWipIncrease = totalCuttingCostDiff > 0;
      addLine(
        wipAcc.id,
        wipAcc.name,
        isWipIncrease ? Math.abs(totalCuttingCostDiff) : 0,
        isWipIncrease ? 0 : Math.abs(totalCuttingCostDiff),
        `Cutting WIP valuation adjustment for Block #${block.blockNumber}`
      );
    }
  }

  // Balance rounding residual if needed
  if (newLines.length > 0) {
    const totD = newLines.reduce((s, l) => s + l.debit, 0);
    const totC = newLines.reduce((s, l) => s + l.credit, 0);
    const imbalance = totD - totC;
    if (Math.abs(imbalance) >= 0.005) {
      const suspAcc = ensureSystemAccount({
        id: "acc_suspense",
        code: "9999",
        name: "Suspense & Rounding",
        category: "EXPENSE",
        subCategory: "OTHER",
        partyType: null,
        isSystem: true,
        isActive: true,
        openingBalance: 0,
        version: 1,
        idempotencyKey: "sys_acc_suspense",
      });
      addLine(
        suspAcc.id,
        suspAcc.name,
        imbalance < 0 ? Math.abs(imbalance) : 0,
        imbalance > 0 ? imbalance : 0,
        "Rounding balance adjustment"
      );
    }
  }

  // 5. Update original Purchase, Finalized Purchase, Freight, & Cutting transactions
  let updatedTransactions = snapshot.transactions.map((t) => {
    const cutUpd = cuttingTxnUpdates.get(t.id);
    if (cutUpd) {
      const nextV = Math.max(1, t.version) + 1;
      return {
        ...t,
        amount: cutUpd.amount,
        weightTons: cutUpd.weightTons,
        paidAmount: cutUpd.paidAmount,
        paymentStatus: cutUpd.paymentStatus,
        version: nextV,
        idempotencyKey: `web_edit_cut_${t.id}_v${nextV}`,
      };
    }

    if (origPurchaseTxn && t.id === origPurchaseTxn.id) {
      const nextV = Math.max(1, t.version) + 1;
      if (isPendingRate || finTxn != null) {
        return {
          ...t,
          weightTons: newWeightTons,
          freightAmount: newFreightCost,
          amount: newFreightCost,
          paidAmount: newFreightCost,
          paymentStatus: newFreightCost > 0 ? "PAID" : "UNPAID",
          version: nextV,
          idempotencyKey: `web_edit_orig_${t.id}_v${nextV}`,
        };
      } else {
        const origPaid = t.paidAmount ?? 0;
        const adjustedPaid = Math.min(newLandedCost, Math.max(0, origPaid + directCashFreightDelta));
        const payStatus =
          newLandedCost <= 0
            ? "PAID"
            : adjustedPaid >= newLandedCost - 0.01
              ? "PAID"
              : adjustedPaid > 0.01
                ? "PARTIALLY_PAID"
                : "UNPAID";
        return {
          ...t,
          weightTons: newWeightTons,
          freightAmount: newFreightCost,
          amount: newLandedCost,
          paidAmount: adjustedPaid,
          paymentStatus: payStatus,
          purchaseStatus: "REVISED",
          version: nextV,
          idempotencyKey: `web_edit_orig_${t.id}_v${nextV}`,
        };
      }
    }

    if (finTxn && t.id === finTxn.id) {
      const nextV = Math.max(1, t.version) + 1;
      const origFinPaid = Math.min(t.paidAmount ?? 0, actualNewPurchaseAmount);
      const finPayStatus =
        actualNewPurchaseAmount <= 0
          ? "PAID"
          : origFinPaid >= actualNewPurchaseAmount - 0.01
            ? "PAID"
            : origFinPaid > 0.01
              ? "PARTIALLY_PAID"
              : "UNPAID";
      return {
        ...t,
        weightTons: newWeightTons,
        amount: actualNewPurchaseAmount,
        paidAmount: origFinPaid,
        paymentStatus: finPayStatus,
        purchaseStatus: "REVISED",
        version: nextV,
        idempotencyKey: `web_edit_fin_${t.id}_v${nextV}`,
      };
    }

    if (existingFreightTxn && t.id === existingFreightTxn.id && useExpensedFreightMode) {
      const nextV = Math.max(1, t.version) + 1;
      return {
        ...t,
        weightTons: newWeightTons,
        amount: newFreightCost,
        freightAmount: newFreightCost,
        paidAmount: newFreightCost,
        paymentStatus: newFreightCost > 0 ? "PAID" : "UNPAID",
        version: nextV,
        idempotencyKey: `web_edit_frt_${t.id}_v${nextV}`,
      };
    }

    return t;
  });

  if (useExpensedFreightMode && !existingFreightTxn && newFreightCost > 0) {
    const newFrtTxn: ErpTransaction = {
      id: linkedFreightTxnId,
      date: origPurchaseTxn?.date ?? block.purchaseDate,
      dateString: origPurchaseTxn?.dateString ?? block.purchaseDateString,
      type: "FREIGHT",
      partyName: block.supplierName,
      description: `Freight Paid for Pending Block #${normBlock}`,
      amount: newFreightCost,
      paymentMethod: "Cash",
      cashAccountId: defaultCashAccId,
      targetCashAccountId: null,
      stoneColor: block.stoneColor,
      blockNumber: normBlock,
      slabId: null,
      vehicleNumber: block.vehicleNumber,
      weightTons: newWeightTons,
      ratePerTon: null,
      squareFeet: null,
      ratePerSqft: null,
      freightAmount: newFreightCost,
      paidAmount: newFreightCost,
      notes: null,
      createdAt: now,
      isReversed: false,
      reversalOfTxnId: null,
      invoiceNumber: linkedFreightTxnId,
      saleCategory: null,
      parentInvoiceId: origPurchaseTxn?.id ?? null,
      paymentStatus: "PAID",
      purchaseStatus: "FINALIZED",
      version: 1,
      idempotencyKey: `web_frt_${linkedFreightTxnId}`,
    };
    updatedTransactions = [newFrtTxn, ...updatedTransactions];
  }

  // 6. History-preserving STOCK_ADJUSTMENT transaction + balanced journal entry
  const editTxn: ErpTransaction = {
    id: editTxnId,
    date: now,
    dateString: dateStr,
    type: "STOCK_ADJUSTMENT",
    partyName: block.supplierName,
    description: editDesc,
    amount: Math.abs(landedCostDiff),
    paymentMethod: "Credit",
    cashAccountId: "acc_cash_muhammad",
    targetCashAccountId: null,
    stoneColor: block.stoneColor,
    blockNumber: block.blockNumber,
    slabId: null,
    vehicleNumber: block.vehicleNumber,
    weightTons: newWeightTons,
    ratePerTon: rate,
    squareFeet: null,
    ratePerSqft: null,
    freightAmount: newFreightCost,
    paidAmount: 0,
    notes: safeReason,
    createdAt: now,
    isReversed: false,
    reversalOfTxnId: null,
    invoiceNumber: editTxnId,
    saleCategory: null,
    parentInvoiceId: null,
    paymentStatus: Math.abs(landedCostDiff) < 0.01 ? "PAID" : "UNPAID",
    purchaseStatus: "REVISED",
    version: 1,
    idempotencyKey: `web_idemp_${editTxnId}`,
  };

  const nextJournalEntries =
    newLines.length > 0
      ? [
          {
            id: jeId,
            transactionId: editTxnId,
            date: now,
            reference: block.blockNumber,
            description: editDesc,
            version: 1,
            idempotencyKey: `web_je_${editTxnId}`,
          } satisfies ErpJournalEntry,
          ...snapshot.journalEntries,
        ]
      : snapshot.journalEntries;

  // 7. Update RawBlock + auditHistoryJson & AuditLog
  let parsedHistory: unknown[] = [];
  try {
    const parsed = JSON.parse(block.auditHistoryJson || "[]");
    if (Array.isArray(parsed)) parsedHistory = parsed;
  } catch {
    parsedHistory = [];
  }
  parsedHistory.push({
    date: dateStr,
    type: "WEIGHT_FREIGHT_EDIT",
    oldWeight,
    newWeight: newWeightTons,
    oldFreight,
    newFreight: newFreightCost,
    oldCuttingCost: oldBlockCuttingCost,
    newCuttingCost: newBlockCuttingCost,
    reason: safeReason,
  });

  const updatedRawBlocks = snapshot.rawBlocks.map((b) =>
    b.blockNumber.trim().toUpperCase() === normBlock
      ? {
          ...b,
          weightTons: newWeightTons,
          freightCost: newFreightCost,
          purchaseCost: actualNewPurchaseAmount,
          totalLandedCost: newLandedCost,
          cuttingCost: newBlockCuttingCost,
          totalProductionCost: newTotalProductionCost,
          costPerSqft: newCostPerSqft,
          purchaseStatus: isPendingRate ? "PENDING_RATE" : "REVISED",
          auditHistoryJson: JSON.stringify(parsedHistory),
        }
      : b
  );

  const auditLogEntry: ErpAuditLog = {
    id: `AUD-EDIT-${normBlock}-${now}`,
    timestamp: now,
    action: "BLOCK_WEIGHT_FREIGHT_EDITED",
    details: `Edited block #${block.blockNumber}: Weight ${oldWeight} -> ${newWeightTons} tons, Freight Rs. ${oldFreight} -> Rs. ${newFreightCost}, Landed Rs. ${oldLandedCost} -> Rs. ${newLandedCost}, Cutting WIP Rs. ${oldBlockCuttingCost} -> Rs. ${newBlockCuttingCost}. Reason: ${safeReason}`,
  };

  return {
    ...snapshot,
    loadedAt: now,
    accounts: nextAccounts,
    rawBlocks: updatedRawBlocks,
    cuttingRecords: updatedCuttingRecords,
    finishedSlabs: updatedFinishedSlabs,
    transactions: [editTxn, ...updatedTransactions],
    journalEntries: nextJournalEntries,
    journalLines: [...snapshot.journalLines, ...newLines],
    auditLogs: [auditLogEntry, ...snapshot.auditLogs],
  };
}

