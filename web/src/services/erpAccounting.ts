import type {
  BalanceSheetReport,
  CategoryExpenseItem,
  CuttingCompanySummary,
  DashboardSummary,
  ErpAccount,
  ErpCuttingRecord,
  ErpFinishedSlab,
  ErpJournalEntry,
  ErpJournalLine,
  ErpRawBlock,
  ErpTransaction,
  LedgerReport,
  LedgerStatementItem,
  MonthlyTrendItem,
  NamedAmountItem,
  PartySummary,
  ProfitAndLossReport,
  StoneColorBreakdown,
  TrialBalanceRow,
} from "../types/erp";

const MONTH_NAMES_SHORT = [
  "Jan",
  "Feb",
  "Mar",
  "Apr",
  "May",
  "Jun",
  "Jul",
  "Aug",
  "Sep",
  "Oct",
  "Nov",
  "Dec",
] as const;

export function formatPkr(amount: number | null | undefined): string {
  if (amount === null || amount === undefined || Number.isNaN(amount)) {
    return "—";
  }
  return `Rs. ${amount.toLocaleString("en-US", {
    minimumFractionDigits: 0,
    maximumFractionDigits: 2,
  })}`;
}

export function formatNumber(value: number | null | undefined, decimals = 2): string {
  if (value === null || value === undefined || Number.isNaN(value)) {
    return "—";
  }
  return value.toLocaleString("en-US", {
    minimumFractionDigits: decimals,
    maximumFractionDigits: decimals,
  });
}

export function formatEpochDate(epochMs: number | null | undefined): string {
  if (!epochMs || !Number.isFinite(epochMs) || epochMs <= 0) return "—";
  const d = new Date(epochMs);
  if (Number.isNaN(d.getTime())) return "—";
  const y = d.getFullYear();
  const m = String(d.getMonth() + 1).padStart(2, "0");
  const day = String(d.getDate()).padStart(2, "0");
  return `${y}-${m}-${day}`;
}

function formatMonthKey(epochMs: number): string {
  const d = new Date(epochMs);
  if (Number.isNaN(d.getTime())) return "Unknown";
  const y = d.getFullYear();
  const m = String(d.getMonth() + 1).padStart(2, "0");
  return `${y}-${m}`;
}

function formatMonthLabel(monthKey: string): string {
  const parts = monthKey.split("-");
  if (parts.length !== 2) return monthKey;
  const year = parts[0];
  const monthIdx = Number(parts[1]) - 1;
  const shortName = MONTH_NAMES_SHORT[monthIdx];
  if (!shortName || !year) return monthKey;
  return `${shortName} ${year}`;
}

export function isActiveTransaction(txn: ErpTransaction): boolean {
  return (
    !txn.isReversed &&
    (!txn.reversalOfTxnId || txn.reversalOfTxnId.trim().length === 0) &&
    !txn.id.startsWith("REV-")
  );
}

/**
 * Mirrors SalzaRepository.dashboardSummary exactly.
 */
