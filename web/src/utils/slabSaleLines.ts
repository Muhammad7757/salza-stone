import type { ErpFinishedSlab, SlabSaleAllocationInput } from "../types/erp";

export interface AdditionalSlabSaleLineInput {
  readonly id: string;
  readonly slabId: string;
  readonly sqft: string;
  readonly rate: string;
}

export interface EvaluatedSaleLine {
  readonly id: string;
  readonly slab: ErpFinishedSlab | null;
  readonly slabId: string;
  readonly rawSqft: number;
  readonly validSqft: number;
  readonly rate: number;
  readonly amount: number;
  readonly cogs: number;
  readonly exceedsAvailable: boolean;
}

export interface MultiLineSalePreview {
  readonly line1: EvaluatedSaleLine;
  readonly extraLines: readonly EvaluatedSaleLine[];
  readonly totalSqft: number;
  readonly totalAmount: number;
  readonly totalCogs: number;
  readonly hasExcessiveAllocation: boolean;
}

export interface MultiLineSaleValidationSuccess {
  readonly ok: true;
  readonly totalSqft: number;
  readonly totalAmount: number;
  readonly totalCogs: number;
  readonly weightedRatePerSqft: number;
  readonly allocations: readonly SlabSaleAllocationInput[];
  readonly selectedSlabs: readonly ErpFinishedSlab[];
}

export interface MultiLineSaleValidationFailure {
  readonly ok: false;
  readonly error: string;
}

export type MultiLineSaleValidationResult =
  | MultiLineSaleValidationSuccess
  | MultiLineSaleValidationFailure;

function evaluateSingleSaleLine(
  id: string,
  slabId: string,
  sqftText: string,
  rateText: string,
  inStockSlabs: readonly ErpFinishedSlab[]
): EvaluatedSaleLine {
  const slab = inStockSlabs.find((s) => s.slabId === slabId) ?? null;
  const parsedSqft = Number(sqftText);
  const rawSqft = Number.isFinite(parsedSqft) && parsedSqft > 0 ? parsedSqft : 0;
  const validSqft = slab ? Math.min(slab.availableSqft, rawSqft) : 0;
  const parsedRate = Number(rateText);
  const rate = Number.isFinite(parsedRate) && parsedRate > 0 ? parsedRate : 0;
  const amount = validSqft * rate;
  const cogs = validSqft * (slab?.costPerSqft ?? 0);
  const exceedsAvailable = Boolean(slab && rawSqft > slab.availableSqft + 0.01);

  return {
    id,
    slab,
    slabId,
    rawSqft,
    validSqft,
    rate,
    amount,
    cogs,
    exceedsAvailable,
  };
}

export function computeMultiLineSalePreview(params: {
  readonly primarySlabId: string;
  readonly primarySqft: string;
  readonly primaryRate: string;
  readonly extraLines: readonly AdditionalSlabSaleLineInput[];
  readonly inStockSlabs: readonly ErpFinishedSlab[];
}): MultiLineSalePreview {
  const { primarySlabId, primarySqft, primaryRate, extraLines, inStockSlabs } = params;
  const line1 = evaluateSingleSaleLine("line_1", primarySlabId, primarySqft, primaryRate, inStockSlabs);
  const evaluatedExtras = extraLines.map((line) =>
    evaluateSingleSaleLine(line.id, line.slabId, line.sqft, line.rate, inStockSlabs)
  );

  const allLines = [line1, ...evaluatedExtras];
  return {
    line1,
    extraLines: evaluatedExtras,
    totalSqft: allLines.reduce((sum, l) => sum + l.validSqft, 0),
    totalAmount: allLines.reduce((sum, l) => sum + l.amount, 0),
    totalCogs: allLines.reduce((sum, l) => sum + l.cogs, 0),
    hasExcessiveAllocation: allLines.some((l) => l.exceedsAvailable),
  };
}

export function getSelectableSlabsForSaleLine(
  inStockSlabs: readonly ErpFinishedSlab[],
  currentSlabId: string,
  otherSelectedSlabIds: ReadonlySet<string>
): readonly ErpFinishedSlab[] {
  return inStockSlabs.filter(
    (s) => s.slabId === currentSlabId || !otherSelectedSlabIds.has(s.slabId)
  );
}

