import type { ErpReadSnapshot } from "../types/erp";
import type { SearchableDropdownOption } from "../components/SearchableSelect";

function cleanPartyAccountName(name: string): string {
  return name
    .replace(/\s*[–-]\s*Supplier Payable/gi, "")
    .replace(/\s*[–-]\s*Customer Receivable/gi, "")
    .replace(/\s*[–-]\s*Cutting Payable/gi, "")
    .replace(/\s*[–-]\s*Payable/gi, "")
    .replace(/\s*[–-]\s*Receivable/gi, "")
    .trim();
}

export function getSupplierDropdownOptions(snapshot: ErpReadSnapshot): SearchableDropdownOption[] {
  const byKey = new Map<string, SearchableDropdownOption>();

  for (const acc of snapshot.accounts) {
    if (!acc.isActive) continue;
    const isCutter =
      acc.partyType === "CUTTING_COMPANY" || acc.id.startsWith("acc_cutter_");
    const isFreight = acc.id === "acc_freight_payable";
    const isSupplier =
      !isCutter &&
      !isFreight &&
      (acc.partyType === "SUPPLIER" ||
        (acc.category === "LIABILITY" && acc.subCategory === "PAYABLE"));
    if (!isSupplier) continue;
    const clean = cleanPartyAccountName(acc.name);
    if (!clean) continue;
    const key = clean.toLowerCase();
    if (!byKey.has(key)) {
      byKey.set(key, {
        value: clean,
        label: clean,
        secondary: `Supplier · ${acc.code}`,
      });
    }
  }

  for (const blk of snapshot.rawBlocks) {
    const clean = blk.supplierName?.trim();
    if (!clean) continue;
    const key = clean.toLowerCase();
    if (!byKey.has(key)) {
      byKey.set(key, {
        value: clean,
        label: clean,
        secondary: "From Block Purchase",
      });
    }
  }

  return Array.from(byKey.values()).sort((a, b) => a.label.localeCompare(b.label));
}

export function getCustomerDropdownOptions(snapshot: ErpReadSnapshot): SearchableDropdownOption[] {
  const byKey = new Map<string, SearchableDropdownOption>();

  for (const acc of snapshot.accounts) {
    if (!acc.isActive) continue;
    const isCustomer =
      acc.partyType === "CUSTOMER" ||
      (acc.category === "ASSET" && acc.subCategory === "RECEIVABLE");
    if (!isCustomer) continue;
    const clean = cleanPartyAccountName(acc.name);
    if (!clean) continue;
    const key = clean.toLowerCase();
    if (!byKey.has(key)) {
      byKey.set(key, {
        value: clean,
        label: clean,
        secondary: `Customer · ${acc.code}`,
      });
    }
  }

  for (const blk of snapshot.rawBlocks) {
    const clean = blk.buyerName?.trim();
    if (!clean) continue;
    const key = clean.toLowerCase();
    if (!byKey.has(key)) {
      byKey.set(key, {
        value: clean,
        label: clean,
        secondary: "Raw Block Buyer",
      });
    }
  }

  for (const txn of snapshot.transactions) {
    if (txn.type !== "SALE" && txn.type !== "CUSTOMER_PAYMENT") continue;
    const clean = txn.partyName?.trim();
    if (!clean) continue;
    const key = clean.toLowerCase();
    if (!byKey.has(key)) {
      byKey.set(key, {
        value: clean,
        label: clean,
        secondary: "Customer Record",
      });
    }
  }

  return Array.from(byKey.values()).sort((a, b) => a.label.localeCompare(b.label));
}

export function getCutterDropdownOptions(snapshot: ErpReadSnapshot): SearchableDropdownOption[] {
  const byKey = new Map<string, SearchableDropdownOption>();

  for (const acc of snapshot.accounts) {
    if (!acc.isActive) continue;
    const isCutter =
      acc.partyType === "CUTTING_COMPANY" || acc.id.startsWith("acc_cutter_");
    if (!isCutter) continue;
    const clean = cleanPartyAccountName(acc.name);
    if (!clean) continue;
    const key = clean.toLowerCase();
    if (!byKey.has(key)) {
      byKey.set(key, {
        value: clean,
        label: clean,
        secondary: `Cutter · ${acc.code}`,
      });
    }
  }

  for (const cr of snapshot.cuttingRecords) {
    const clean = cr.cutterName.trim();
    if (!clean) continue;
    const key = clean.toLowerCase();
    if (!byKey.has(key)) {
      byKey.set(key, {
        value: clean,
        label: clean,
        secondary: "Cutting Company",
      });
    }
  }

  return Array.from(byKey.values()).sort((a, b) => a.label.localeCompare(b.label));
}

export function getCashBankAccounts(snapshot: ErpReadSnapshot) {
  return snapshot.accounts.filter(
    (a) =>
      a.isActive &&
      a.category === "ASSET" &&
      (a.subCategory === "CASH" || a.subCategory === "BANK" || a.partyType === "CASH_HOLDER")
  );
}