export function computeDashboardSummary(
  accounts: readonly ErpAccount[],
  transactions: readonly ErpTransaction[],
  journalLines: readonly ErpJournalLine[],
  rawBlocks: readonly ErpRawBlock[],
  finishedSlabs: readonly ErpFinishedSlab[]
): DashboardSummary {
  let totalSales = 0;
  let rawBlockSales = 0;
  let slabSales = 0;
  let otherIncome = 0;
  let rawBlockCOGS = 0;
  let slabCOGS = 0;
  let expenses = 0;
  let cutting = 0;

  const accountsMap = new Map<string, ErpAccount>();
  for (const acc of accounts) {
    accountsMap.set(acc.id, acc);
  }

  for (const l of journalLines) {
    if (l.accountId === "acc_rev_sales") {
      const amt = l.credit - l.debit;
      totalSales += amt;
      slabSales += amt;
    } else if (l.accountId === "acc_rev_raw_blocks") {
      const amt = l.credit - l.debit;
      totalSales += amt;
      rawBlockSales += amt;
    } else if (l.accountId === "acc_rev_other") {
      otherIncome += l.credit - l.debit;
    } else if (l.accountId === "acc_cogs_stone") {
      slabCOGS += l.debit - l.credit;
    } else if (l.accountId === "acc_cogs_raw_blocks") {
      rawBlockCOGS += l.debit - l.credit;
    } else if (l.accountId === "acc_cogs_cutting") {
      cutting += l.debit - l.credit;
    } else if (
      l.accountId.startsWith("acc_exp_") ||
      accountsMap.get(l.accountId)?.category === "EXPENSE"
    ) {
      expenses += l.debit - l.credit;
    }
  }

  const cashBankAccounts = new Map<string, ErpAccount>();
  for (const acc of accounts) {
    if (
      acc.isActive &&
      acc.category === "ASSET" &&
      (acc.subCategory === "CASH" ||
        acc.subCategory === "BANK" ||
        acc.partyType === "CASH_HOLDER")
    ) {
      cashBankAccounts.set(acc.id, acc);
    }
  }

  let muhammadCash = cashBankAccounts.get("acc_cash_muhammad")?.openingBalance ?? 0;
  let salmanCash = cashBankAccounts.get("acc_cash_salman")?.openingBalance ?? 0;
  const cashAccountBalances = new Map<string, number>();
  for (const [id, acc] of cashBankAccounts.entries()) {
    cashAccountBalances.set(id, acc.openingBalance);
  }

  let receivables = 0;
  let payables = 0;

  for (const l of journalLines) {
    if (l.accountId === "acc_cash_muhammad") {
      muhammadCash += l.debit - l.credit;
      cashAccountBalances.set(
        l.accountId,
        (cashAccountBalances.get(l.accountId) ?? 0) + (l.debit - l.credit)
      );
    } else if (l.accountId === "acc_cash_salman") {
      salmanCash += l.debit - l.credit;
      cashAccountBalances.set(
        l.accountId,
        (cashAccountBalances.get(l.accountId) ?? 0) + (l.debit - l.credit)
      );
    } else if (
      cashBankAccounts.has(l.accountId) ||
      ((l.accountId.startsWith("acc_cash_") || l.accountId.startsWith("acc_bank_")) &&
        (!accountsMap.has(l.accountId) || accountsMap.get(l.accountId)?.category === "ASSET"))
    ) {
      cashAccountBalances.set(
        l.accountId,
        (cashAccountBalances.get(l.accountId) ?? 0) + (l.debit - l.credit)
      );
    } else if (l.accountId.startsWith("acc_cust_")) {
      receivables += l.debit - l.credit;
    } else if (
      l.accountId.startsWith("acc_supp_") ||
      l.accountId.startsWith("acc_cutter_") ||
      l.accountId === "acc_freight_payable"
    ) {
      payables += l.credit - l.debit;
    }
  }

  let totalCash = 0;
  for (const val of cashAccountBalances.values()) {
    totalCash += val;
  }

  const rawBlockProfit = rawBlockSales - rawBlockCOGS;
  const slabProfit = slabSales - slabCOGS;
  const grossProfit = rawBlockProfit + slabProfit;
  const netProfit = grossProfit + otherIncome - expenses;

  const availableBlocks = rawBlocks.filter(
    (b) => b.cuttingStatus === "RAW" && b.purchaseStatus !== "REVERSED"
  );
  const processingBlocks = rawBlocks.filter(
    (b) =>
      (b.cuttingStatus === "PROCESSING" || b.cuttingStatus === "IN_CUTTING") &&
      b.purchaseStatus !== "REVERSED"
  );

  const rawStockVal = availableBlocks.reduce((sum, b) => sum + (b.totalLandedCost ?? 0), 0);
  const rawWeight = availableBlocks.reduce((sum, b) => sum + b.weightTons, 0);
  const rawCount = availableBlocks.length;

  const activeSlabs = finishedSlabs.filter((s) => s.status !== "REVERSED");
  const slabStockVal = activeSlabs.reduce(
    (sum, s) => sum + s.availableSqft * (s.costPerSqft ?? 0),
    0
  );
  const slabAvailableSqft = activeSlabs.reduce((sum, s) => sum + s.availableSqft, 0);

  const activeTxns = transactions.filter(isActiveTransaction);
  const purchases = activeTxns
    .filter(
      (t) =>
        t.type === "PURCHASE" &&
        t.purchaseStatus !== "PENDING_RATE" &&
        t.purchaseStatus !== "FINALIZED_LATER"
    )
    .reduce((sum, t) => sum + t.amount, 0);

  const pendingBlocks = rawBlocks.filter(
    (b) => b.purchaseStatus === "PENDING_RATE" && b.cuttingStatus !== "REVERSED"
  );
  const pendingFreightTotal = pendingBlocks.reduce((sum, b) => sum + (b.freightCost ?? 0), 0);

  const hasProvValuation = pendingBlocks.some(
    (b) =>
      b.cuttingStatus === "RAW" ||
      b.cuttingStatus === "PROCESSING" ||
      b.cuttingStatus === "IN_CUTTING" ||
      finishedSlabs.some(
        (s) =>
          s.blockNumber.toLowerCase() === b.blockNumber.toLowerCase() &&
          s.availableSqft > 0.01
      )
  );

  const hasProvProfitLoss = pendingBlocks.some(
    (b) =>
      b.cuttingStatus === "SOLD_RAW" ||
      finishedSlabs.some(
        (s) =>
          s.blockNumber.toLowerCase() === b.blockNumber.toLowerCase() &&
          s.soldSqft > 0.01
      )
  );

  return {
    totalSales: Math.max(0, totalSales),
    totalPurchases: purchases,
    totalExpenses: Math.max(0, expenses),
    grossProfit,
    netProfit,
    cashInHand: totalCash,
    muhammadCash,
    salmanCash,
    totalReceivables: Math.max(0, receivables),
    totalPayables: Math.max(0, payables),
    rawBlockStockValue: rawStockVal,
    rawBlockCount: rawCount,
    rawBlockWeightTons: rawWeight,
    rawBlocksInCuttingCount: processingBlocks.length,
    rawBlocksInCuttingWeight: processingBlocks.reduce((sum, b) => sum + b.weightTons, 0),
    finishedSlabStockValue: slabStockVal,
    availableSlabsSqft: slabAvailableSqft,
    cuttingChargesTotal: cutting,
    rawBlockTradingProfit: rawBlockProfit,
    finishedSlabTradingProfit: slabProfit,
    pendingRateBlocksCount: pendingBlocks.length,
    pendingRateFreightTotal: pendingFreightTotal,
    hasProvisionalValuation: hasProvValuation,
    hasProvisionalProfitLoss: hasProvProfitLoss,
    activeTransactionCount: activeTxns.length,
  };
}

/**
 * Mirrors SalzaRepository.getLedgerReport.
 */
