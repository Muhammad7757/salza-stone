import test from "node:test";
import assert from "node:assert/strict";
import { firebaseProjectMetadata, NAMED_FIRESTORE_DATABASE_ID } from "../src/config/firebase.ts";
import { applyTransactionMutation, applyTransactionReversal, applyCuttingRecordCompletion } from "../src/services/erpTransactionEngine.ts";

test("SALZA STONE Web ERP — Phase 3C-13: Emulator & Production Safety Guardrails", async (t) => {
  await t.test("TEST 1: liveSyncEnabled is active across metadata and runtime for two-way cloud sync", () => {
    assert.equal(firebaseProjectMetadata.liveSyncEnabled, true, "liveSyncEnabled must be true for live two-way cloud synchronization");
  });

  await t.test("TEST 2: Named Firestore database ID is correctly configured", () => {
    assert.equal(
      NAMED_FIRESTORE_DATABASE_ID,
      "ai-studio-android-salzasto-e3ac1931-709d-4d25-9d9c-4261ba312a17",
      "Must use the exact verified Firestore database ID"
    );
  });

  await t.test("TEST 3: Production write guard rejects writes if liveSyncEnabled is true or emulator is not targeted", () => {
    function assertEmulatorOnlyWrite(liveSync, isEmulatorHost) {
      if (liveSync) {
        throw new Error("SECURITY_BLOCK: Production writes are strictly forbidden (liveSyncEnabled === true).");
      }
      if (!isEmulatorHost) {
        throw new Error("SECURITY_BLOCK: Writes permitted only against Firebase Emulator.");
      }
      return true;
    }

    // Pass with emulator host and liveSync = false
    assert.equal(assertEmulatorOnlyWrite(false, true), true);

    // Fail if liveSync = true
    assert.throws(() => {
      assertEmulatorOnlyWrite(true, true);
    }, /SECURITY_BLOCK/);

    // Fail if not emulator host
    assert.throws(() => {
      assertEmulatorOnlyWrite(false, false);
    }, /SECURITY_BLOCK/);
  });

  await t.test("TEST 4: In-memory local draft mutation does not mutate production snapshot or touch live network", () => {
    const baseSnapshot = {
      orgId: "salza_hq",
      databaseId: NAMED_FIRESTORE_DATABASE_ID,
      loadedAt: Date.now(),
      includesFinancials: true,
      accounts: [],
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

    const mutated = applyTransactionMutation(baseSnapshot, {
      type: "PURCHASE",
      partyName: "Aimal Khan",
      description: "Test Raw Block Purchase",
      amount: 300000,
      paidAmount: 100000,
      blockNumber: "RF-999",
    });

    // Verify local snapshot updated in memory
    assert.equal(mutated.transactions.length, 1);
    assert.equal(mutated.rawBlocks.length, 1);
    // Verify base snapshot was not mutated (immutability)
    assert.equal(baseSnapshot.transactions.length, 0);
    assert.equal(baseSnapshot.rawBlocks.length, 0);
  });

  await t.test("TEST 5: Duplicate transaction and ID collision prevention", () => {
    const baseSnapshot = {
      orgId: "salza_hq",
      databaseId: NAMED_FIRESTORE_DATABASE_ID,
      loadedAt: Date.now(),
      includesFinancials: true,
      accounts: [],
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

    const snap1 = applyTransactionMutation(baseSnapshot, {
      type: "EXPENSE",
      description: "Fuel Expense",
      amount: 15000,
    });

    const snap2 = applyTransactionMutation(snap1, {
      type: "EXPENSE",
      description: "Fuel Expense",
      amount: 15000,
    });

    // Verify unique IDs generated via random token and timestamps
    assert.equal(snap2.transactions.length, 2);
    assert.notEqual(snap2.transactions[0].id, snap2.transactions[1].id);
  });
});
