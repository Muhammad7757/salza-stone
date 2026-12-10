import type { ErpTransaction } from "../types/erp";
import { formatPkr, formatEpochDate } from "../services/erpAccounting.ts";

function escapeHtml(raw: string): string {
  return raw
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;");
}

function resolveEffectiveSqft(txn: ErpTransaction): number | null {
  if (txn.squareFeet && txn.squareFeet > 0) return txn.squareFeet;
  if (!txn.notes) return null;
  const match = /\[SLAB_ALLOC:([^\]]+)\]/.exec(txn.notes);
  if (!match?.[1]) return null;
  const total = match[1]
    .split(",")
    .map((part) => Number(part.split(":")[1]))
    .filter((val) => Number.isFinite(val) && val > 0)
    .reduce((acc, val) => acc + val, 0);
  return total > 0 ? total : null;
}

function cleanRemarks(notes: string | null | undefined): string {
  const cleaned = (notes ?? "").replace(/\[SLAB_ALLOC:[^\]]*\]/g, "").trim();
  return (
    cleaned ||
    "Goods sold/purchased in sound condition. Subject to SalZa Stone standard trade terms."
  );
}

export function buildTransactionInvoiceHtml(txn: ErpTransaction): string {
  const isSale = txn.type === "SALE";
  const isPurchase = txn.type === "PURCHASE";
  const bannerTitle = isSale
    ? "TAX INVOICE / SALE BILL"
    : isPurchase
      ? "PURCHASE VOUCHER"
      : "COMMERCIAL VOUCHER";

  const sqft = resolveEffectiveSqft(txn);
  const qtyDisplay =
    sqft && sqft > 0
      ? `${sqft.toLocaleString("en-US", { minimumFractionDigits: 1, maximumFractionDigits: 1 })} Sqft`
      : txn.weightTons && txn.weightTons > 0
        ? `${txn.weightTons.toLocaleString("en-US", { minimumFractionDigits: 2, maximumFractionDigits: 2 })} Tons`
        : "—";

  const rateVal =
    txn.ratePerSqft ??
    txn.ratePerTon ??
    (sqft && sqft > 0
      ? txn.amount / sqft
      : txn.weightTons && txn.weightTons > 0
        ? txn.amount / txn.weightTons
        : 0);
  const rateDisplay = rateVal > 0 ? `Rs. ${Math.round(rateVal).toLocaleString("en-US")}` : "—";

  const hasFreight = Boolean(txn.freightAmount && txn.freightAmount > 0);
  const goodsSubtotal =
    hasFreight && isPurchase ? txn.amount - (txn.freightAmount ?? 0) : txn.amount;
  const balanceDue = Math.max(0, txn.amount - (txn.paidAmount || 0));

  return `
    <!DOCTYPE html>
    <html>
      <head>
        <title>SalZa Stone — Invoice ${escapeHtml(txn.invoiceNumber || txn.id)}</title>
        <style>
          * { box-sizing: border-box; }
          body { font-family: Arial, Helvetica, sans-serif; margin: 0; padding: 28px; color: #161a22; background: #fff; }
          .banner { display: flex; justify-content: space-between; align-items: flex-start; gap: 20px; background: #12161c; color: #fff; padding: 20px 24px; border-bottom: 4px solid #d4af37; border-radius: 8px 8px 0 0; }
          .brand { font-family: Georgia, serif; font-size: 24px; font-weight: 700; color: #d4af37; letter-spacing: 0.5px; }
          .tagline { font-size: 11px; color: #ffffff; margin-top: 4px; letter-spacing: 0.4px; }
          .contact { font-size: 11px; color: #cfd4dc; margin-top: 6px; line-height: 1.5; }
          .doc-meta { text-align: right; white-space: nowrap; }
          .doc-title { font-size: 15px; font-weight: 700; color: #d4af37; margin-bottom: 6px; }
          .doc-line { font-size: 12px; color: #f1f5f9; line-height: 1.5; }
          .grid { display: grid; grid-template-columns: 1.2fr 1fr; gap: 16px; margin: 18px 0; }
          .box { background: #f8fafc; border: 1px solid #e2e8f0; padding: 14px; border-radius: 6px; font-size: 12.5px; line-height: 1.55; }
          .box-label { font-size: 10px; font-weight: 700; color: #64748b; text-transform: uppercase; letter-spacing: 0.6px; margin-bottom: 4px; }
          table { width: 100%; border-collapse: collapse; table-layout: fixed; margin-bottom: 20px; font-size: 12px; }
          th { background: #232832; color: #fff; font-weight: 700; font-size: 10.5px; padding: 10px 8px; text-align: left; }
          td { border: 1px solid #e2e8f0; padding: 10px 8px; vertical-align: top; word-wrap: break-word; overflow-wrap: break-word; }
          th.num, td.num { text-align: right; white-space: nowrap; }
          .bottom-grid { display: grid; grid-template-columns: 1.2fr 1fr; gap: 20px; align-items: start; }
          .notes-box { font-size: 11.5px; color: #475569; line-height: 1.5; }
          .summary-box { border: 1.5px solid #d4af37; border-radius: 6px; padding: 12px 14px; font-size: 12.5px; }
          .sum-row { display: flex; justify-content: space-between; margin-bottom: 6px; }
          .sum-row.total { font-weight: 700; font-size: 13.5px; color: #0f172a; padding-top: 6px; border-top: 1px solid #e2e8f0; }
          .signatures { display: flex; justify-content: space-between; margin-top: 56px; padding: 0 16px; font-size: 11.5px; color: #475569; }
          .sig-line { border-top: 1px solid #94a3b8; width: 210px; padding-top: 6px; text-align: center; }
          .footer { margin-top: 22px; text-align: center; font-size: 10.5px; color: #64748b; border-top: 1px solid #e2e8f0; padding-top: 10px; }
          @media print { body { padding: 12px; } }
        </style>
      </head>
      <body>
        <div class="banner">
          <div>
            <div class="brand">SALZA STONE</div>
            <div class="tagline">PREMIUM MARBLE &amp; GRANITE • QUARRY MINING &amp; GANG SAW MILLS</div>
            <div class="contact">
              Plot 54-B Industrial Estate • Bhter Mor Taxila Wah Cantt | Phone: +92 300 4002117 | +92 310 8497786<br/>
              Email: muhammadzafarb55@gmail.com | NTN/STRN:
            </div>
          </div>
          <div class="doc-meta">
            <div class="doc-title">${bannerTitle}</div>
            <div class="doc-line"><strong>Invoice No:</strong> ${escapeHtml(txn.invoiceNumber || txn.id)}</div>
            <div class="doc-line"><strong>Date:</strong> ${escapeHtml(txn.dateString || formatEpochDate(txn.date))}</div>
            <div class="doc-line"><strong>Status:</strong> ${escapeHtml(txn.paymentStatus || "—")}</div>
          </div>
        </div>

        <div class="grid">
          <div class="box">
            <div class="box-label">${isSale ? "Billed To (Customer)" : "Supplier / Party Details"}</div>
            <strong>${escapeHtml(txn.partyName || "Cash Walk-in Party")}</strong><br/>
            Voucher Type: ${escapeHtml(txn.type)}<br/>
            Payment Method: ${escapeHtml(txn.paymentMethod)}
          </div>
          <div class="box">
            <div class="box-label">Reference Information</div>
            Block #: ${escapeHtml(txn.blockNumber || "—")}<br/>
            Slab ID: ${escapeHtml(txn.slabId || "—")}<br/>
            Stone Variety: ${escapeHtml(txn.stoneColor || "—")}
          </div>
        </div>

        <table>
          <colgroup>
            <col style="width: 6%;" />
            <col style="width: 26%;" />
            <col style="width: 14%;" />
            <col style="width: 16%;" />
            <col style="width: 14%;" />
            <col style="width: 11%;" />
            <col style="width: 13%;" />
          </colgroup>
          <thead>
            <tr>
              <th>SR#</th>
              <th>ITEM DESCRIPTION</th>
              <th>VARIETY</th>
              <th>REF / BLOCK</th>
              <th class="num">QTY / WEIGHT</th>
              <th class="num">RATE (RS.)</th>
              <th class="num">AMOUNT (RS.)</th>
            </tr>
          </thead>
          <tbody>
            <tr>
              <td>1</td>
              <td>${escapeHtml(txn.description)}</td>
              <td>${escapeHtml(txn.stoneColor || "Stone")}</td>
              <td>${escapeHtml(txn.slabId || txn.blockNumber || "—")}</td>
              <td class="num"><strong>${qtyDisplay}</strong></td>
              <td class="num">${rateDisplay}</td>
              <td class="num"><strong>${formatPkr(goodsSubtotal)}</strong></td>
            </tr>
            ${
              hasFreight
                ? `<tr>
                    <td>2</td>
                    <td>Transportation &amp; Quarry Freight Charges</td>
                    <td>—</td>
                    <td>${escapeHtml(txn.vehicleNumber || "—")}</td>
                    <td class="num">1 Trip</td>
                    <td class="num">${formatPkr(txn.freightAmount ?? 0)}</td>
                    <td class="num"><strong>${formatPkr(txn.freightAmount ?? 0)}</strong></td>
                  </tr>`
                : ""
            }
          </tbody>
        </table>

        <div class="bottom-grid">
          <div class="notes-box">
            <div class="box-label">Remarks &amp; Business Notes</div>
            <div>${escapeHtml(cleanRemarks(txn.notes))}</div>
            <div style="margin-top: 6px;">Double-entry journal posted &amp; verified against General Ledger.</div>
          </div>
          <div class="summary-box">
            <div class="sum-row"><span>Subtotal / Goods Value:</span><span>${formatPkr(goodsSubtotal)}</span></div>
            ${hasFreight ? `<div class="sum-row"><span>Freight / Transport:</span><span>${formatPkr(txn.freightAmount ?? 0)}</span></div>` : ""}
            <div class="sum-row"><span>Total Bill Amount:</span><strong>${formatPkr(txn.amount)}</strong></div>
            <div class="sum-row"><span>Paid Amount:</span><span>${formatPkr(txn.paidAmount)}</span></div>
            <div class="sum-row total"><span>NET BALANCE OUTSTANDING:</span><span>${formatPkr(balanceDue)}</span></div>
          </div>
        </div>

        <div class="signatures">
          <div class="sig-line">${isSale ? "Customer's Signature" : "Supplier's Signature"}</div>
          <div class="sig-line">For SalZa Stone (Authorized Signatory)</div>
        </div>

        <div class="footer">
          Automated Accounting Engine • SalZa Stone • Generated on: ${new Date().toISOString().slice(0, 16).replace("T", " ")}
        </div>
        <script>window.print();</script>
      </body>
    </html>
  `;
}

export function printTransactionInvoice(txn: ErpTransaction): void {
  const win = window.open("", "_blank", "width=880,height=720");
  if (!win) return;
  win.document.write(buildTransactionInvoiceHtml(txn));
  win.document.close();
}