export function computeLedgerReport(
  accountId: string,
  accounts: readonly ErpAccount[],
  journalEntries: readonly ErpJournalEntry[],
  journalLines: readonly ErpJournalLine[]
): LedgerReport {
  const account = accounts.find((a) => a.id === accountId);
  const entryMap = new Map<string, ErpJournalEntry>();
  for (const je of journalEntries) {
    entryMap.set(je.id, je);
  }

  const lines = journalLines
    .filter((l) => l.accountId === accountId)
    .slice()
    .sort((a, b) => {
      const dateA = entryMap.get(a.journalEntryId)?.date ?? 0;
      const dateB = entryMap.get(b.journalEntryId)?.date ?? 0;
      if (dateA !== dateB) return dateA - dateB;
      return a.lineIndex - b.lineIndex;
    });

  const accName = account?.name ?? accountId;
  const accCategory = account?.category ?? "ASSET";
  const openingBalance = account?.openingBalance ?? 0;

  let runningBalance = openingBalance;
  let totalDebit = 0;
  let totalCredit = 0;
  const items: LedgerStatementItem[] = [];

  for (const line of lines) {
    const entry = entryMap.get(line.journalEntryId);
    const dateStr = entry ? formatEpochDate(entry.date) : "-";
    const ref = entry?.reference || line.journalEntryId;

    totalDebit += line.debit;
    totalCredit += line.credit;

    if (accCategory === "ASSET" || accCategory === "EXPENSE" || accCategory === "COGS") {
      runningBalance += line.debit - line.credit;
    } else {
      runningBalance += line.credit - line.debit;
    }

    items.push({
      date: dateStr,
      reference: ref,
      description: line.description,
      debit: line.debit,
      credit: line.credit,
      balance: runningBalance,
    });
  }

  return {
    accountId,
    accountName: accName,
    accountCategory: accCategory,
    openingBalance,
    items,
    totalDebit,
    totalCredit,
    closingBalance: runningBalance,
  };
}

/**
 * Mirrors SalzaRepository.getConsolidatedExpenseLedgerReport.
 */
export function computeConsolidatedExpenseLedgerReport(
  accounts: readonly ErpAccount[],
  journalEntries: readonly ErpJournalEntry[],
  journalLines: readonly ErpJournalLine[]
): LedgerReport {
  const expenseAccounts = accounts.filter(
    (a) => a.category === "EXPENSE" || a.id.startsWith("acc_exp_")
  );
  const expenseIds = new Set(expenseAccounts.map((a) => a.id));
  const accMap = new Map(accounts.map((a) => [a.id, a]));
  const entryMap = new Map(journalEntries.map((je) => [je.id, je]));

  const lines = journalLines
    .filter((l) => expenseIds.has(l.accountId))
    .slice()
    .sort((a, b) => {
      const dateA = entryMap.get(a.journalEntryId)?.date ?? 0;
      const dateB = entryMap.get(b.journalEntryId)?.date ?? 0;
      if (dateA !== dateB) return dateA - dateB;
      return a.lineIndex - b.lineIndex;
    });

  const openingBal = expenseAccounts.reduce((s, a) => s + a.openingBalance, 0);
  let runningBalance = openingBal;
  let totalDebit = 0;
  let totalCredit = 0;
  const items: LedgerStatementItem[] = [];

  for (const line of lines) {
    const entry = entryMap.get(line.journalEntryId);
    const dateStr = entry ? formatEpochDate(entry.date) : "-";
    const ref = entry?.reference?.trim() ? entry.reference : entry?.transactionId ?? line.journalEntryId;
    const accLabel = accMap.get(line.accountId)?.name ?? line.accountName;

    totalDebit += line.debit;
    totalCredit += line.credit;
    runningBalance += line.debit - line.credit;

    items.push({
      date: dateStr,
      reference: ref,
      description: `[${accLabel}] ${line.description}`,
      debit: line.debit,
      credit: line.credit,
      balance: runningBalance,
    });
  }

  return {
    accountId: "CONSOLIDATED_EXPENSES",
    accountName: "Expense Ledger (All Operating & Freight)",
    accountCategory: "EXPENSE",
    openingBalance: openingBal,
    items,
    totalDebit,
    totalCredit,
    closingBalance: runningBalance,
  };
}

/**
 * Mirrors SalzaRepository.getGeneralLedgerReport.
 */
export function computeGeneralLedgerReport(
  accounts: readonly ErpAccount[],
  journalEntries: readonly ErpJournalEntry[],
  journalLines: readonly ErpJournalLine[]
): LedgerReport {
  const accMap = new Map(accounts.map((a) => [a.id, a]));
  const entryMap = new Map(journalEntries.map((je) => [je.id, je]));

  const lines = journalLines.slice().sort((a, b) => {
    const dateA = entryMap.get(a.journalEntryId)?.date ?? 0;
    const dateB = entryMap.get(b.journalEntryId)?.date ?? 0;
    if (dateA !== dateB) return dateA - dateB;
    return a.lineIndex - b.lineIndex;
  });

  const openingNet = accounts.reduce((sum, acc) => {
    const isDebitNormal =
      acc.category === "ASSET" || acc.category === "EXPENSE" || acc.category === "COGS";
    return sum + (isDebitNormal ? acc.openingBalance : -acc.openingBalance);
  }, 0);

  let runningBalance = openingNet;
  let totalDebit = 0;
  let totalCredit = 0;
  const items: LedgerStatementItem[] = [];

  for (const line of lines) {
    const entry = entryMap.get(line.journalEntryId);
    const dateStr = entry ? formatEpochDate(entry.date) : "-";
    const ref = entry?.reference?.trim() ? entry.reference : entry?.transactionId ?? line.journalEntryId;
    const accLabel = accMap.get(line.accountId)?.name ?? line.accountName;

    totalDebit += line.debit;
    totalCredit += line.credit;
    runningBalance += line.debit - line.credit;

    items.push({
      date: dateStr,
      reference: ref,
      description: `[${accLabel}] ${line.description}`,
      debit: line.debit,
      credit: line.credit,
      balance: runningBalance,
    });
  }

  return {
    accountId: "GENERAL_LEDGER",
    accountName: "General Ledger (All Accounts)",
    accountCategory: "GENERAL",
    openingBalance: openingNet,
    items,
    totalDebit,
    totalCredit,
    closingBalance: runningBalance,
  };
}