export function collectOtherSelectedSlabIds(
  primarySlabId: string,
  extraLines: readonly AdditionalSlabSaleLineInput[],
  excludeLineId?: string
): Set<string> {
  const set = new Set<string>();
  if (excludeLineId !== "line_1" && primarySlabId.trim().length > 0) {
    set.add(primarySlabId.trim());
  }
  for (const line of extraLines) {
    if (line.id === excludeLineId) continue;
    if (line.slabId.trim().length > 0) {
      set.add(line.slabId.trim());
    }
  }
  return set;
}

export function hasUnselectedStockLot(
  inStockSlabs: readonly ErpFinishedSlab[],
  primarySlabId: string,
  extraLines: readonly AdditionalSlabSaleLineInput[]
): boolean {
  const used = collectOtherSelectedSlabIds(primarySlabId, extraLines);
  return inStockSlabs.some((s) => !used.has(s.slabId));
}

export function validateAndBuildMultiLineSale(params: {
  readonly primarySlabId: string;
  readonly primarySqft: string;
  readonly primaryRate: string;
  readonly extraLines: readonly AdditionalSlabSaleLineInput[];
  readonly inStockSlabs: readonly ErpFinishedSlab[];
}): MultiLineSaleValidationResult {
  const { primarySlabId, primarySqft, primaryRate, extraLines, inStockSlabs } = params;
  const allRaw = [
    { label: "Line 1", slabId: primarySlabId, sqftText: primarySqft, rateText: primaryRate },
    ...extraLines.map((line, idx) => ({
      label: `Line ${idx + 2}`,
      slabId: line.slabId,
      sqftText: line.sqft,
      rateText: line.rate,
    })),
  ];

  const seenSlabIds = new Set<string>();
  const allocations: SlabSaleAllocationInput[] = [];
  const selectedSlabs: ErpFinishedSlab[] = [];
  let totalSqft = 0;
  let totalAmount = 0;
  let totalCogs = 0;

  for (const row of allRaw) {
    const trimmedId = row.slabId.trim();
    if (!trimmedId) {
      return {
        ok: false,
        error: `${row.label}: Select a finished stock lot.`,
      };
    }

    const slab = inStockSlabs.find((s) => s.slabId === trimmedId);
    if (!slab) {
      return {
        ok: false,
        error: `${row.label}: Finished stock lot (${trimmedId}) is not available in stock.`,
      };
    }

    if (seenSlabIds.has(slab.slabId)) {
      return {
        ok: false,
        error: `Duplicate stock lot selected (${slab.slabId}). Each sale line must select a distinct lot.`,
      };
    }
    seenSlabIds.add(slab.slabId);

    const sqft = Number(row.sqftText);
    if (!Number.isFinite(sqft) || sqft <= 0.001) {
      return {
        ok: false,
        error: `${row.label} (${slab.slabId}): Enter a positive sale sqft.`,
      };
    }

    if (sqft > slab.availableSqft + 0.01) {
      return {
        ok: false,
        error: `${row.label} (${slab.slabId}): Sale sqft (${sqft.toFixed(1)}) exceeds available stock (${slab.availableSqft.toFixed(1)} sqft).`,
      };
    }

    const rate = Number(row.rateText);
    if (!Number.isFinite(rate) || rate <= 0) {
      return {
        ok: false,
        error: `${row.label} (${slab.slabId}): Enter a positive rate per sqft.`,
      };
    }

    allocations.push({
      slabId: slab.slabId,
      sqft,
      ratePerSqft: rate,
    });
    selectedSlabs.push(slab);
    totalSqft += sqft;
    totalAmount += sqft * rate;
    totalCogs += sqft * (slab.costPerSqft ?? 0);
  }

  return {
    ok: true,
    totalSqft,
    totalAmount,
    totalCogs,
    weightedRatePerSqft: totalSqft > 0 ? totalAmount / totalSqft : 0,
    allocations,
    selectedSlabs,
  };
}
