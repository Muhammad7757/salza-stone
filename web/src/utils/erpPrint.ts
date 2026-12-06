import type { ErpTransaction } from "../types/erp";
import { formatPkr, formatEpochDate } from "../services/erpAccounting";

export function printTransactionInvoice(txn: ErpTransaction): void {
  const win = window.open("", "_blank", "width=800,height=600");
  if (!win) return;

  win.document.write(`
    <!DOCTYPE html>
    <html>
      <head>
        <title>Salza Stone ERP — Invoice ${txn.invoiceNumber || txn.id}</title>
        <style>
          body { font-family: sans-serif; padding: 40px; color: #111; }
          .header { display: flex; justify-content: space-between; border-bottom: 2px solid #D4AF37; padding-bottom: 20px; margin-bottom: 30px; }
          .title { font-size: 24px; font-weight: bold; color: #1a1a1a; }
          .subtitle { font-size: 14px; color: #666; }
          .grid { display: grid; grid-template-columns: 1fr 1fr; gap: 20px; margin-bottom: 30px; }
          .box { background: #f9f9f9; padding: 15px; border-radius: 6px; }
          table { width: 100%; border-collapse: collapse; margin-bottom: 30px; }
          th, td { border: 1px solid #ddd; padding: 10px; text-align: left; }
          th { background: #f1f1f1; }
          .total { text-align: right; font-size: 18px; font-weight: bold; margin-top: 20px; }
          .footer { margin-top: 50px; text-align: center; font-size: 12px; color: #888; border-top: 1px solid #ddd; padding-top: 20px; }
        </style>
      </head>
      <body>
        <div class="header">
          <div>
            <div class="title">SALZA STONE ENTERPRISE</div>
            <div class="subtitle">Quarry, Sawmill & Marble ERP System</div>
          </div>
          <div style="text-align: right;">
            <div><strong>Invoice #:</strong> ${txn.invoiceNumber || txn.id}</div>
            <div><strong>Date:</strong> ${txn.dateString || formatEpochDate(txn.date)}</div>
            <div><strong>Status:</strong> ${txn.paymentStatus}</div>
          </div>
        </div>

        <div class="grid">
          <div class="box">
            <strong>Party Details:</strong><br/>
            Name: ${txn.partyName || "General Party"}<br/>
            Type: ${txn.type}
          </div>
          <div class="box">
            <strong>Reference Information:</strong><br/>
            Block #: ${txn.blockNumber || "—"}<br/>
            Slab ID: ${txn.slabId || "—"}
          </div>
        </div>

        <table>
          <thead>
            <tr>
              <th>Description</th>
              <th>Payment Method</th>
              <th>Amount (PKR)</th>
            </tr>
          </thead>
          <tbody>
            <tr>
              <td>${txn.description}</td>
              <td>${txn.paymentMethod}</td>
              <td>${formatPkr(txn.amount)}</td>
            </tr>
          </tbody>
        </table>

        <div class="total">
          Total Billed: ${formatPkr(txn.amount)}<br/>
          Paid Amount: ${formatPkr(txn.paidAmount)}<br/>
          Balance Due: ${formatPkr(txn.amount - (txn.paidAmount || 0))}
        </div>

        <div class="footer">
          Salza Stone ERP • Official System Generated Voucher / Invoice Document
        </div>
        <script>window.print();</script>
      </body>
    </html>
  `);
  win.document.close();
}