/**
 * Mirrors SalzaRepository.getProfitAndLoss.
 */
export function computeProfitAndLoss(
  accounts: readonly ErpAccount[],
  journalLines: readonly ErpJournalLine[],
  rawBlocks: readonly ErpRawBlock[],
  finishedSlabs: readonly ErpFinishedSlab[]
): ProfitAndLossReport {
  const allAccounts = new Map(accounts.map((a) => [a.id, a]));

  let rawBlockSales = 0;
  let slabSales = 0;
  let otherIncome = 0;
  let rawBlockCOGS = 0;
  let slabCOGS = 0;
  let cutting = 0;
  const expenseMap = new Map<string, number>();

  for (const l of journalLines) {
    if (l.accountId === "acc_rev_sales") {
      slabSales += l.credit - l.debit;
    } else if (l.accountId === "acc_rev_raw_blocks") {
      rawBlockSales += l.credit - l.debit;
    } else if (l.accountId === "acc_rev_other") {
      otherIncome += l.credit - l.debit;
    } else if (l.accountId === "acc_cogs_stone") {
      slabCOGS += l.debit - l.credit;
    } else if (l.accountId === "acc_cogs_raw_blocks") {
      rawBlockCOGS += l.debit - l.credit;
    } else if (l.accountId === "acc_cogs_cutting") {
      cutting += l.debit - l.credit;
    } else {
      const acc = allAccounts.get(l.accountId);
      if (acc && acc.category === "EXPENSE") {
        const net = l.debit - l.credit;
        expenseMap.set(acc.name, (expenseMap.get(acc.name) ?? 0) + net);
      }
    }
  }

  const totalSales = rawBlockSales + slabSales;
  const totalRev = totalSales + otherIncome;
  const totalCOGS = rawBlockCOGS + slabCOGS;
  const rawBlockProfit = rawBlockSales - rawBlockCOGS;
  const slabProfit = slabSales - slabCOGS;
  const grossProfit = rawBlockProfit + slabProfit + otherIncome;

  const expenseItems: CategoryExpenseItem[] = Array.from(expenseMap.entries())
    .map(([categoryName, amount]) => ({ categoryName, amount }))
    .sort((a, b) => b.amount - a.amount);

  const totalExpenses = expenseItems.reduce((s, item) => s + item.amount, 0);
  const netProfit = grossProfit - totalExpenses;

  const pendingBlocks = rawBlocks.filter(
    (b) => b.purchaseStatus === "PENDING_RATE" && b.cuttingStatus !== "REVERSED"
  );
  const hasProvisionalCosts = pendingBlocks.some(
    (b) =>
      b.cuttingStatus === "SOLD_RAW" ||
      finishedSlabs.some(
        (s) => s.blockNumber.toLowerCase() === b.blockNumber.toLowerCase() && s.soldSqft > 0.01
      )
  );

  return {
    salesRevenue: totalSales,
    rawBlockSalesRevenue: rawBlockSales,
    finishedSlabSalesRevenue: slabSales,
    otherIncome,
    totalRevenue: totalRev,
    costOfGoodsSold: totalCOGS,
    rawBlockTradingCOGS: rawBlockCOGS,
    finishedSlabCOGS: slabCOGS,
    cuttingCosts: cutting,
    rawBlockTradingProfit: rawBlockProfit,
    finishedSlabTradingProfit: slabProfit,
    grossProfit,
    operatingExpenses: expenseItems,
    totalOperatingExpenses: totalExpenses,
    netProfit,
    pendingRateBlocksCount: pendingBlocks.length,
    pendingRateBlockNumbers: pendingBlocks.map((b) => b.blockNumber),
    hasProvisionalCosts,
  };
}

/**
 * Mirrors SalzaRepository.getBalanceSheet.
 */
export function computeBalanceSheet(
  accounts: readonly ErpAccount[],
  journalLines: readonly ErpJournalLine[],
  rawBlocks: readonly ErpRawBlock[],
  finishedSlabs: readonly ErpFinishedSlab[]
): BalanceSheetReport {
  const balances = new Map<string, number>();
  for (const l of journalLines) {
    const net = l.debit - l.credit;
    balances.set(l.accountId, (balances.get(l.accountId) ?? 0) + net);
  }

  const assetItems: NamedAmountItem[] = [];
  const liabilityItems: NamedAmountItem[] = [];
  const equityItems: NamedAmountItem[] = [];

  for (const acc of accounts) {
    const net = balances.get(acc.id) ?? 0;
    if (acc.category === "ASSET") {
      const bal = net + acc.openingBalance;
      if (Math.abs(bal) > 0.01) assetItems.push({ name: acc.name, amount: bal });
    } else if (acc.category === "LIABILITY") {
      const bal = -net + acc.openingBalance;
      if (Math.abs(bal) > 0.01) liabilityItems.push({ name: acc.name, amount: bal });
    } else if (acc.category === "EQUITY") {
      const bal = -net + acc.openingBalance;
      if (Math.abs(bal) > 0.01) equityItems.push({ name: acc.name, amount: bal });
    }
  }

  // Unallocated cutting charges (acc_cogs_cutting) represent active WIP on blocks in cutting
  // until cutting completes and transfers cost into Finished Slab Inventory; not closed into P&L netProfit.
  const cuttingWipAcc = accounts.find((a) => a.id === "acc_cogs_cutting");
  const cuttingWipBal =
    (balances.get("acc_cogs_cutting") ?? 0) + (cuttingWipAcc?.openingBalance ?? 0);
  if (Math.abs(cuttingWipBal) > 0.01) {
    assetItems.push({
      name: "Cutting Work-in-Progress (Unallocated)",
      amount: cuttingWipBal,
    });
  }

  const pnl = computeProfitAndLoss(accounts, journalLines, rawBlocks, finishedSlabs);
  const retainedEarnings = pnl.netProfit;
  const totalAssets = assetItems.reduce((s, x) => s + x.amount, 0);
  const totalLiabilities = liabilityItems.reduce((s, x) => s + x.amount, 0);
  const totalEquity = equityItems.reduce((s, x) => s + x.amount, 0) + retainedEarnings;

  const pendingBlocks = rawBlocks.filter(
    (b) => b.purchaseStatus === "PENDING_RATE" && b.cuttingStatus !== "REVERSED"
  );
  const hasProvisionalValuation = pendingBlocks.some(
    (b) =>
      b.cuttingStatus === "RAW" ||
      b.cuttingStatus === "PROCESSING" ||
      b.cuttingStatus === "IN_CUTTING" ||
      finishedSlabs.some(
        (s) =>
          s.blockNumber.toLowerCase() === b.blockNumber.toLowerCase() && s.availableSqft > 0.01
      )
  );

  return {
    currentAssets: assetItems,
    totalCurrentAssets: totalAssets,
    fixedAssets: [],
    totalAssets,
    currentLiabilities: liabilityItems,
    totalLiabilities,
    equityItems,
    retainedEarnings,
    totalEquity,
    totalLiabilitiesAndEquity: totalLiabilities + totalEquity,
    pendingRateBlocksCount: pendingBlocks.length,
    pendingRateFreightTotal: pendingBlocks.reduce((s, b) => s + (b.freightCost ?? 0), 0),
    pendingRateBlockNumbers: pendingBlocks.map((b) => b.blockNumber),
    hasProvisionalValuation,
  };
}

/**
 * Mirrors SalzaRepository.getTrialBalance.
 */
export function computeTrialBalance(
  accounts: readonly ErpAccount[],
  journalLines: readonly ErpJournalLine[]
): TrialBalanceRow[] {
  const allAccounts = new Map(accounts.map((a) => [a.id, a]));
  const debitMap = new Map<string, number>();
  const creditMap = new Map<string, number>();

  for (const l of journalLines) {
    debitMap.set(l.accountId, (debitMap.get(l.accountId) ?? 0) + l.debit);
    creditMap.set(l.accountId, (creditMap.get(l.accountId) ?? 0) + l.credit);
  }

  const accountIds = Array.from(
    new Set([...debitMap.keys(), ...creditMap.keys(), ...allAccounts.keys()])
  );

  const rows: TrialBalanceRow[] = [];
  let openingDebits = 0;
  let openingCredits = 0;

  for (const accId of accountIds) {
    const acc = allAccounts.get(accId);
    let deb = debitMap.get(accId) ?? 0;
    let cred = creditMap.get(accId) ?? 0;
    const opening = acc?.openingBalance ?? 0;

    if (Math.abs(opening) > 0.001 && acc) {
      const isDebitNormal =
        acc.category === "ASSET" || acc.category === "EXPENSE" || acc.category === "COGS";
      if (isDebitNormal) {
        if (opening >= 0) {
          deb += opening;
          openingDebits += opening;
        } else {
          cred += -opening;
          openingCredits += -opening;
        }
      } else {
        if (opening >= 0) {
          cred += opening;
          openingCredits += opening;
        } else {
          deb += -opening;
          openingDebits += -opening;
        }
      }
    }

    if (deb > 0.001 || cred > 0.001) {
      rows.push({
        code: acc?.code ?? accId.slice(0, 8),
        accountName: acc?.name ?? accId,
        category: acc?.category ?? "OTHER",
        debit: deb,
        credit: cred,
      });
    }
  }

  const openingDiff = openingDebits - openingCredits;
  if (Math.abs(openingDiff) > 0.01) {
    rows.push({
      code: "3999",
      accountName: "Opening Balance Equity Offset",
      category: "EQUITY",
      debit: openingDiff < 0 ? -openingDiff : 0,
      credit: openingDiff > 0 ? openingDiff : 0,
    });
  }

  return rows.sort((a, b) => a.code.localeCompare(b.code));
}

/**
 * Mirrors SalzaRepository.getStoneBreakdown.
 */
function countUpperCaseChars(s: string): number {
  let count = 0;
  for (let i = 0; i < s.length; i++) {
    const ch = s.charAt(i);
    if (ch >= "A" && ch <= "Z") count++;
  }
  return count;
}

function pickPreferredColorCasing(candidate: string, current: string): boolean {
  const candUpper = countUpperCaseChars(candidate);
  const currUpper = countUpperCaseChars(current);
  return candUpper !== currUpper ? candUpper > currUpper : candidate < current;
}

export function computeStoneBreakdown(
  rawBlocks: readonly ErpRawBlock[],
  finishedSlabs: readonly ErpFinishedSlab[]
): StoneColorBreakdown[] {
  const validBlocks = rawBlocks.filter(
    (b) => b.cuttingStatus !== "REVERSED" && b.purchaseStatus !== "REVERSED"
  );
  const validSlabs = finishedSlabs.filter((s) => s.status !== "REVERSED");

  const canonicalNamesByNorm = new Map<string, string>();
  for (const raw of [...validBlocks.map((b) => b.stoneColor), ...validSlabs.map((s) => s.stoneColor)]) {
    const trimmed = raw.trim();
    if (trimmed.length === 0) continue;
    const norm = trimmed.toLowerCase();
    const existing = canonicalNamesByNorm.get(norm);
    if (!existing || pickPreferredColorCasing(trimmed, existing)) {
      canonicalNamesByNorm.set(norm, trimmed);
    }
  }

  return Array.from(canonicalNamesByNorm.entries()).map(([normColor, displayColor]) => {
    const colorBlocks = validBlocks.filter(
      (b) => b.stoneColor.trim().toLowerCase() === normColor && b.cuttingStatus === "RAW"
    );
    const colorSlabs = validSlabs.filter(
      (s) => s.stoneColor.trim().toLowerCase() === normColor
    );

    return {
      color: displayColor,
      rawTons: colorBlocks.reduce((s, b) => s + b.weightTons, 0),
      rawValue: colorBlocks.reduce((s, b) => s + (b.totalLandedCost ?? 0), 0),
      slabSqft: colorSlabs.reduce((s, sl) => s + sl.availableSqft, 0),
      slabValue: colorSlabs.reduce(
        (s, sl) => s + sl.availableSqft * (sl.costPerSqft ?? 0),
        0
      ),
    };
  });
}

/**
 * Mirrors SalzaRepository.getMonthlyTrends.
 */
export function computeMonthlyTrends(
  accounts: readonly ErpAccount[],
  journalEntries: readonly ErpJournalEntry[],
  journalLines: readonly ErpJournalLine[],
  transactions: readonly ErpTransaction[]
): MonthlyTrendItem[] {
  const entryMap = new Map(journalEntries.map((je) => [je.id, je]));
  const accMap = new Map(accounts.map((a) => [a.id, a]));

  interface Bucket {
    sales: number;
    purchases: number;
    expenses: number;
    otherIncome: number;
    cogs: number;
  }

  const buckets = new Map<string, Bucket>();
  const getOrCreate = (key: string): Bucket => {
    let b = buckets.get(key);
    if (!b) {
      b = { sales: 0, purchases: 0, expenses: 0, otherIncome: 0, cogs: 0 };
      buckets.set(key, b);
    }
    return b;
  };

  for (const line of journalLines) {
    const entryDate = entryMap.get(line.journalEntryId)?.date;
    if (!entryDate) continue;
    const monthKey = formatMonthKey(entryDate);
    const bucket = getOrCreate(monthKey);

    if (line.accountId === "acc_rev_sales" || line.accountId === "acc_rev_raw_blocks") {
      bucket.sales += line.credit - line.debit;
    } else if (line.accountId === "acc_rev_other") {
      bucket.otherIncome += line.credit - line.debit;
    } else if (line.accountId === "acc_cogs_stone" || line.accountId === "acc_cogs_raw_blocks") {
      bucket.cogs += line.debit - line.credit;
    } else {
      const acc = accMap.get(line.accountId);
      if (line.accountId.startsWith("acc_exp_") || acc?.category === "EXPENSE") {
        bucket.expenses += line.debit - line.credit;
      }
    }
  }

  const activeFinalizedPurchases = transactions.filter(
    (t) =>
      isActiveTransaction(t) &&
      t.type === "PURCHASE" &&
      t.purchaseStatus !== "PENDING_RATE" &&
      t.purchaseStatus !== "FINALIZED_LATER"
  );

  for (const p of activeFinalizedPurchases) {
    const monthKey =
      p.dateString && p.dateString.length >= 7 ? p.dateString.slice(0, 7) : formatMonthKey(p.date);
    const bucket = getOrCreate(monthKey);
    bucket.purchases += p.amount;
  }

  const sortedKeys = Array.from(buckets.keys()).sort().slice(-6);
  return sortedKeys.map((monthKey) => {
    const b = buckets.get(monthKey)!;
    const profit = b.sales + b.otherIncome - b.cogs - b.expenses;
    return {
      monthName: formatMonthLabel(monthKey),
      sales: Math.max(0, b.sales),
      purchases: Math.max(0, b.purchases),
      expenses: Math.max(0, b.expenses),
      netProfit: profit,
    };
  });
}

/**
 * Mirrors SalzaRepository.getCutterLedgerSummaries.
 */
export function computeCutterLedgerSummaries(
  accounts: readonly ErpAccount[],
  cuttingRecords: readonly ErpCuttingRecord[],
  journalLines: readonly ErpJournalLine[]
): CuttingCompanySummary[] {
  const cutterAccounts = accounts.filter(
    (a) => a.partyType === "CUTTING_COMPANY" || a.id.startsWith("acc_cutter_")
  );
  const validRecords = cuttingRecords.filter((r) => r.status !== "REVERSED");

  const uniqueNames = Array.from(
    new Set([
      ...cutterAccounts.map((a) => a.name.replace("– Cutting Payable", "").replace("- Cutting Payable", "").trim()),
      ...validRecords.map((r) => r.cutterName.trim()),
    ])
  ).filter((n) => n.length > 0);

  return uniqueNames.map((cutterName) => {
    const acc = cutterAccounts.find((a) =>
      a.name.toLowerCase().includes(cutterName.toLowerCase())
    );
    const accId =
      acc?.id ?? `acc_cutter_${cutterName.toLowerCase().replace(/[^a-z0-9]/g, "_")}`;
    const cutterLines = journalLines.filter((l) => l.accountId === accId);

    const totalBilled = cutterLines.reduce((s, l) => s + l.credit, 0);
    const totalPaid = cutterLines.reduce((s, l) => s + l.debit, 0);
    const outstanding = Math.max(0, totalBilled - totalPaid);

    const recordsForCutter = validRecords.filter(
      (r) => r.cutterName.toLowerCase() === cutterName.toLowerCase()
    );
    const totalTons = recordsForCutter.reduce(
      (s, r) => s + (r.dispatchWeightTons > 0 ? r.dispatchWeightTons : 0),
      0
    );
    const activeBlocks = recordsForCutter
      .filter((r) => r.status === "PROCESSING" || r.status === "DISPATCHED" || r.status === "PARTIAL")
      .map((r) => r.blockNumber);

    const lastRate =
      recordsForCutter.length > 0
        ? (recordsForCutter[recordsForCutter.length - 1]?.cuttingRatePerTon ?? 10000)
        : 10000;

    return {
      cutterName,
      accountId: accId,
      defaultRatePerTon: lastRate,
      totalBlocksDispatched: recordsForCutter.length,
      totalTonsDispatched: totalTons,
      totalCuttingCharges: totalBilled,
      totalPaid,
      outstandingBalance: outstanding,
      activeBlocks,
    };
  });
}

/**
 * Computes Customer, Supplier, Cutting Company, and Freight party ledger summaries.
 */
export function computePartySummaries(
  accounts: readonly ErpAccount[],
  transactions: readonly ErpTransaction[],
  journalLines: readonly ErpJournalLine[]
): PartySummary[] {
  const activeTxns = transactions.filter(isActiveTransaction);

  const partyAccounts = accounts.filter(
    (a) =>
      a.partyType === "CUSTOMER" ||
      a.partyType === "SUPPLIER" ||
      a.partyType === "CUTTING_COMPANY" ||
      a.partyType === "FREIGHT_VENDOR" ||
      a.id.startsWith("acc_cust_") ||
      a.id.startsWith("acc_supp_") ||
      a.id.startsWith("acc_cutter_") ||
      a.id === "acc_freight_payable"
  );

  return partyAccounts.map((acc) => {
    let partyType: PartySummary["partyType"] = "SUPPLIER";
    if (acc.partyType === "CUSTOMER" || acc.id.startsWith("acc_cust_")) {
      partyType = "CUSTOMER";
    } else if (acc.partyType === "CUTTING_COMPANY" || acc.id.startsWith("acc_cutter_")) {
      partyType = "CUTTING_COMPANY";
    } else if (acc.partyType === "FREIGHT_VENDOR" || acc.id === "acc_freight_payable") {
      partyType = "FREIGHT_VENDOR";
    }

    const partyName = acc.name
      .replace("– Customer Receivable", "")
      .replace("– Supplier Payable", "")
      .replace("– Cutting Payable", "")
      .replace("- Customer Receivable", "")
      .replace("- Supplier Payable", "")
      .replace("- Cutting Payable", "")
      .trim();

    const lines = journalLines.filter((l) => l.accountId === acc.id);
    const totalDebit = lines.reduce((s, l) => s + l.debit, 0);
    const totalCredit = lines.reduce((s, l) => s + l.credit, 0);

    const netBalance =
      partyType === "CUSTOMER"
        ? acc.openingBalance + totalDebit - totalCredit
        : acc.openingBalance + totalCredit - totalDebit;

    const txnCount = activeTxns.filter(
      (t) => t.partyName && t.partyName.trim().toLowerCase() === partyName.toLowerCase()
    ).length;

    return {
      accountId: acc.id,
      partyName,
      accountName: acc.name,
      accountCode: acc.code,
      partyType,
      openingBalance: acc.openingBalance,
      totalDebit,
      totalCredit,
      netBalance,
      transactionCount: txnCount,
    };
  });
}

/**
 * Computes account closing balance from openingBalance + journal lines.
 */
export function computeAccountClosingBalance(
  account: ErpAccount,
  journalLines: readonly ErpJournalLine[]
): number {
  const accLines = journalLines.filter((l) => l.accountId === account.id);
  const totalDebit = accLines.reduce((s, l) => s + l.debit, 0);
  const totalCredit = accLines.reduce((s, l) => s + l.credit, 0);
  const isDebitNormal =
    account.category === "ASSET" ||
    account.category === "EXPENSE" ||
    account.category === "COGS";

  return isDebitNormal
    ? account.openingBalance + totalDebit - totalCredit
    : account.openingBalance + totalCredit - totalDebit;
}

export function performIntegrityAudit(
  accounts: readonly ErpAccount[],
  transactions: readonly ErpTransaction[],
  journalEntries: readonly ErpJournalEntry[],
  journalLines: readonly ErpJournalLine[],
  rawBlocks: readonly ErpRawBlock[],
  finishedSlabs: readonly ErpFinishedSlab[]
): import("../types/erp").IntegrityReport {
  const activeTxns = transactions.filter((t) => !t.isReversed);
  const unbalancedEntries: string[] = [];
  for (const je of journalEntries) {
    const lines = journalLines.filter((l) => l.journalEntryId === je.id);
    const dSum = lines.reduce((s, l) => s + l.debit, 0);
    const cSum = lines.reduce((s, l) => s + l.credit, 0);
    if (Math.abs(dSum - cSum) > 0.01) {
      unbalancedEntries.push(je.id);
    }
  }

  const blockNumbers = new Set(rawBlocks.map((b) => b.blockNumber.trim().toUpperCase()));
  const orphanedRawBlocks: string[] = [];
  for (const slab of finishedSlabs) {
    if (slab.blockNumber && !blockNumbers.has(slab.blockNumber.trim().toUpperCase())) {
      orphanedRawBlocks.push(slab.slabId);
    }
  }

  const mismatchedSlabStocks: string[] = [];
  for (const slab of finishedSlabs) {
    if (Math.abs(slab.availableSqft + slab.soldSqft - slab.totalSqft) > 0.01) {
      mismatchedSlabStocks.push(slab.slabId);
    }
  }

  const bs = computeBalanceSheet(accounts, journalLines, rawBlocks, finishedSlabs);
  const tb = computeTrialBalance(accounts, journalLines);
  const tbDebits = tb.reduce((s, r) => s + r.debit, 0);
  const tbCredits = tb.reduce((s, r) => s + r.credit, 0);
  const trialBalanceDelta = Math.abs(tbDebits - tbCredits);
  const isAccountingBalanced = trialBalanceDelta < 0.01 && bs.hasProvisionalValuation === false;

  const summaryText = `Integrity Audit completed: ${activeTxns.length} active transactions, ${journalEntries.length} journal entries (${unbalancedEntries.length} unbalanced), ${rawBlocks.length} raw blocks, ${finishedSlabs.length} slab lots (${mismatchedSlabStocks.length} mismatches). Assets: ${formatPkr(bs.totalAssets)}, Liab+Eq: ${formatPkr(bs.totalLiabilitiesAndEquity)}. Trial balance delta: ${formatPkr(trialBalanceDelta)}.`;

  return {
    checkedAt: Date.now(),
    totalTransactions: transactions.length,
    activeTransactions: activeTxns.length,
    totalJournalEntries: journalEntries.length,
    balancedEntries: journalEntries.length - unbalancedEntries.length,
    unbalancedEntries,
    orphanedRawBlocks,
    mismatchedSlabStocks,
    totalAssets: bs.totalAssets,
    totalLiabilitiesAndEquity: bs.totalLiabilitiesAndEquity,
    isAccountingBalanced,
    trialBalanceDelta,
    pendingRateBlocksCount: rawBlocks.filter((b) => b.purchaseStatus === "PENDING_RATE").length,
    summaryText,
  };
}

export function processErpAssistantQuery(
  query: string,
  snapshot: {
    readonly accounts: readonly ErpAccount[];
    readonly transactions: readonly ErpTransaction[];
    readonly journalLines: readonly ErpJournalLine[];
    readonly rawBlocks: readonly ErpRawBlock[];
    readonly finishedSlabs: readonly ErpFinishedSlab[];
  }
): string {
  const q = query.toLowerCase().trim();
  const summary = computeDashboardSummary(
    snapshot.accounts,
    snapshot.transactions,
    snapshot.journalLines,
    snapshot.rawBlocks,
    snapshot.finishedSlabs
  );
  const pnl = computeProfitAndLoss(
    snapshot.accounts,
    snapshot.journalLines,
    snapshot.rawBlocks,
    snapshot.finishedSlabs
  );

  if (q.includes("cash") || q.includes("liquidity") || q.includes("balance")) {
    return `Current Cash & Bank Liquidity: ${formatPkr(summary.cashInHand)} (Muhammad Cash: ${formatPkr(summary.muhammadCash)}, Salman Cash: ${formatPkr(summary.salmanCash)}). Total Accounts Receivable: ${formatPkr(summary.totalReceivables)}, Total Payables: ${formatPkr(summary.totalPayables)}.`;
  }
  if (q.includes("raw") || q.includes("block") || q.includes("yard")) {
    const rawActive = snapshot.rawBlocks.filter((b) => b.purchaseStatus !== "REVERSED" && b.cuttingStatus === "RAW");
    return `Raw Block Inventory: ${rawActive.length} blocks in yard (${formatNumber(summary.rawBlockWeightTons)} tons), valuation ${formatPkr(summary.rawBlockStockValue)}. Pending-rate blocks: ${summary.pendingRateBlocksCount}.`;
  }
  if (q.includes("slab") || q.includes("inventory") || q.includes("stock")) {
    return `Finished Slab Inventory: ${formatNumber(summary.availableSlabsSqft, 1)} available sqft across ${snapshot.finishedSlabs.length} lots, valuation ${formatPkr(summary.finishedSlabStockValue)}.`;
  }
  if (q.includes("profit") || q.includes("pnl") || q.includes("revenue") || q.includes("loss")) {
    return `Profit & Loss Summary: Total Revenue = ${formatPkr(pnl.totalRevenue)}, COGS = ${formatPkr(pnl.costOfGoodsSold)}, Gross Profit = ${formatPkr(pnl.grossProfit)}, Operating Expenses = ${formatPkr(pnl.totalOperatingExpenses)}, Net Profit = ${formatPkr(pnl.netProfit)}.`;
  }
  if (q.includes("pending") || q.includes("rate")) {
    return `There are ${summary.pendingRateBlocksCount} pending-rate block(s) with total recorded freight of ${formatPkr(summary.pendingRateFreightTotal)}. Finalize their purchase rates in the Raw Blocks module to update permanent stone valuation and trading COGS.`;
  }
  if (q.includes("audit") || q.includes("integrity")) {
    const audit = performIntegrityAudit(snapshot.accounts, snapshot.transactions, [], snapshot.journalLines, snapshot.rawBlocks, snapshot.finishedSlabs);
    return audit.summaryText;
  }
  return `SALZA STONE ERP Assistant: I analyzed your query regarding "${query}". Total Sales: ${formatPkr(summary.totalSales)}, Net Profit: ${formatPkr(summary.netProfit)}, Cash Liquidity: ${formatPkr(summary.cashInHand)}, Available Slab Sqft: ${formatNumber(summary.availableSlabsSqft, 1)}. Ask about cash balance, inventory, raw blocks, P&L, or pending rate blocks for specific details!`;
}

