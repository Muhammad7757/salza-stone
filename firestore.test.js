const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = "demo-no-project";
const ORG_ID = "salza_hq";
const OWNER_UID = "owner_uid";
const ADMIN_UID = "admin_uid";
const ADMIN_BOB_UID = "admin_bob_uid";
const MANAGER_UID = "manager_uid";
const STAFF_UID = "staff_uid";
const DEACTIVATED_UID = "deactivated_uid";
const NON_MEMBER_UID = "stranger_uid";

before(async () => {
  const rules = fs.readFileSync("./firestore.rules.proposed", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: "127.0.0.1",
      port: 8085,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();

    // Setup base organization and members with security rules disabled (admin context)
    await testEnv.withSecurityRulesDisabled(async (context) => {
      const adminDb = context.firestore();
      
      // 1. Root Org
      await adminDb.collection("organizations").doc(ORG_ID).set({
        orgId: ORG_ID,
        orgName: "Salza Stone Enterprise HQ",
        ownerUid: OWNER_UID,
        ownerEmail: "owner@salzastone.com",
        currency: "PKR",
        version: 1,
        idempotencyKey: "INIT_ORG",
      });

      // 2. Members
      const membersCol = adminDb.collection("organizations").doc(ORG_ID).collection("members");
      
      await membersCol.doc(OWNER_UID).set({
        uid: OWNER_UID,
        email: "owner@salzastone.com",
        role: "ADMIN",
        isActive: true,
        assignedAt: new Date(Date.now() - 100000),
        version: 1,
        idempotencyKey: "INIT_OWNER",
      });

      await membersCol.doc(ADMIN_UID).set({
        uid: ADMIN_UID,
        email: "admin@salzastone.com",
        role: "ADMIN",
        isActive: true,
        assignedAt: new Date(Date.now() - 100000),
        version: 1,
        idempotencyKey: "INIT_ADMIN",
      });

      await membersCol.doc(ADMIN_BOB_UID).set({
        uid: ADMIN_BOB_UID,
        email: "admin_bob@salzastone.com",
        role: "ADMIN",
        isActive: true,
        assignedAt: new Date(Date.now() - 100000),
        version: 1,
        idempotencyKey: "INIT_ADMIN_BOB",
      });

      await membersCol.doc(MANAGER_UID).set({
        uid: MANAGER_UID,
        email: "manager@salzastone.com",
        role: "MANAGER",
        isActive: true,
        assignedAt: new Date(Date.now() - 100000),
        version: 1,
        idempotencyKey: "INIT_MGR",
      });

      await membersCol.doc(STAFF_UID).set({
        uid: STAFF_UID,
        email: "staff@salzastone.com",
        role: "STAFF",
        isActive: true,
        assignedAt: new Date(Date.now() - 100000),
        version: 1,
        idempotencyKey: "INIT_STAFF",
      });

      await membersCol.doc(DEACTIVATED_UID).set({
        uid: DEACTIVATED_UID,
        email: "former_staff@salzastone.com",
        role: "STAFF",
        isActive: false, // Deactivated member
        assignedAt: new Date(Date.now() - 100000),
        version: 1,
        idempotencyKey: "INIT_DEACTIVATED",
      });
    });
  }
});

// --- ORIGINAL TEST SUITE (18 TESTS) ---

test("1. Anonymous access denied across organization data", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("organizations").doc(ORG_ID).collection("raw_blocks").get());
  await assertFails(unauthDb.collection("organizations").doc(ORG_ID).collection("transactions").get());
});

test("2. Non-member access denied", async () => {
  const strangerDb = testEnv.authenticatedContext(NON_MEMBER_UID, { email: "stranger@other.com" }).firestore();
  await assertFails(strangerDb.collection("organizations").doc(ORG_ID).collection("raw_blocks").get());
});

test("3. Deactivated member access denied", async () => {
  const deactivatedDb = testEnv.authenticatedContext(DEACTIVATED_UID, { email: "former_staff@salzastone.com" }).firestore();
  await assertFails(deactivatedDb.collection("organizations").doc(ORG_ID).collection("raw_blocks").get());
});

test("4. Cross-organization access denied", async () => {
  const staffDb = testEnv.authenticatedContext(STAFF_UID, { email: "staff@salzastone.com" }).firestore();
  await assertFails(staffDb.collection("organizations").doc("competitor_hq").collection("raw_blocks").get());
});

test("5. STAFF cannot read financial companion collections", async () => {
  const staffDb = testEnv.authenticatedContext(STAFF_UID, { email: "staff@salzastone.com" }).firestore();
  await assertFails(staffDb.collection("organizations").doc(ORG_ID).collection("raw_block_financials").get());
  await assertFails(staffDb.collection("organizations").doc(ORG_ID).collection("finished_slab_financials").get());
  await assertFails(staffDb.collection("organizations").doc(ORG_ID).collection("accounts").get());
  await assertFails(staffDb.collection("organizations").doc(ORG_ID).collection("transactions").get());
});

test("6. STAFF cannot modify financial fields on raw blocks", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().collection("organizations").doc(ORG_ID).collection("raw_blocks").doc("RF001").set({
      blockNumber: "RF001",
      purchaseDateString: "2026-11-15",
      stoneColor: "White Onyx",
      vehicleNumber: "TK-100",
      weightTons: 25.5,
      cuttingStatus: "RAW",
      purchaseStatus: "PENDING_RATE",
      version: 1,
      idempotencyKey: "INIT_BLOCK_1",
    });
  });

  const staffDb = testEnv.authenticatedContext(STAFF_UID, { email: "staff@salzastone.com" }).firestore();
  await assertFails(staffDb.collection("organizations").doc(ORG_ID).collection("raw_blocks").doc("RF001").update({
    purchaseStatus: "FINALIZED",
    version: 2,
    idempotencyKey: "STAFF_FINALIZE",
  }));
});

test("7. STAFF cannot directly manipulate slab sales quantities", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().collection("organizations").doc(ORG_ID).collection("finished_slabs").doc("SLAB-01").set({
      slabId: "SLAB-01",
      blockNumber: "RF001",
      stoneColor: "White Onyx",
      lengthInches: 100,
      widthInches: 24,
      totalSqft: 16.67,
      soldSqft: 0,
      availableSqft: 16.67,
      quantityPieces: 1,
      status: "IN_STOCK",
      version: 1,
      idempotencyKey: "INIT_SLAB_1",
    });
  });

  const staffDb = testEnv.authenticatedContext(STAFF_UID, { email: "staff@salzastone.com" }).firestore();
  await assertFails(staffDb.collection("organizations").doc(ORG_ID).collection("finished_slabs").doc("SLAB-01").update({
    soldSqft: 10,
    availableSqft: 6.67,
    version: 2,
    idempotencyKey: "STAFF_SLAB_SOLD",
  }));
});

test("8. STAFF cannot modify cutting financial charges", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().collection("organizations").doc(ORG_ID).collection("cutting_records").doc("CUT-01").set({
      recordId: "CUT-01",
      blockNumber: "RF001",
      cutterName: "Haji Cutter",
      dispatchWeightTons: 25.5,
      producedSqft: 0,
      wasteTons: 0,
      wastageSqft: 0,
      status: "DISPATCHED",
      cutterCharges: 250000,
      bladeCharges: 5000,
      laborCharges: 10000,
      loadingUnloadingCharges: 5000,
      transportCharges: 15000,
      totalCuttingCost: 285000,
      paidAmount: 0,
      version: 1,
      idempotencyKey: "INIT_CUT_1",
    });
  });

  const staffDb = testEnv.authenticatedContext(STAFF_UID, { email: "staff@salzastone.com" }).firestore();
  await assertFails(staffDb.collection("organizations").doc(ORG_ID).collection("cutting_records").doc("CUT-01").update({
    bladeCharges: 0,
    totalCuttingCost: 280000,
    version: 2,
    idempotencyKey: "STAFF_CUT_CHARGE",
  }));
});

test("9. MANAGER cannot promote themselves to ADMIN", async () => {
  const managerDb = testEnv.authenticatedContext(MANAGER_UID, { email: "manager@salzastone.com" }).firestore();
  await assertFails(managerDb.collection("organizations").doc(ORG_ID).collection("members").doc(MANAGER_UID).update({
    role: "ADMIN",
    version: 2,
    idempotencyKey: "SELF_PROMOTION",
  }));
});

test("10. MANAGER cannot demote or deactivate the root owner", async () => {
  const managerDb = testEnv.authenticatedContext(MANAGER_UID, { email: "manager@salzastone.com" }).firestore();
  await assertFails(managerDb.collection("organizations").doc(ORG_ID).collection("members").doc(OWNER_UID).update({
    isActive: false,
    version: 2,
    idempotencyKey: "DEACTIVATE_OWNER",
  }));
  await assertFails(managerDb.collection("organizations").doc(ORG_ID).collection("members").doc(OWNER_UID).update({
    role: "STAFF",
    version: 2,
    idempotencyKey: "DEMOTE_OWNER",
  }));
});

test("11. Only root owner can grant another ADMIN role", async () => {
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, { email: "admin@salzastone.com" }).firestore();
  // Secondary ADMIN attempts to promote manager to ADMIN (denied)
  await assertFails(adminDb.collection("organizations").doc(ORG_ID).collection("members").doc(MANAGER_UID).update({
    role: "ADMIN",
    version: 2,
    idempotencyKey: "ADMIN_PROMOTING_ADMIN",
  }));

  const ownerDb = testEnv.authenticatedContext(OWNER_UID, { email: "owner@salzastone.com" }).firestore();
  // Root Owner can promote manager to ADMIN (allowed)
  await assertSucceeds(ownerDb.collection("organizations").doc(ORG_ID).collection("members").doc(MANAGER_UID).update({
    role: "ADMIN",
    version: 2,
    idempotencyKey: "OWNER_PROMOTING_ADMIN",
  }));
});

test("12. Journal lines cannot be updated or deleted", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().collection("organizations").doc(ORG_ID).collection("journal_lines").doc("JL-001").set({
      id: "JL-001",
      journalEntryId: "JE-001",
      accountId: "acc_1010_cash",
      debit: 50000,
      credit: 0,
      version: 1,
      idempotencyKey: "INIT_JL_1",
    });
  });

  const adminDb = testEnv.authenticatedContext(ADMIN_UID, { email: "admin@salzastone.com" }).firestore();
  await assertFails(adminDb.collection("organizations").doc(ORG_ID).collection("journal_lines").doc("JL-001").update({
    debit: 60000,
    version: 2,
  }));
  await assertFails(adminDb.collection("organizations").doc(ORG_ID).collection("journal_lines").doc("JL-001").delete());
});

test("13. Audit logs cannot be updated or deleted", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().collection("organizations").doc(ORG_ID).collection("audit_logs").doc("LOG-001").set({
      idempotencyKey: "INIT_LOG_1",
      action: "BLOCK_DISPATCHED",
      details: "Dispatched RF001 to Haji Cutter",
      authorUid: STAFF_UID,
      authorEmail: "staff@salzastone.com",
      timestamp: new Date(),
    });
  });

  const adminDb = testEnv.authenticatedContext(ADMIN_UID, { email: "admin@salzastone.com" }).firestore();
  await assertFails(adminDb.collection("organizations").doc(ORG_ID).collection("audit_logs").doc("LOG-001").update({
    details: "Altered text",
  }));
  await assertFails(adminDb.collection("organizations").doc(ORG_ID).collection("audit_logs").doc("LOG-001").delete());
});

test("14. Posted transaction core fields cannot be changed", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().collection("organizations").doc(ORG_ID).collection("transactions").doc("TXN-001").set({
      id: "TXN-001",
      date: 1794769200000,
      type: "SALE",
      partyName: "Tariq Marble Mart",
      amount: 150000,
      cashAccountId: "acc_1010_cash",
      paidAmount: 50000,
      paymentStatus: "PARTIALLY_PAID",
      purchaseStatus: "FINALIZED",
      isReversed: false,
      version: 1,
      idempotencyKey: "INIT_TXN_1",
    });
  });

  const managerDb = testEnv.authenticatedContext(MANAGER_UID, { email: "manager@salzastone.com" }).firestore();
  await assertFails(managerDb.collection("organizations").doc(ORG_ID).collection("transactions").doc("TXN-001").update({
    amount: 180000,
    version: 2,
    idempotencyKey: "CHANGE_AMOUNT",
  }));
  await assertFails(managerDb.collection("organizations").doc(ORG_ID).collection("transactions").doc("TXN-001").update({
    partyName: "Other Customer",
    version: 2,
    idempotencyKey: "CHANGE_PARTY",
  }));
});

test("15. Invalid version increments are rejected", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().collection("organizations").doc(ORG_ID).collection("transactions").doc("TXN-002").set({
      id: "TXN-002",
      date: 1794769200000,
      type: "SALE",
      partyName: "Tariq Marble Mart",
      amount: 150000,
      cashAccountId: "acc_1010_cash",
      paidAmount: 0,
      paymentStatus: "UNPAID",
      purchaseStatus: "FINALIZED",
      isReversed: false,
      version: 1,
      idempotencyKey: "INIT_TXN_2",
    });
  });

  const managerDb = testEnv.authenticatedContext(MANAGER_UID, { email: "manager@salzastone.com" }).firestore();
  await assertFails(managerDb.collection("organizations").doc(ORG_ID).collection("transactions").doc("TXN-002").update({
    paidAmount: 50000,
    paymentStatus: "PARTIALLY_PAID",
    version: 5,
    idempotencyKey: "VERSION_JUMP",
  }));
  await assertFails(managerDb.collection("organizations").doc(ORG_ID).collection("transactions").doc("TXN-002").update({
    paidAmount: 50000,
    paymentStatus: "PARTIALLY_PAID",
    version: 1,
    idempotencyKey: "VERSION_STALE",
  }));
});

test("16. Unauthorized account deletion is rejected", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().collection("organizations").doc(ORG_ID).collection("accounts").doc("acc_1010_csh").set({
      id: "acc_1010_csh",
      code: "1010-CSH",
      name: "Cash in Hand",
      category: "ASSET",
      subCategory: "CASH",
      isSystem: true,
      isActive: true,
      openingBalance: 0,
      version: 1,
      idempotencyKey: "INIT_ACC_SYS",
    });
  });

  const managerDb = testEnv.authenticatedContext(MANAGER_UID, { email: "manager@salzastone.com" }).firestore();
  await assertFails(managerDb.collection("organizations").doc(ORG_ID).collection("accounts").doc("acc_1010_csh").delete());

  const adminDb = testEnv.authenticatedContext(ADMIN_UID, { email: "admin@salzastone.com" }).firestore();
  await assertFails(adminDb.collection("organizations").doc(ORG_ID).collection("accounts").doc("acc_1010_csh").delete());
});

test("17. Valid ADMIN and MANAGER operations are allowed", async () => {
  const managerDb = testEnv.authenticatedContext(MANAGER_UID, { email: "manager@salzastone.com" }).firestore();
  
  await assertSucceeds(managerDb.collection("organizations").doc(ORG_ID).collection("transactions").doc("TXN-VALID-01").set({
    id: "TXN-VALID-01",
    date: 1794769200000,
    type: "SALE",
    partyName: "City Tiles",
    amount: 75000,
    cashAccountId: "acc_1010_cash",
    paidAmount: 75000,
    paymentStatus: "PAID",
    purchaseStatus: "FINALIZED",
    isReversed: false,
    version: 1,
    idempotencyKey: "CREATE_TXN_VALID",
  }));

  await assertSucceeds(managerDb.collection("organizations").doc(ORG_ID).collection("journal_entries").doc("JE-VALID-01").set({
    id: "JE-VALID-01",
    transactionId: "TXN-VALID-01",
    date: 1794769200000,
    reference: "INV-75000",
    version: 1,
    idempotencyKey: "CREATE_JE_VALID",
  }));

  await assertSucceeds(managerDb.collection("organizations").doc(ORG_ID).collection("journal_lines").doc("JL-VALID-01").set({
    id: "JL-VALID-01",
    journalEntryId: "JE-VALID-01",
    accountId: "acc_1010_cash",
    debit: 75000,
    credit: 0,
    version: 1,
    idempotencyKey: "CREATE_JL_DEBIT",
  }));

  await assertSucceeds(managerDb.collection("organizations").doc(ORG_ID).collection("journal_lines").doc("JL-VALID-02").set({
    id: "JL-VALID-02",
    journalEntryId: "JE-VALID-01",
    accountId: "acc_4010_rev",
    debit: 0,
    credit: 75000,
    version: 1,
    idempotencyKey: "CREATE_JL_CREDIT",
  }));
});

test("18. Valid STAFF production operations are allowed", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().collection("organizations").doc(ORG_ID).collection("raw_blocks").doc("RF002").set({
      blockNumber: "RF002",
      purchaseDateString: "2026-11-15",
      stoneColor: "Taunsa Pink",
      vehicleNumber: "TK-202",
      weightTons: 30.0,
      cuttingStatus: "RAW",
      purchaseStatus: "FINALIZED",
      version: 1,
      idempotencyKey: "INIT_BLOCK_2",
    });
  });

  const staffDb = testEnv.authenticatedContext(STAFF_UID, { email: "staff@salzastone.com" }).firestore();

  await assertSucceeds(staffDb.collection("organizations").doc(ORG_ID).collection("raw_blocks").doc("RF002").get());

  await assertSucceeds(staffDb.collection("organizations").doc(ORG_ID).collection("raw_blocks").doc("RF002").update({
    cuttingStatus: "IN_CUTTING",
    cuttingCompany: "Pak Cutting Works",
    version: 2,
    idempotencyKey: "STAFF_DISPATCH_BLOCK",
  }));

  await assertSucceeds(staffDb.collection("organizations").doc(ORG_ID).collection("cutting_records").doc("CUT-02").set({
    recordId: "CUT-02",
    blockNumber: "RF002",
    cutterName: "Pak Cutting Works",
    dispatchWeightTons: 30.0,
    producedSqft: 0,
    wasteTons: 0,
    wastageSqft: 0,
    status: "DISPATCHED",
    cutterCharges: 0,
    bladeCharges: 0,
    laborCharges: 0,
    loadingUnloadingCharges: 0,
    transportCharges: 0,
    totalCuttingCost: 0,
    paidAmount: 0,
    version: 1,
    idempotencyKey: "STAFF_CREATE_CUT",
  }));

  await assertSucceeds(staffDb.collection("organizations").doc(ORG_ID).collection("audit_logs").doc("LOG-STAFF-01").set({
    idempotencyKey: "LOG_STAFF_1",
    action: "BLOCK_DISPATCHED",
    details: "Dispatched RF002 to Pak Cutting Works",
    authorUid: STAFF_UID,
    authorEmail: "staff@salzastone.com",
    timestamp: new Date(Date.now() - 1000),
  }));
});

// --- NEW REGRESSION TESTS COVERING ALL AUDIT VULNERABILITIES (TESTS 19-28) ---

test("19. ADMIN/MANAGER cannot change existing account openingBalance", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().collection("organizations").doc(ORG_ID).collection("accounts").doc("acc_cust_tariq").set({
      id: "acc_cust_tariq",
      code: "1200-TAR",
      name: "Tariq Marble - Customer Receivable",
      category: "ASSET",
      subCategory: "RECEIVABLE",
      partyType: "CUSTOMER",
      isSystem: false,
      isActive: true,
      openingBalance: 100000,
      version: 1,
      idempotencyKey: "INIT_ACC_TARIQ",
    });
  });

  const managerDb = testEnv.authenticatedContext(MANAGER_UID, { email: "manager@salzastone.com" }).firestore();
  // Attempt to alter openingBalance must fail
  await assertFails(managerDb.collection("organizations").doc(ORG_ID).collection("accounts").doc("acc_cust_tariq").update({
    openingBalance: 500000,
    version: 2,
    idempotencyKey: "ALTER_OPENING_BAL",
  }));

  const adminDb = testEnv.authenticatedContext(ADMIN_UID, { email: "admin@salzastone.com" }).firestore();
  await assertFails(adminDb.collection("organizations").doc(ORG_ID).collection("accounts").doc("acc_cust_tariq").update({
    openingBalance: 500000,
    version: 2,
    idempotencyKey: "ADMIN_ALTER_OPENING_BAL",
  }));

  // Legitimate update (updating name/isActive without changing openingBalance) must succeed
  await assertSucceeds(managerDb.collection("organizations").doc(ORG_ID).collection("accounts").doc("acc_cust_tariq").update({
    name: "Tariq Marble & Tiles - Customer Receivable",
    version: 2,
    idempotencyKey: "UPDATE_ACC_NAME",
  }));
});

test("20. Finalized purchase rate/weight tampering is rejected", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().collection("organizations").doc(ORG_ID).collection("transactions").doc("TXN-PUR-FINAL").set({
      id: "TXN-PUR-FINAL",
      date: 1794769200000,
      type: "PURCHASE",
      partyName: "Aimal Khan",
      amount: 600000,
      cashAccountId: "acc_1010_cash",
      weightTons: 30.0,
      ratePerTon: 20000.0,
      paidAmount: 600000,
      paymentStatus: "PAID",
      purchaseStatus: "FINALIZED",
      isReversed: false,
      version: 1,
      idempotencyKey: "INIT_PUR_FINAL",
    });
  });

  const managerDb = testEnv.authenticatedContext(MANAGER_UID, { email: "manager@salzastone.com" }).firestore();

  // Tampering ratePerTon while keeping amount unchanged must fail
  await assertFails(managerDb.collection("organizations").doc(ORG_ID).collection("transactions").doc("TXN-PUR-FINAL").update({
    ratePerTon: 30000.0,
    version: 2,
    idempotencyKey: "TAMPER_RATE",
  }));

  // Tampering weightTons must fail
  await assertFails(managerDb.collection("organizations").doc(ORG_ID).collection("transactions").doc("TXN-PUR-FINAL").update({
    weightTons: 20.0,
    version: 2,
    idempotencyKey: "TAMPER_WEIGHT",
  }));
});

test("21. Finalized purchase cannot regress to PENDING_RATE", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().collection("organizations").doc(ORG_ID).collection("transactions").doc("TXN-PUR-FINAL-2").set({
      id: "TXN-PUR-FINAL-2",
      date: 1794769200000,
      type: "PURCHASE",
      partyName: "Aimal Khan",
      amount: 600000,
      cashAccountId: "acc_1010_cash",
      weightTons: 30.0,
      ratePerTon: 20000.0,
      purchaseStatus: "FINALIZED",
      isReversed: false,
      version: 1,
      idempotencyKey: "INIT_PUR_FINAL_2",
    });
  });

  const adminDb = testEnv.authenticatedContext(ADMIN_UID, { email: "admin@salzastone.com" }).firestore();

  // Attempting to revert from FINALIZED back to PENDING_RATE must fail
  await assertFails(adminDb.collection("organizations").doc(ORG_ID).collection("transactions").doc("TXN-PUR-FINAL-2").update({
    purchaseStatus: "PENDING_RATE",
    version: 2,
    idempotencyKey: "REGRESS_PURCHASE_STATUS",
  }));
});

test("22. Secondary ADMIN cannot deactivate another ADMIN", async () => {
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, { email: "admin@salzastone.com" }).firestore();

  // Secondary ADMIN (admin_uid) attempts to deactivate peer ADMIN (admin_bob_uid) -> MUST FAIL
  await assertFails(adminDb.collection("organizations").doc(ORG_ID).collection("members").doc(ADMIN_BOB_UID).update({
    isActive: false,
    version: 2,
    idempotencyKey: "ADMIN_DEACTIVATE_PEER",
  }));
});

test("23. Negative or fractional slab quantity is rejected", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().collection("organizations").doc(ORG_ID).collection("finished_slabs").doc("SLAB-TEST-QTY").set({
      slabId: "SLAB-TEST-QTY",
      blockNumber: "RF001",
      stoneColor: "Taunsa Pink",
      lengthInches: 100,
      widthInches: 24,
      totalSqft: 16.67,
      soldSqft: 0,
      availableSqft: 16.67,
      quantityPieces: 5,
      status: "IN_STOCK",
      version: 1,
      idempotencyKey: "INIT_SLAB_QTY",
    });
  });

  const staffDb = testEnv.authenticatedContext(STAFF_UID, { email: "staff@salzastone.com" }).firestore();

  // Negative quantityPieces must fail
  await assertFails(staffDb.collection("organizations").doc(ORG_ID).collection("finished_slabs").doc("SLAB-TEST-QTY").update({
    quantityPieces: -2,
    version: 2,
    idempotencyKey: "NEG_SLAB_QTY",
  }));

  // Fractional quantityPieces must fail
  await assertFails(staffDb.collection("organizations").doc(ORG_ID).collection("finished_slabs").doc("SLAB-TEST-QTY").update({
    quantityPieces: 3.5,
    version: 2,
    idempotencyKey: "FRAC_SLAB_QTY",
  }));

  // Valid non-negative integer quantityPieces update by staff succeeds
  await assertSucceeds(staffDb.collection("organizations").doc(ORG_ID).collection("finished_slabs").doc("SLAB-TEST-QTY").update({
    quantityPieces: 4,
    version: 2,
    idempotencyKey: "VALID_SLAB_QTY",
  }));
});

test("24. Negative cutting wastage and invalid status are rejected", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().collection("organizations").doc(ORG_ID).collection("cutting_records").doc("CUT-TEST-METRICS").set({
      recordId: "CUT-TEST-METRICS",
      blockNumber: "RF002",
      cutterName: "Pak Cutting Works",
      dispatchWeightTons: 30.0,
      producedSqft: 0,
      wasteTons: 0,
      wastageSqft: 0,
      status: "DISPATCHED",
      cutterCharges: 0,
      bladeCharges: 0,
      laborCharges: 0,
      loadingUnloadingCharges: 0,
      transportCharges: 0,
      totalCuttingCost: 0,
      paidAmount: 0,
      version: 1,
      idempotencyKey: "INIT_CUT_METRICS",
    });
  });

  const staffDb = testEnv.authenticatedContext(STAFF_UID, { email: "staff@salzastone.com" }).firestore();

  // Negative wasteTons must fail
  await assertFails(staffDb.collection("organizations").doc(ORG_ID).collection("cutting_records").doc("CUT-TEST-METRICS").update({
    wasteTons: -5.0,
    version: 2,
    idempotencyKey: "NEG_WASTE",
  }));

  // Negative wastageSqft must fail
  await assertFails(staffDb.collection("organizations").doc(ORG_ID).collection("cutting_records").doc("CUT-TEST-METRICS").update({
    wastageSqft: -100.0,
    version: 2,
    idempotencyKey: "NEG_WASTE_SQFT",
  }));

  // Invalid status string must fail
  await assertFails(staffDb.collection("organizations").doc(ORG_ID).collection("cutting_records").doc("CUT-TEST-METRICS").update({
    status: "BOGUS_STATUS",
    version: 2,
    idempotencyKey: "INVALID_STATUS",
  }));

  // Valid non-negative yield completion by staff succeeds
  await assertSucceeds(staffDb.collection("organizations").doc(ORG_ID).collection("cutting_records").doc("CUT-TEST-METRICS").update({
    producedSqft: 1800.0,
    wasteTons: 4.5,
    wastageSqft: 120.0,
    status: "COMPLETED",
    completionDateString: "2026-11-20",
    version: 2,
    idempotencyKey: "VALID_COMPLETION",
  }));
});

test("25. Legitimate pending-rate finalization succeeds using the actual application workflow", async () => {
  // 1. Initial pending-rate purchase voucher exists (amount is freight, rate is 0)
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().collection("organizations").doc(ORG_ID).collection("transactions").doc("TXN-RF003").set({
      id: "TXN-RF003",
      date: 1794769200000,
      type: "PURCHASE",
      partyName: "Aimal Khan",
      amount: 85000, // freight amount
      cashAccountId: "acc_1010_cash",
      weightTons: 28.45,
      ratePerTon: 0,
      purchaseStatus: "PENDING_RATE",
      isReversed: false,
      version: 1,
      idempotencyKey: "INIT_PENDING_TXN",
    });

    await context.firestore().collection("organizations").doc(ORG_ID).collection("raw_blocks").doc("RF003").set({
      blockNumber: "RF003",
      purchaseDateString: "2026-11-16",
      stoneColor: "Royal Fancy",
      vehicleNumber: "TK-9921",
      weightTons: 28.45,
      cuttingStatus: "RAW",
      purchaseStatus: "PENDING_RATE",
      version: 1,
      idempotencyKey: "INIT_PENDING_BLOCK",
    });
  });

  const managerDb = testEnv.authenticatedContext(MANAGER_UID, { email: "manager@salzastone.com" }).firestore();

  // Android AccountingEngine posts a new deterministic TXN-FIN-<blockNumber> voucher for stone purchase amount
  await assertSucceeds(managerDb.collection("organizations").doc(ORG_ID).collection("transactions").doc("TXN-FIN-RF003").set({
    id: "TXN-FIN-RF003",
    date: 1794769200000,
    type: "PURCHASE",
    partyName: "Aimal Khan",
    amount: 711250, // 28.45 * 25,000
    cashAccountId: "acc_1010_cash",
    weightTons: 28.45,
    ratePerTon: 25000,
    purchaseStatus: "FINALIZED",
    isReversed: false,
    version: 1,
    idempotencyKey: "FINALIZE_RATE_TXN",
  }));

  // Block is transitioned to FINALIZED
  await assertSucceeds(managerDb.collection("organizations").doc(ORG_ID).collection("raw_blocks").doc("RF003").update({
    purchaseStatus: "FINALIZED",
    version: 2,
    idempotencyKey: "FINALIZE_BLOCK_RATE",
  }));
});

test("26. Arbitrary purchase status on transaction creation is rejected", async () => {
  const managerDb = testEnv.authenticatedContext(MANAGER_UID, { email: "manager@salzastone.com" }).firestore();
  await assertFails(managerDb.collection("organizations").doc(ORG_ID).collection("transactions").doc("TXN-BOGUS-STATUS").set({
    id: "TXN-BOGUS-STATUS",
    date: 1794769200000,
    type: "PURCHASE",
    partyName: "Aimal Khan",
    amount: 100000,
    cashAccountId: "acc_1010_cash",
    purchaseStatus: "INVALID_STATUS", // Not in ['FINALIZED', 'PENDING_RATE', 'FINALIZED_LATER']
    isReversed: false,
    version: 1,
    idempotencyKey: "BOGUS_STATUS_CREATE",
  }));
});

test("27. Root owner CAN deactivate another ADMIN", async () => {
  const ownerDb = testEnv.authenticatedContext(OWNER_UID, { email: "owner@salzastone.com" }).firestore();

  // Root Owner deactivates admin_bob_uid -> MUST SUCCEED
  await assertSucceeds(ownerDb.collection("organizations").doc(ORG_ID).collection("members").doc(ADMIN_BOB_UID).update({
    isActive: false,
    version: 2,
    idempotencyKey: "OWNER_DEACTIVATE_ADMIN",
  }));
});

test("28. Replayed operations with stale version are rejected", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().collection("organizations").doc(ORG_ID).collection("raw_blocks").doc("RF004").set({
      blockNumber: "RF004",
      purchaseDateString: "2026-11-16",
      stoneColor: "Taunsa Pink",
      vehicleNumber: "TK-404",
      weightTons: 20.0,
      cuttingStatus: "RAW",
      purchaseStatus: "FINALIZED",
      version: 5,
      idempotencyKey: "INIT_BLOCK_4",
    });
  });

  const staffDb = testEnv.authenticatedContext(STAFF_UID, { email: "staff@salzastone.com" }).firestore();

  // Replaying with old version 4 or current version 5 must fail
  await assertFails(staffDb.collection("organizations").doc(ORG_ID).collection("raw_blocks").doc("RF004").update({
    cuttingStatus: "IN_CUTTING",
    version: 4,
    idempotencyKey: "REPLAY_OLD_VER",
  }));

  await assertFails(staffDb.collection("organizations").doc(ORG_ID).collection("raw_blocks").doc("RF004").update({
    cuttingStatus: "IN_CUTTING",
    version: 5,
    idempotencyKey: "REPLAY_SAME_VER",
  }));

  // Correct increment (5 -> 6) succeeds
  await assertSucceeds(staffDb.collection("organizations").doc(ORG_ID).collection("raw_blocks").doc("RF004").update({
    cuttingStatus: "IN_CUTTING",
    version: 6,
    idempotencyKey: "VALID_INCREMENT",
  }));
});

test("29. Existing PENDING_RATE transaction cannot change purchaseStatus", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().collection("organizations").doc(ORG_ID).collection("transactions").doc("TXN-PENDING-29").set({
      id: "TXN-PENDING-29",
      date: 1794769200000,
      type: "PURCHASE",
      partyName: "Aimal Khan",
      amount: 50000, // freight amount
      cashAccountId: "acc_1010_cash",
      weightTons: 25.0,
      ratePerTon: 0,
      purchaseStatus: "PENDING_RATE",
      isReversed: false,
      version: 1,
      idempotencyKey: "INIT_P29",
    });
  });

  const managerDb = testEnv.authenticatedContext(MANAGER_UID, { email: "manager@salzastone.com" }).firestore();

  // Attempting to mutate purchaseStatus directly on the voucher must fail
  await assertFails(managerDb.collection("organizations").doc(ORG_ID).collection("transactions").doc("TXN-PENDING-29").update({
    purchaseStatus: "FINALIZED",
    version: 2,
    idempotencyKey: "MUTATE_STATUS_29",
  }));
});

test("30. Existing transaction cannot change ratePerTon or weightTons", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().collection("organizations").doc(ORG_ID).collection("transactions").doc("TXN-PENDING-30").set({
      id: "TXN-PENDING-30",
      date: 1794769200000,
      type: "PURCHASE",
      partyName: "Aimal Khan",
      amount: 50000,
      cashAccountId: "acc_1010_cash",
      weightTons: 25.0,
      ratePerTon: 0,
      purchaseStatus: "PENDING_RATE",
      isReversed: false,
      version: 1,
      idempotencyKey: "INIT_P30",
    });
  });

  const managerDb = testEnv.authenticatedContext(MANAGER_UID, { email: "manager@salzastone.com" }).firestore();

  // Mutating ratePerTon must fail
  await assertFails(managerDb.collection("organizations").doc(ORG_ID).collection("transactions").doc("TXN-PENDING-30").update({
    ratePerTon: 22000,
    version: 2,
    idempotencyKey: "MUTATE_RATE_30",
  }));

  // Mutating weightTons must fail
  await assertFails(managerDb.collection("organizations").doc(ORG_ID).collection("transactions").doc("TXN-PENDING-30").update({
    weightTons: 28.0,
    version: 2,
    idempotencyKey: "MUTATE_WEIGHT_30",
  }));
});

test("31. Existing transaction can still receive a legitimate payment settlement update", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().collection("organizations").doc(ORG_ID).collection("transactions").doc("TXN-UNPAID-31").set({
      id: "TXN-UNPAID-31",
      date: 1794769200000,
      type: "PURCHASE",
      partyName: "Aimal Khan",
      amount: 600000,
      cashAccountId: "acc_1010_cash",
      paidAmount: 0,
      paymentStatus: "UNPAID",
      purchaseStatus: "FINALIZED",
      isReversed: false,
      version: 1,
      idempotencyKey: "INIT_UNPAID_31",
    });
  });

  const managerDb = testEnv.authenticatedContext(MANAGER_UID, { email: "manager@salzastone.com" }).firestore();

  // Legitimate payment settlement (paidAmount, paymentStatus, notes) must succeed
  await assertSucceeds(managerDb.collection("organizations").doc(ORG_ID).collection("transactions").doc("TXN-UNPAID-31").update({
    paidAmount: 600000,
    paymentStatus: "PAID",
    notes: "Cleared via online bank transfer",
    version: 2,
    idempotencyKey: "SETTLE_TXN_31",
  }));
});

test("32. Invalid cuttingStatus on raw block update is rejected", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().collection("organizations").doc(ORG_ID).collection("raw_blocks").doc("BLK-32").set({
      blockNumber: "BLK-32",
      purchaseDateString: "2026-11-18",
      stoneColor: "Taunsa Pink",
      weightTons: 20.0,
      cuttingStatus: "RAW",
      purchaseStatus: "FINALIZED",
      version: 1,
      idempotencyKey: "INIT_BLK_32",
    });
  });

  const staffDb = testEnv.authenticatedContext(STAFF_UID, { email: "staff@salzastone.com" }).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, { email: "admin@salzastone.com" }).firestore();

  // Non-whitelisted cutting status by staff must fail
  await assertFails(staffDb.collection("organizations").doc(ORG_ID).collection("raw_blocks").doc("BLK-32").update({
    cuttingStatus: "CHOPPED",
    version: 2,
    idempotencyKey: "INVALID_STATUS_STAFF",
  }));

  // Non-whitelisted cutting status by admin must also fail
  await assertFails(adminDb.collection("organizations").doc(ORG_ID).collection("raw_blocks").doc("BLK-32").update({
    cuttingStatus: "INVALID_STATUS",
    version: 2,
    idempotencyKey: "INVALID_STATUS_ADMIN",
  }));
});

test("33. Valid cuttingStatus transitions remain allowed", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().collection("organizations").doc(ORG_ID).collection("raw_blocks").doc("BLK-33").set({
      blockNumber: "BLK-33",
      purchaseDateString: "2026-11-18",
      stoneColor: "Taunsa Pink",
      weightTons: 25.0,
      cuttingStatus: "RAW",
      purchaseStatus: "FINALIZED",
      version: 1,
      idempotencyKey: "INIT_BLK_33",
    });
  });

  const staffDb = testEnv.authenticatedContext(STAFF_UID, { email: "staff@salzastone.com" }).firestore();

  // 1. Dispatching to cutting: RAW -> IN_CUTTING succeeds
  await assertSucceeds(staffDb.collection("organizations").doc(ORG_ID).collection("raw_blocks").doc("BLK-33").update({
    cuttingStatus: "IN_CUTTING",
    cuttingCompany: "Pak Cutting Works",
    version: 2,
    idempotencyKey: "DISPATCH_33",
  }));

  // 2. Production completion: IN_CUTTING -> SLICED succeeds
  await assertSucceeds(staffDb.collection("organizations").doc(ORG_ID).collection("raw_blocks").doc("BLK-33").update({
    cuttingStatus: "SLICED",
    producedSqft: 1500.0,
    version: 3,
    idempotencyKey: "SLICE_33",
  }));

  // 3. Regressing from SLICED back to RAW must fail
  await assertFails(staffDb.collection("organizations").doc(ORG_ID).collection("raw_blocks").doc("BLK-33").update({
    cuttingStatus: "RAW",
    version: 4,
    idempotencyKey: "REGRESS_SLICED_33",
  }));
});

test("34. Actual Android pending-rate finalization still succeeds by creating a new TXN-FIN voucher and updating raw_blocks", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    // Original pending-rate transaction voucher (amount is freight)
    await context.firestore().collection("organizations").doc(ORG_ID).collection("transactions").doc("TXN-BLK-34").set({
      id: "TXN-BLK-34",
      date: 1794769200000,
      type: "PURCHASE",
      partyName: "Haji Stone Quarry",
      amount: 75000,
      cashAccountId: "acc_1010_cash",
      weightTons: 26.5,
      ratePerTon: 0,
      purchaseStatus: "PENDING_RATE",
      isReversed: false,
      version: 1,
      idempotencyKey: "INIT_TXN_34",
    });

    // Original raw block in pending rate
    await context.firestore().collection("organizations").doc(ORG_ID).collection("raw_blocks").doc("BLK-34").set({
      blockNumber: "BLK-34",
      purchaseDateString: "2026-11-18",
      stoneColor: "Taunsa Pink",
      weightTons: 26.5,
      cuttingStatus: "RAW",
      purchaseStatus: "PENDING_RATE",
      version: 1,
      idempotencyKey: "INIT_BLK_34",
    });
  });

  const managerDb = testEnv.authenticatedContext(MANAGER_UID, { email: "manager@salzastone.com" }).firestore();

  // Step 1: Create new deterministic TXN-FIN-<blockNumber> voucher for stone purchase amount
  await assertSucceeds(managerDb.collection("organizations").doc(ORG_ID).collection("transactions").doc("TXN-FIN-BLK-34").set({
    id: "TXN-FIN-BLK-34",
    date: 1794769200000,
    type: "PURCHASE",
    partyName: "Haji Stone Quarry",
    amount: 662500, // 26.5 * 25,000
    cashAccountId: "acc_1010_cash",
    weightTons: 26.5,
    ratePerTon: 25000,
    purchaseStatus: "FINALIZED",
    isReversed: false,
    version: 1,
    idempotencyKey: "CREATE_FIN_34",
  }));

  // Step 2: Post double-entry journal entry and lines for stone payable
  await assertSucceeds(managerDb.collection("organizations").doc(ORG_ID).collection("journal_entries").doc("JE-TXN-FIN-BLK-34").set({
    id: "JE-TXN-FIN-BLK-34",
    transactionId: "TXN-FIN-BLK-34",
    date: 1794769200000,
    reference: "FIN-RATE-BLK-34",
    version: 1,
    idempotencyKey: "CREATE_JE_FIN_34",
  }));

  await assertSucceeds(managerDb.collection("organizations").doc(ORG_ID).collection("journal_lines").doc("JL-FIN-34-DR").set({
    id: "JL-FIN-34-DR",
    journalEntryId: "JE-TXN-FIN-BLK-34",
    accountId: "acc_1030_raw_inventory",
    debit: 662500,
    credit: 0,
    version: 1,
    idempotencyKey: "CREATE_JL_FIN_34_DR",
  }));

  await assertSucceeds(managerDb.collection("organizations").doc(ORG_ID).collection("journal_lines").doc("JL-FIN-34-CR").set({
    id: "JL-FIN-34-CR",
    journalEntryId: "JE-TXN-FIN-BLK-34",
    accountId: "acc_2010_ap",
    debit: 0,
    credit: 662500,
    version: 1,
    idempotencyKey: "CREATE_JL_FIN_34_CR",
  }));

  // Step 3: Transition raw_blocks purchaseStatus to FINALIZED
  await assertSucceeds(managerDb.collection("organizations").doc(ORG_ID).collection("raw_blocks").doc("BLK-34").update({
    purchaseStatus: "FINALIZED",
    version: 2,
    idempotencyKey: "FINALIZE_BLK_34",
  }));
});

test("35. Duplicate finalization cannot overwrite an existing finalized voucher", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    // Pre-existing finalized TXN-FIN voucher
    await context.firestore().collection("organizations").doc(ORG_ID).collection("transactions").doc("TXN-FIN-BLK-35").set({
      id: "TXN-FIN-BLK-35",
      date: 1794769200000,
      type: "PURCHASE",
      partyName: "Haji Stone Quarry",
      amount: 662500,
      cashAccountId: "acc_1010_cash",
      weightTons: 26.5,
      ratePerTon: 25000,
      purchaseStatus: "FINALIZED",
      isReversed: false,
      version: 1,
      idempotencyKey: "INIT_FIN_35",
    });

    await context.firestore().collection("organizations").doc(ORG_ID).collection("journal_entries").doc("JE-TXN-FIN-BLK-35").set({
      id: "JE-TXN-FIN-BLK-35",
      transactionId: "TXN-FIN-BLK-35",
      date: 1794769200000,
      reference: "FIN-RATE-BLK-35",
      version: 1,
      idempotencyKey: "INIT_JE_FIN_35",
    });
  });

  const managerDb = testEnv.authenticatedContext(MANAGER_UID, { email: "manager@salzastone.com" }).firestore();

  // 1. Attempting to overwrite existing finalized voucher with different amount via set() must fail
  await assertFails(managerDb.collection("organizations").doc(ORG_ID).collection("transactions").doc("TXN-FIN-BLK-35").set({
    id: "TXN-FIN-BLK-35",
    date: 1794769200000,
    type: "PURCHASE",
    partyName: "Haji Stone Quarry",
    amount: 800000, // Altered amount
    cashAccountId: "acc_1010_cash",
    weightTons: 26.5,
    ratePerTon: 30000,
    purchaseStatus: "FINALIZED",
    isReversed: false,
    version: 2,
    idempotencyKey: "DUPLICATE_FIN_OVERWRITE",
  }));

  // 2. Attempting to mutate ratePerTon or weightTons on the existing voucher must fail
  await assertFails(managerDb.collection("organizations").doc(ORG_ID).collection("transactions").doc("TXN-FIN-BLK-35").update({
    ratePerTon: 30000,
    version: 2,
    idempotencyKey: "DUPLICATE_FIN_UPDATE",
  }));

  // 3. Attempting to overwrite journal entry must fail (immutable once posted)
  await assertFails(managerDb.collection("organizations").doc(ORG_ID).collection("journal_entries").doc("JE-TXN-FIN-BLK-35").update({
    reference: "MODIFIED_REF",
    version: 2,
    idempotencyKey: "DUPLICATE_JE_UPDATE",
  }));
});

// --- PHASE 3C-8: MIGRATION BLOCKER & FINANCIAL SEPARATION TESTS (TESTS 36-40) ---

test("36. Historical raw_blocks exceptions (REVISED/REVERSED/0-weight) are Root-Owner-only while operational splits enforce ADMIN/MANAGER vs STAFF rules", async () => {
  const ownerDb = testEnv.authenticatedContext(OWNER_UID, { email: "owner@salzastone.com" }).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, { email: "admin@salzastone.com" }).firestore();
  const managerDb = testEnv.authenticatedContext(MANAGER_UID, { email: "manager@salzastone.com" }).firestore();
  const staffDb = testEnv.authenticatedContext(STAFF_UID, { email: "staff@salzastone.com" }).firestore();

  // 1. Operational raw_block with PROCESSING & PENDING_RATE succeeds for ADMIN/MANAGER
  await assertSucceeds(adminDb.collection("organizations").doc(ORG_ID).collection("raw_blocks").doc("RF003").set({
    blockNumber: "RF003",
    purchaseDate: 1794769200000,
    purchaseDateString: "2026-11-16",
    stoneColor: "Red Fantasy",
    vehicleNumber: "TK-9921",
    weightTons: 28.45,
    cuttingStatus: "PROCESSING",
    purchaseStatus: "PENDING_RATE",
    producedSqft: 0,
    version: 1,
    idempotencyKey: "MIG_RB_RF003",
  }));

  // 2. Historical REVISED / REVERSED raw block on create is strictly Root-Owner-only (ADMIN/MANAGER denied)
  const historicalRevBlock = {
    blockNumber: "REV-BLK-01",
    purchaseDate: 1794769200000,
    purchaseDateString: "2026-11-16",
    stoneColor: "paradiso",
    vehicleNumber: "TK-000",
    weightTons: 0,
    cuttingStatus: "REVERSED",
    purchaseStatus: "REVERSED",
    producedSqft: 0,
    version: 1,
    idempotencyKey: "MIG_RB_REV01",
  };
  await assertFails(managerDb.collection("organizations").doc(ORG_ID).collection("raw_blocks").doc("REV-BLK-01").set(historicalRevBlock));
  await assertFails(adminDb.collection("organizations").doc(ORG_ID).collection("raw_blocks").doc("REV-BLK-01").set(historicalRevBlock));
  await assertSucceeds(ownerDb.collection("organizations").doc(ORG_ID).collection("raw_blocks").doc("REV-BLK-01").set(historicalRevBlock));

  await assertFails(adminDb.collection("organizations").doc(ORG_ID).collection("raw_blocks").doc("REV-BLK-02").set({
    blockNumber: "REV-BLK-02",
    purchaseDate: 1794769200000,
    purchaseDateString: "2026-11-16",
    stoneColor: "paradiso",
    vehicleNumber: "TK-001",
    weightTons: 12,
    cuttingStatus: "RAW",
    purchaseStatus: "REVISED",
    producedSqft: 0,
    version: 1,
    idempotencyKey: "MIG_RB_REV02",
  }));
  await assertSucceeds(ownerDb.collection("organizations").doc(ORG_ID).collection("raw_blocks").doc("REV-BLK-02").set({
    blockNumber: "REV-BLK-02",
    purchaseDate: 1794769200000,
    purchaseDateString: "2026-11-16",
    stoneColor: "paradiso",
    vehicleNumber: "TK-001",
    weightTons: 12,
    cuttingStatus: "RAW",
    purchaseStatus: "REVISED",
    producedSqft: 0,
    version: 1,
    idempotencyKey: "MIG_RB_REV02",
  }));

  // 3. Embedding financial fields directly inside raw_blocks operational doc must FAIL even for Root Owner
  await assertFails(ownerDb.collection("organizations").doc(ORG_ID).collection("raw_blocks").doc("BLK-LEAK").set({
    blockNumber: "BLK-LEAK",
    stoneColor: "Red Fantasy",
    weightTons: 15.0,
    cuttingStatus: "RAW",
    purchaseStatus: "FINALIZED",
    totalLandedCost: 300000,
    version: 1,
    idempotencyKey: "MIG_RB_LEAK",
  }));

  // 4. Financial companion doc succeeds for ADMIN and is readable by ADMIN & MANAGER, but DENIED to STAFF
  await assertSucceeds(adminDb.collection("organizations").doc(ORG_ID).collection("raw_block_financials").doc("RF003").set({
    blockNumber: "RF003",
    supplierName: "Aimal Khan",
    ratePerTon: 0,
    purchaseCost: 0,
    freightCost: 85000,
    totalLandedCost: 85000,
    cuttingCost: 321850,
    version: 1,
    idempotencyKey: "MIG_RBF_RF003",
  }));

  await assertSucceeds(managerDb.collection("organizations").doc(ORG_ID).collection("raw_block_financials").doc("RF003").get());
  await assertFails(staffDb.collection("organizations").doc(ORG_ID).collection("raw_block_financials").doc("RF003").get());
  await assertFails(staffDb.collection("organizations").doc(ORG_ID).collection("raw_block_financials").doc("RF003").set({
    blockNumber: "RF003",
    totalLandedCost: 1,
    version: 1,
    idempotencyKey: "STAFF_RBF_WRITE",
  }));

  // 5. STAFF cannot mark a raw block REVERSED or transition SLICED back to RAW
  await assertFails(staffDb.collection("organizations").doc(ORG_ID).collection("raw_blocks").doc("RF003").update({
    cuttingStatus: "REVERSED",
    version: 2,
    idempotencyKey: "STAFF_REV_BLK",
  }));
});

test("37. Historical finished_slabs (PARTIALLY_SOLD, SOLD_OUT, REVERSED) are Root-Owner-only and enforce STAFF financial isolation", async () => {
  const ownerDb = testEnv.authenticatedContext(OWNER_UID, { email: "owner@salzastone.com" }).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, { email: "admin@salzastone.com" }).firestore();
  const managerDb = testEnv.authenticatedContext(MANAGER_UID, { email: "manager@salzastone.com" }).firestore();
  const staffDb = testEnv.authenticatedContext(STAFF_UID, { email: "staff@salzastone.com" }).firestore();

  const partialSlab = {
    slabId: "SLB-HIST-1",
    blockNumber: "PR005",
    stoneColor: "paradiso",
    dateProduced: 1794855600000,
    totalSqft: 601.1666666666666,
    soldSqft: 374.83,
    availableSqft: 226.3366666666666,
    status: "PARTIALLY_SOLD",
    lengthInches: 98,
    widthInches: 24,
    quantityPieces: 36,
    notes: "Historical partial slab",
    version: 1,
    idempotencyKey: "MIG_SLAB_HIST_1",
  };

  // 1. Ordinary ADMIN, MANAGER, and STAFF are denied creating pre-sold historical slabs
  await assertFails(adminDb.collection("organizations").doc(ORG_ID).collection("finished_slabs").doc("SLB-HIST-1").set(partialSlab));
  await assertFails(managerDb.collection("organizations").doc(ORG_ID).collection("finished_slabs").doc("SLB-HIST-1").set(partialSlab));
  await assertFails(staffDb.collection("organizations").doc(ORG_ID).collection("finished_slabs").doc("SLB-HIST-1").set(partialSlab));

  // Root Owner succeeds creating historical partially-sold, SOLD_OUT, and 0-sqft REVERSED slabs
  await assertSucceeds(ownerDb.collection("organizations").doc(ORG_ID).collection("finished_slabs").doc("SLB-HIST-1").set(partialSlab));
  await assertSucceeds(ownerDb.collection("organizations").doc(ORG_ID).collection("finished_slabs").doc("SLB-HIST-2").set({
    slabId: "SLB-HIST-2",
    blockNumber: "PR005",
    stoneColor: "paradiso",
    dateProduced: 1794855600000,
    totalSqft: 300.0,
    soldSqft: 300.0,
    availableSqft: 0.0,
    status: "SOLD_OUT",
    lengthInches: 90,
    widthInches: 24,
    quantityPieces: 0,
    version: 1,
    idempotencyKey: "MIG_SLAB_HIST_2",
  }));
  await assertSucceeds(ownerDb.collection("organizations").doc(ORG_ID).collection("finished_slabs").doc("SLB-HIST-REV").set({
    slabId: "SLB-HIST-REV",
    blockNumber: "PR005",
    stoneColor: "paradiso",
    dateProduced: 1794855600000,
    totalSqft: 0,
    soldSqft: 0,
    availableSqft: 0,
    status: "REVERSED",
    lengthInches: 0,
    widthInches: 0,
    quantityPieces: 0,
    version: 1,
    idempotencyKey: "MIG_SLAB_HIST_REV",
  }));

  // 2. Normal fresh IN_STOCK slab creation still succeeds for ADMIN/MANAGER/STAFF
  await assertSucceeds(managerDb.collection("organizations").doc(ORG_ID).collection("finished_slabs").doc("SLB-FRESH-1").set({
    slabId: "SLB-FRESH-1",
    blockNumber: "PR005",
    stoneColor: "paradiso",
    totalSqft: 100,
    soldSqft: 0,
    availableSqft: 100,
    quantityPieces: 5,
    status: "IN_STOCK",
    version: 1,
    idempotencyKey: "FRESH_SLAB_1",
  }));

  // 3. Embedding financial fields inside finished_slabs operational doc must FAIL
  await assertFails(ownerDb.collection("organizations").doc(ORG_ID).collection("finished_slabs").doc("SLB-LEAK").set({
    slabId: "SLB-LEAK",
    blockNumber: "PR005",
    stoneColor: "paradiso",
    totalSqft: 100,
    soldSqft: 0,
    availableSqft: 100,
    quantityPieces: 5,
    status: "IN_STOCK",
    costPerSqft: 185,
    version: 1,
    idempotencyKey: "MIG_SLAB_LEAK",
  }));

  // 4. Financial companion doc succeeds for ADMIN, readable by MANAGER, DENIED to STAFF
  await assertSucceeds(adminDb.collection("organizations").doc(ORG_ID).collection("finished_slab_financials").doc("SLB-HIST-1").set({
    slabId: "SLB-HIST-1",
    blockNumber: "PR005",
    costPerSqft: 195.5,
    sellingRatePerSqft: 350.0,
    totalValuation: 226.3366666666666 * 195.5,
    version: 1,
    idempotencyKey: "MIG_SLABF_HIST_1",
  }));

  await assertSucceeds(managerDb.collection("organizations").doc(ORG_ID).collection("finished_slab_financials").doc("SLB-HIST-1").get());
  await assertFails(staffDb.collection("organizations").doc(ORG_ID).collection("finished_slab_financials").doc("SLB-HIST-1").get());
});

test("38. Historical cutting_records (PROCESSING/PARTIAL and Root-Owner-only REVERSED create) enforce role & id immutability", async () => {
  const ownerDb = testEnv.authenticatedContext(OWNER_UID, { email: "owner@salzastone.com" }).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, { email: "admin@salzastone.com" }).firestore();
  const staffDb = testEnv.authenticatedContext(STAFF_UID, { email: "staff@salzastone.com" }).firestore();

  // Historical PROCESSING cutting record using Room `id` field
  await assertSucceeds(adminDb.collection("organizations").doc(ORG_ID).collection("cutting_records").doc("CUT-RF003-1443").set({
    id: "CUT-RF003-1443",
    blockNumber: "RF003",
    cutterName: "Alps Cutting",
    dispatchWeightTons: 28.45,
    producedSqft: 0,
    wasteTons: 0,
    wastageSqft: 0,
    status: "PROCESSING",
    cutterCharges: 284500,
    bladeCharges: 15000,
    laborCharges: 12000,
    loadingUnloadingCharges: 5000,
    transportCharges: 5350,
    totalCuttingCost: 321850,
    paidAmount: 0,
    version: 1,
    idempotencyKey: "MIG_CUT_RF003",
  }));

  // Historical PARTIAL cutting record
  await assertSucceeds(adminDb.collection("organizations").doc(ORG_ID).collection("cutting_records").doc("CUT-PR005-6092").set({
    id: "CUT-PR005-6092",
    blockNumber: "PR005",
    cutterName: "Alps Cutting",
    dispatchWeightTons: 22.0,
    producedSqft: 601.17,
    wasteTons: 1.0,
    wastageSqft: 40.0,
    status: "PARTIAL",
    cutterCharges: 220000,
    totalCuttingCost: 220000,
    paidAmount: 100000,
    version: 1,
    idempotencyKey: "MIG_CUT_PR005",
  }));

  // Pre-REVERSED historical cutting record create is Root-Owner-only
  const reversedCutDoc = {
    id: "CUT-HIST-REV-1",
    blockNumber: "PR005",
    cutterName: "Alps Cutting",
    dispatchWeightTons: 10.0,
    producedSqft: 0,
    wasteTons: 0,
    wastageSqft: 0,
    status: "REVERSED",
    cutterCharges: 0,
    totalCuttingCost: 0,
    paidAmount: 0,
    version: 1,
    idempotencyKey: "MIG_CUT_REV_1",
  };
  await assertFails(adminDb.collection("organizations").doc(ORG_ID).collection("cutting_records").doc("CUT-HIST-REV-1").set(reversedCutDoc));
  await assertSucceeds(ownerDb.collection("organizations").doc(ORG_ID).collection("cutting_records").doc("CUT-HIST-REV-1").set(reversedCutDoc));

  // STAFF can update yield on PROCESSING record using `id`
  await assertSucceeds(staffDb.collection("organizations").doc(ORG_ID).collection("cutting_records").doc("CUT-RF003-1443").update({
    producedSqft: 900.0,
    status: "PARTIAL",
    version: 2,
    idempotencyKey: "STAFF_YIELD_PARTIAL",
  }));

  // STAFF cannot mark a cutting record REVERSED
  await assertFails(staffDb.collection("organizations").doc(ORG_ID).collection("cutting_records").doc("CUT-RF003-1443").update({
    status: "REVERSED",
    version: 3,
    idempotencyKey: "STAFF_CUT_REVERSED",
  }));
});

test("39. Historical pre-reversed transactions are Root-Owner-only while missing required id fields fail", async () => {
  const ownerDb = testEnv.authenticatedContext(OWNER_UID, { email: "owner@salzastone.com" }).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, { email: "admin@salzastone.com" }).firestore();
  const managerDb = testEnv.authenticatedContext(MANAGER_UID, { email: "manager@salzastone.com" }).firestore();

  const histRevTxn = {
    id: "TXN-HIST-REV",
    date: 1794769200000,
    type: "PURCHASE",
    partyName: "Aimal Khan",
    amount: 200000,
    cashAccountId: "acc_cash_muhammad",
    purchaseStatus: "REVISED",
    isReversed: true,
    version: 1,
    idempotencyKey: "MIG_TXN_REV",
  };

  // Ordinary ADMIN and MANAGER cannot directly create pre-reversed (isReversed: true) historical transactions
  await assertFails(adminDb.collection("organizations").doc(ORG_ID).collection("transactions").doc("TXN-HIST-REV").set(histRevTxn));
  await assertFails(managerDb.collection("organizations").doc(ORG_ID).collection("transactions").doc("TXN-HIST-REV").set(histRevTxn));
  await assertSucceeds(ownerDb.collection("organizations").doc(ORG_ID).collection("transactions").doc("TXN-HIST-REV").set(histRevTxn));

  // Missing `id` field in accounts, journal_entries, journal_lines must fail
  await assertFails(adminDb.collection("organizations").doc(ORG_ID).collection("accounts").doc("acc_missing_id").set({
    code: "1099",
    name: "No Id Account",
    category: "ASSET",
    subCategory: "CASH",
    isSystem: false,
    isActive: true,
    openingBalance: 0,
    version: 1,
    idempotencyKey: "NO_ID_ACC",
  }));

  await assertFails(adminDb.collection("organizations").doc(ORG_ID).collection("journal_entries").doc("JE-NO-ID").set({
    transactionId: "TXN-HIST-REV",
    date: 1794769200000,
    reference: "REF",
    version: 1,
    idempotencyKey: "NO_ID_JE",
  }));

  await assertFails(adminDb.collection("organizations").doc(ORG_ID).collection("journal_lines").doc("JL-NO-ID").set({
    journalEntryId: "JE-NO-ID",
    accountId: "acc_cash_muhammad",
    debit: 100,
    credit: 0,
    version: 1,
    idempotencyKey: "NO_ID_JL",
  }));
});

test("40. Historical audit_logs migration succeeds ONLY for verified Root Owner and rejects ordinary ADMIN, MANAGER, STAFF, and fabricated authors", async () => {
  const ownerDb = testEnv.authenticatedContext(OWNER_UID, { email: "owner@salzastone.com" }).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, { email: "admin@salzastone.com" }).firestore();
  const managerDb = testEnv.authenticatedContext(MANAGER_UID, { email: "manager@salzastone.com" }).firestore();
  const staffDb = testEnv.authenticatedContext(STAFF_UID, { email: "staff@salzastone.com" }).firestore();
  const historicalMs = 1795000000000;

  // 1. Ordinary ADMIN and MANAGER must FAIL migrating historical audit logs
  await assertFails(adminDb.collection("organizations").doc(ORG_ID).collection("audit_logs").doc("log_admin_denied").set({
    id: "log_admin_denied",
    action: "PURCHASE_FINALIZED",
    details: "Ordinary admin cannot migrate historical logs",
    historicalTimestampMs: historicalMs,
    timestamp: new Date(historicalMs),
    isMigratedHistoricalLog: true,
    migrationActorUid: ADMIN_UID,
    migrationActorEmail: "admin@salzastone.com",
    version: 1,
    idempotencyKey: "MIG_LOG_ADMIN_DENIED",
  }));
  await assertFails(managerDb.collection("organizations").doc(ORG_ID).collection("audit_logs").doc("log_mgr_denied").set({
    id: "log_mgr_denied",
    action: "PURCHASE_FINALIZED",
    details: "Manager cannot migrate historical logs",
    historicalTimestampMs: historicalMs,
    timestamp: new Date(historicalMs),
    isMigratedHistoricalLog: true,
    migrationActorUid: MANAGER_UID,
    migrationActorEmail: "manager@salzastone.com",
    version: 1,
    idempotencyKey: "MIG_LOG_MGR_DENIED",
  }));

  // 2. Valid migrated historical audit log succeeds ONLY for Root Owner
  await assertSucceeds(ownerDb.collection("organizations").doc(ORG_ID).collection("audit_logs").doc("log_1795000000000_abcdef123456").set({
    id: "log_1795000000000_abcdef123456",
    action: "PURCHASE_FINALIZED",
    details: "Finalized rate for RF001",
    historicalTimestampMs: historicalMs,
    timestamp: new Date(historicalMs),
    isMigratedHistoricalLog: true,
    historicalAuthor: null,
    migrationActorUid: OWNER_UID,
    migrationActorEmail: "owner@salzastone.com",
    version: 1,
    idempotencyKey: "MIG_LOG_1",
  }));

  // 3. Inventing a fake historical authorUid on migrated log must FAIL even for Root Owner
  await assertFails(ownerDb.collection("organizations").doc(ORG_ID).collection("audit_logs").doc("log_fake_author").set({
    id: "log_fake_author",
    action: "PURCHASE_FINALIZED",
    details: "Invented author test",
    historicalTimestampMs: historicalMs,
    timestamp: new Date(historicalMs),
    isMigratedHistoricalLog: true,
    authorUid: "invented_uid",
    migrationActorUid: OWNER_UID,
    migrationActorEmail: "owner@salzastone.com",
    version: 1,
    idempotencyKey: "MIG_LOG_FAKE",
  }));

  // 4. Spoofing migrationActorUid must FAIL
  await assertFails(ownerDb.collection("organizations").doc(ORG_ID).collection("audit_logs").doc("log_spoof_actor").set({
    id: "log_spoof_actor",
    action: "PURCHASE_FINALIZED",
    details: "Spoofed migration actor",
    historicalTimestampMs: historicalMs,
    timestamp: new Date(historicalMs),
    isMigratedHistoricalLog: true,
    migrationActorUid: ADMIN_UID,
    migrationActorEmail: "admin@salzastone.com",
    version: 1,
    idempotencyKey: "MIG_LOG_SPOOF",
  }));

  // 5. STAFF cannot migrate historical audit logs
  await assertFails(staffDb.collection("organizations").doc(ORG_ID).collection("audit_logs").doc("log_staff_mig").set({
    id: "log_staff_mig",
    action: "SYSTEM_INITIALIZED",
    details: "Staff trying historical migration",
    historicalTimestampMs: historicalMs,
    timestamp: new Date(historicalMs),
    isMigratedHistoricalLog: true,
    migrationActorUid: STAFF_UID,
    migrationActorEmail: "staff@salzastone.com",
    version: 1,
    idempotencyKey: "MIG_LOG_STAFF",
  }));

  // 6. Migrated historical audit logs remain immutable (update/delete denied)
  await assertFails(ownerDb.collection("organizations").doc(ORG_ID).collection("audit_logs").doc("log_1795000000000_abcdef123456").update({
    details: "Tampered history",
  }));
  await assertFails(ownerDb.collection("organizations").doc(ORG_ID).collection("audit_logs").doc("log_1795000000000_abcdef123456").delete());
});

test("41. cutting_record_financials allows ADMIN/MANAGER read/create/update and denies STAFF/unauthenticated", async () => {
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, { email: "admin@salzastone.com" }).firestore();
  const managerDb = testEnv.authenticatedContext(MANAGER_UID, { email: "manager@salzastone.com" }).firestore();
  const staffDb = testEnv.authenticatedContext(STAFF_UID, { email: "staff@salzastone.com" }).firestore();
  const unauthDb = testEnv.unauthenticatedContext().firestore();

  const validFinDoc = {
    id: "CUT-FIN-01",
    recordId: "CUT-FIN-01",
    blockNumber: "RF001",
    cutterCharges: 200000,
    cuttingRatePerTon: 10000,
    bladeCharges: 5000,
    laborCharges: 8000,
    loadingUnloadingCharges: 4000,
    transportCharges: 12000,
    totalCuttingCost: 229000,
    paidAmount: 0,
    version: 1,
    idempotencyKey: "CUT_FIN_CREATE_1",
  };

  // STAFF and unauthenticated cannot create or read
  await assertFails(staffDb.collection("organizations").doc(ORG_ID).collection("cutting_record_financials").doc("CUT-FIN-01").set(validFinDoc));
  await assertFails(unauthDb.collection("organizations").doc(ORG_ID).collection("cutting_record_financials").doc("CUT-FIN-01").get());

  // ADMIN can create and MANAGER can read/update with version increment
  await assertSucceeds(adminDb.collection("organizations").doc(ORG_ID).collection("cutting_record_financials").doc("CUT-FIN-01").set(validFinDoc));
  await assertSucceeds(managerDb.collection("organizations").doc(ORG_ID).collection("cutting_record_financials").get());
  await assertSucceeds(managerDb.collection("organizations").doc(ORG_ID).collection("cutting_record_financials").doc("CUT-FIN-01").update({
    paidAmount: 100000,
    version: 2,
    idempotencyKey: "CUT_FIN_UPD_2",
  }));

  // STAFF read/update denied
  await assertFails(staffDb.collection("organizations").doc(ORG_ID).collection("cutting_record_financials").get());
  await assertFails(staffDb.collection("organizations").doc(ORG_ID).collection("cutting_record_financials").doc("CUT-FIN-01").get());
  await assertFails(staffDb.collection("organizations").doc(ORG_ID).collection("cutting_record_financials").doc("CUT-FIN-01").update({
    paidAmount: 0,
    version: 3,
    idempotencyKey: "STAFF_CUT_FIN_UPD",
  }));

  // Negative charges, immutable field tamper, and stale version rejected
  await assertFails(managerDb.collection("organizations").doc(ORG_ID).collection("cutting_record_financials").doc("CUT-FIN-01").update({
    bladeCharges: -50,
    version: 3,
    idempotencyKey: "NEG_BLADE",
  }));
  await assertFails(managerDb.collection("organizations").doc(ORG_ID).collection("cutting_record_financials").doc("CUT-FIN-01").update({
    blockNumber: "RF999",
    version: 3,
    idempotencyKey: "TAMPER_BLOCK",
  }));
  await assertFails(managerDb.collection("organizations").doc(ORG_ID).collection("cutting_record_financials").doc("CUT-FIN-01").update({
    paidAmount: 200000,
    version: 2,
    idempotencyKey: "STALE_VER",
  }));

  // MANAGER delete denied; ADMIN delete allowed
  await assertFails(managerDb.collection("organizations").doc(ORG_ID).collection("cutting_record_financials").doc("CUT-FIN-01").delete());
  await assertSucceeds(adminDb.collection("organizations").doc(ORG_ID).collection("cutting_record_financials").doc("CUT-FIN-01").delete());
});

test("42. Exact Android & Web outbound transaction create, whitelisted update, reversal, and split inventory payloads pass firestore.rules.proposed", async () => {
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, { email: "admin@salzastone.com" }).firestore();
  const managerDb = testEnv.authenticatedContext(MANAGER_UID, { email: "manager@salzastone.com" }).firestore();
  const orgRef = adminDb.collection("organizations").doc(ORG_ID);
  const managerOrgRef = managerDb.collection("organizations").doc(ORG_ID);

  // 1. Android SalzaSyncWorker validated transaction create payload
  const androidTxnId = "TXN-AND-EMU-OUT-1";
  await assertSucceeds(
    orgRef.collection("transactions").doc(androidTxnId).set({
      id: androidTxnId,
      date: 1746868530000,
      dateString: "2025-05-10",
      type: "CASH_EXPENSE",
      partyName: "Diesel Depot",
      description: "Yard diesel fuel",
      amount: 18500,
      paymentMethod: "Cash",
      cashAccountId: "acc_cash_muhammad",
      targetCashAccountId: null,
      stoneColor: null,
      blockNumber: null,
      slabId: null,
      vehicleNumber: null,
      weightTons: null,
      ratePerTon: null,
      squareFeet: null,
      ratePerSqft: null,
      freightAmount: null,
      paidAmount: 10000,
      notes: "Part paid",
      createdAt: 1746868530500,
      isReversed: false,
      reversalOfTxnId: null,
      invoiceNumber: null,
      saleCategory: null,
      parentInvoiceId: null,
      paymentStatus: "PARTIALLY_PAID",
      purchaseStatus: "FINALIZED",
      version: 1,
      idempotencyKey: "android_txn_TXN-AND-EMU-OUT-1",
    })
  );

  // 2. Android / Web whitelisted update (version == 2) succeeds; immutable field tamper fails
  await assertSucceeds(
    managerOrgRef.collection("transactions").doc(androidTxnId).update({
      paidAmount: 18500,
      paymentStatus: "PAID",
      notes: "Settled in full",
      version: 2,
      idempotencyKey: "android_upd_TXN-AND-EMU-OUT-1_v2",
    })
  );
  await assertFails(
    managerOrgRef.collection("transactions").doc(androidTxnId).update({
      amount: 99999,
      version: 3,
      idempotencyKey: "TAMPER_AMT",
    })
  );

  // 3. Reversal workflow: update original isReversed=true (v3) + create REV-* + append-only JE-REV-* & lines
  await assertSucceeds(
    orgRef.collection("transactions").doc(androidTxnId).update({
      isReversed: true,
      paymentStatus: "REVERSED",
      version: 3,
      idempotencyKey: "web_rev_TXN-AND-EMU-OUT-1_v3",
    })
  );
  await assertSucceeds(
    orgRef.collection("transactions").doc(`REV-${androidTxnId}`).set({
      id: `REV-${androidTxnId}`,
      date: 1746869000000,
      dateString: "2025-05-10",
      type: "CASH_EXPENSE",
      partyName: "Diesel Depot",
      description: `Reversal of ${androidTxnId}`,
      amount: -18500,
      paymentMethod: "Cash",
      cashAccountId: "acc_cash_muhammad",
      paidAmount: -18500,
      createdAt: 1746869000000,
      isReversed: false,
      reversalOfTxnId: androidTxnId,
      paymentStatus: "REVERSED",
      purchaseStatus: "REVERSED",
      version: 1,
      idempotencyKey: `web_rev_voucher_REV-${androidTxnId}`,
    })
  );
  await assertSucceeds(
    orgRef.collection("journal_entries").doc(`JE-REV-${androidTxnId}`).set({
      id: `JE-REV-${androidTxnId}`,
      transactionId: `REV-${androidTxnId}`,
      date: 1746869000000,
      reference: `REV-${androidTxnId}`,
      description: `Reversal of ${androidTxnId}`,
      version: 1,
      idempotencyKey: `web_je_REV-${androidTxnId}`,
    })
  );
  await assertSucceeds(
    orgRef.collection("journal_lines").doc(`jl_REV-${androidTxnId}_1`).set({
      id: `jl_REV-${androidTxnId}_1`,
      journalEntryId: `JE-REV-${androidTxnId}`,
      accountId: "acc_cash_muhammad",
      accountName: "Muhammad Cash",
      debit: 18500,
      credit: 0,
      description: "Reversal credit back to cash",
      lineIndex: 0,
      version: 1,
      idempotencyKey: `web_jl_REV-${androidTxnId}_1`,
    })
  );

  // Attempting to un-reverse original transaction fails
  await assertFails(
    orgRef.collection("transactions").doc(androidTxnId).update({
      isReversed: false,
      version: 4,
      idempotencyKey: "UNREVERSE_ATTEMPT",
    })
  );
});

test("43. Raw block weightTons & cutting record dispatchWeightTons edits enforce ADMIN/MANAGER role and non-finalized status", async () => {
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, { email: "admin@salzastone.com" }).firestore();
  const managerDb = testEnv.authenticatedContext(MANAGER_UID, { email: "manager@salzastone.com" }).firestore();
  const staffDb = testEnv.authenticatedContext(STAFF_UID, { email: "staff@salzastone.com" }).firestore();

  const adminOrg = adminDb.collection("organizations").doc(ORG_ID);
  const managerOrg = managerDb.collection("organizations").doc(ORG_ID);
  const staffOrg = staffDb.collection("organizations").doc(ORG_ID);

  // Seed unfinalized PROCESSING raw block and active cutting record
  await assertSucceeds(
    adminOrg.collection("raw_blocks").doc("BLK-EDIT-43").set({
      blockNumber: "BLK-EDIT-43",
      stoneColor: "Ziarat White",
      weightTons: 20.0,
      cuttingStatus: "PROCESSING",
      purchaseStatus: "FINALIZED",
      producedSqft: 0,
      auditHistoryJson: "[]",
      version: 1,
      idempotencyKey: "seed_blk_43",
    })
  );

  await assertSucceeds(
    adminOrg.collection("cutting_records").doc("CUT-EDIT-43").set({
      id: "CUT-EDIT-43",
      recordId: "CUT-EDIT-43",
      blockNumber: "BLK-EDIT-43",
      cutterName: "Alps Cutting",
      dispatchWeightTons: 20.0,
      producedSqft: 0,
      wasteTons: 0,
      wastageSqft: 0,
      status: "PROCESSING",
      cutterCharges: 200000,
      cuttingRatePerTon: 10000,
      bladeCharges: 0,
      laborCharges: 0,
      loadingUnloadingCharges: 0,
      transportCharges: 0,
      totalCuttingCost: 200000,
      paidAmount: 0,
      version: 1,
      idempotencyKey: "seed_cut_43",
    })
  );

  // 1. MANAGER can edit weightTons & auditHistoryJson while PROCESSING, and update dispatchWeightTons
  await assertSucceeds(
    managerOrg.collection("raw_blocks").doc("BLK-EDIT-43").update({
      weightTons: 22.5,
      purchaseStatus: "REVISED",
      auditHistoryJson: "[{\"type\":\"WEIGHT_FREIGHT_EDIT\"}]",
      version: 2,
      idempotencyKey: "mgr_blk_edit_43",
    })
  );

  await assertSucceeds(
    managerOrg.collection("cutting_records").doc("CUT-EDIT-43").update({
      dispatchWeightTons: 22.5,
      cutterCharges: 225000,
      totalCuttingCost: 225000,
      version: 2,
      idempotencyKey: "mgr_cut_edit_43",
    })
  );

  // 2. STAFF cannot edit raw block weightTons, auditHistoryJson, or dispatchWeightTons
  await assertFails(
    staffOrg.collection("raw_blocks").doc("BLK-EDIT-43").update({
      weightTons: 25.0,
      version: 3,
      idempotencyKey: "staff_blk_weight_fail",
    })
  );

  await assertFails(
    staffOrg.collection("cutting_records").doc("CUT-EDIT-43").update({
      dispatchWeightTons: 25.0,
      version: 3,
      idempotencyKey: "staff_cut_weight_fail",
    })
  );

  // 3. Finalize block to SLICED; further weightTons edits must FAIL even for ADMIN
  await assertSucceeds(
    adminOrg.collection("raw_blocks").doc("BLK-EDIT-43").update({
      cuttingStatus: "SLICED",
      producedSqft: 450,
      version: 3,
      idempotencyKey: "admin_slice_blk_43",
    })
  );

  await assertFails(
    adminOrg.collection("raw_blocks").doc("BLK-EDIT-43").update({
      weightTons: 24.0,
      version: 4,
      idempotencyKey: "admin_edit_sliced_fail",
    })
  );
});

test("44. All 14 transaction types create successfully with and without purchaseStatus, enforcing mandatory purchaseStatus on PURCHASE", async () => {
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, { email: "admin@salzastone.com" }).firestore();
  const managerDb = testEnv.authenticatedContext(MANAGER_UID, { email: "manager@salzastone.com" }).firestore();
  const staffDb = testEnv.authenticatedContext(STAFF_UID, { email: "staff@salzastone.com" }).firestore();
  const unauthDb = testEnv.unauthenticatedContext().firestore();

  const adminTxns = adminDb.collection("organizations").doc(ORG_ID).collection("transactions");
  const managerTxns = managerDb.collection("organizations").doc(ORG_ID).collection("transactions");
  const staffTxns = staffDb.collection("organizations").doc(ORG_ID).collection("transactions");
  const unauthTxns = unauthDb.collection("organizations").doc(ORG_ID).collection("transactions");

  const all14Types = [
    "PURCHASE",
    "SALE",
    "CUSTOMER_PAYMENT",
    "SUPPLIER_PAYMENT",
    "CASH_RECEIVED",
    "CASH_EXPENSE",
    "FREIGHT",
    "CUTTING_CHARGES",
    "STOCK_ADJUSTMENT",
    "OWNER_INVESTMENT",
    "OWNER_WITHDRAWAL",
    "OTHER_INCOME",
    "OTHER_EXPENSE",
    "CASH_TRANSFER",
  ];

  // 1. All 14 transaction types succeed for ADMIN/MANAGER
  for (const type of all14Types) {
    const txnId = `TXN-ALL14-${type}`;
    const payload = {
      id: txnId,
      date: 1794769200000,
      type: type,
      amount: 50000,
      isReversed: false,
      version: 1,
      idempotencyKey: `idem_${txnId}`,
    };

    if (type === "PURCHASE") {
      // PURCHASE requires valid purchaseStatus
      payload.purchaseStatus = "FINALIZED";
    }

    await assertSucceeds(
      managerTxns.doc(txnId).set(payload),
      `Transaction type ${type} must succeed`
    );
  }

  // 2. Non-purchase types also succeed when purchaseStatus is provided (e.g. from Android Room default "FINALIZED")
  const saleWithStatusId = "TXN-TEST-SALE-WITH-STATUS";
  await assertSucceeds(
    adminTxns.doc(saleWithStatusId).set({
      id: saleWithStatusId,
      date: 1794769200000,
      type: "SALE",
      amount: 120000,
      purchaseStatus: "FINALIZED",
      isReversed: false,
      version: 1,
      idempotencyKey: "sale_with_status_idem",
    })
  );

  // 3. PURCHASE without purchaseStatus must FAIL
  const invalidPurchaseNoStatusId = "TXN-FAIL-PUR-NO-STATUS";
  await assertFails(
    adminTxns.doc(invalidPurchaseNoStatusId).set({
      id: invalidPurchaseNoStatusId,
      date: 1794769200000,
      type: "PURCHASE",
      amount: 50000,
      isReversed: false,
      version: 1,
      idempotencyKey: "fail_pur_no_status_idem",
    })
  );

  // 4. Invalid purchaseStatus value must FAIL for any transaction type
  const invalidStatusId = "TXN-FAIL-INVALID-STATUS";
  await assertFails(
    adminTxns.doc(invalidStatusId).set({
      id: invalidStatusId,
      date: 1794769200000,
      type: "CASH_EXPENSE",
      amount: 5000,
      purchaseStatus: "INVALID_STATUS_VALUE",
      isReversed: false,
      version: 1,
      idempotencyKey: "fail_invalid_status_idem",
    })
  );

  // 5. STAFF cannot create any transaction type
  const staffTxnId = "TXN-STAFF-FAIL-SALE";
  await assertFails(
    staffTxns.doc(staffTxnId).set({
      id: staffTxnId,
      date: 1794769200000,
      type: "SALE",
      amount: 50000,
      isReversed: false,
      version: 1,
      idempotencyKey: "staff_txn_fail",
    })
  );

  // 6. Unauthenticated cannot create any transaction
  const unauthTxnId = "TXN-UNAUTH-FAIL-SALE";
  await assertFails(
    unauthTxns.doc(unauthTxnId).set({
      id: unauthTxnId,
      date: 1794769200000,
      type: "SALE",
      amount: 50000,
      isReversed: false,
      version: 1,
      idempotencyKey: "unauth_txn_fail",
    })
  );
});

test("45. Root Owner historical migration succeeds across all 13 collections simultaneously under firestore.rules.proposed", async () => {
  const ownerDb = testEnv.authenticatedContext(OWNER_UID, { email: "owner@salzastone.com" }).firestore();
  const orgRef = ownerDb.collection("organizations").doc(ORG_ID);
  const histMs = 1795000000000;

  await assertSucceeds(orgRef.collection("accounts").doc("acc_mig_45").set({
    id: "acc_mig_45",
    code: "1010",
    name: "Cash Muhammad",
    category: "ASSET",
    subCategory: "CASH",
    isSystem: true,
    isActive: true,
    openingBalance: 100000,
    version: 1,
    idempotencyKey: "mig_acc_45",
  }));
  await assertSucceeds(orgRef.collection("stone_colors").doc("color_Red_Fantasy").set({
    name: "Red Fantasy",
    description: "Granite",
    isActive: true,
    hexCode: "#A52A2A",
    version: 1,
    idempotencyKey: "mig_color_45",
  }));
  await assertSucceeds(orgRef.collection("slab_widths").doc("width_24_00").set({
    widthInches: 24,
    isCustom: false,
    isActive: true,
    version: 1,
    idempotencyKey: "mig_width_45",
  }));
  await assertSucceeds(orgRef.collection("raw_blocks").doc("RF-MIG-45").set({
    blockNumber: "RF-MIG-45",
    purchaseDate: histMs,
    purchaseDateString: "2026-11-20",
    stoneColor: "Red Fantasy",
    vehicleNumber: "TK-45",
    weightTons: 20,
    cuttingStatus: "PROCESSING",
    purchaseStatus: "PENDING_RATE",
    producedSqft: 0,
    auditHistoryJson: "[]",
    version: 1,
    idempotencyKey: "mig_rb_45",
  }));
  await assertSucceeds(orgRef.collection("raw_block_financials").doc("RF-MIG-45").set({
    blockNumber: "RF-MIG-45",
    supplierName: "Quarry",
    ratePerTon: 0,
    purchaseCost: 0,
    freightCost: 15000,
    totalLandedCost: 15000,
    cuttingCost: 0,
    additionalCuttingCharges: 0,
    totalProductionCost: 15000,
    costPerSqft: 0,
    provisionalRate: 0,
    version: 1,
    idempotencyKey: "mig_rbf_45",
  }));
  await assertSucceeds(orgRef.collection("finished_slabs").doc("SLB-MIG-45").set({
    slabId: "SLB-MIG-45",
    blockNumber: "RF-MIG-45",
    stoneColor: "Red Fantasy",
    dateProduced: histMs,
    totalSqft: 100,
    soldSqft: 40,
    availableSqft: 60,
    status: "PARTIALLY_SOLD",
    lengthInches: 96,
    widthInches: 60,
    quantityPieces: 5,
    notes: "",
    version: 1,
    idempotencyKey: "mig_slb_45",
  }));
  await assertSucceeds(orgRef.collection("finished_slab_financials").doc("SLB-MIG-45").set({
    slabId: "SLB-MIG-45",
    blockNumber: "RF-MIG-45",
    costPerSqft: 200,
    sellingRatePerSqft: 400,
    totalValuation: 12000,
    version: 1,
    idempotencyKey: "mig_slbf_45",
  }));
  await assertSucceeds(orgRef.collection("cutting_records").doc("CUT-MIG-45").set({
    id: "CUT-MIG-45",
    recordId: "CUT-MIG-45",
    blockNumber: "RF-MIG-45",
    cuttingDate: histMs,
    cuttingDateString: "2026-11-21",
    cutterName: "Top Stone",
    producedSqft: 0,
    wasteTons: 0,
    status: "REVERSED",
    notes: "",
    dispatchWeightTons: 20,
    wastageSqft: 0,
    version: 1,
    idempotencyKey: "mig_cut_45",
  }));
  await assertSucceeds(orgRef.collection("cutting_record_financials").doc("CUT-MIG-45").set({
    id: "CUT-MIG-45",
    recordId: "CUT-MIG-45",
    blockNumber: "RF-MIG-45",
    cutterCharges: 50000,
    cuttingRatePerTon: 10000,
    bladeCharges: 1000,
    laborCharges: 500,
    loadingUnloadingCharges: 500,
    transportCharges: 1000,
    totalCuttingCost: 53000,
    paidAmount: 0,
    version: 1,
    idempotencyKey: "mig_cutf_45",
  }));
  await assertSucceeds(orgRef.collection("transactions").doc("TXN-MIG-45").set({
    id: "TXN-MIG-45",
    date: histMs,
    dateString: "2026-11-20",
    type: "PURCHASE",
    partyName: "Quarry",
    description: "Historical reversed purchase",
    amount: 10000,
    paymentMethod: "Cash",
    cashAccountId: "acc_mig_45",
    createdAt: histMs,
    isReversed: true,
    purchaseStatus: "REVISED",
    version: 1,
    idempotencyKey: "mig_txn_45",
  }));
  await assertSucceeds(orgRef.collection("journal_entries").doc("JE-MIG-45").set({
    id: "JE-MIG-45",
    transactionId: "TXN-MIG-45",
    date: histMs,
    reference: "REF-45",
    description: "Entry 45",
    version: 1,
    idempotencyKey: "mig_je_45",
  }));
  await assertSucceeds(orgRef.collection("journal_lines").doc("jl_JE-MIG-45_0_abcd").set({
    id: "jl_JE-MIG-45_0_abcd",
    journalEntryId: "JE-MIG-45",
    accountId: "acc_mig_45",
    accountName: "Cash Muhammad",
    debit: 10000,
    credit: 0,
    description: "Debit",
    lineIndex: 0,
    version: 1,
    idempotencyKey: "mig_jl_45",
  }));
  await assertSucceeds(orgRef.collection("audit_logs").doc("log_1795000000000_mig45").set({
    id: "log_1795000000000_mig45",
    timestamp: new Date(histMs),
    historicalTimestampMs: histMs,
    action: "PURCHASE_FINALIZED",
    details: "Historical entry 45",
    isMigratedHistoricalLog: true,
    migrationActorUid: OWNER_UID,
    migrationActorEmail: "owner@salzastone.com",
    version: 1,
    idempotencyKey: "mig_log_45",
  }));
});

test("46. Existing accounts and stone_colors documents cannot be overwritten by Root Owner migration writes (version: 1)", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const adminCtxDb = context.firestore();
    await adminCtxDb.collection("organizations").doc(ORG_ID).collection("accounts").doc("acc_existing_01").set({
      id: "acc_existing_01",
      code: "1010",
      name: "Cash in Hand",
      category: "ASSET",
      subCategory: "CASH",
      isSystem: true,
      isActive: true,
      openingBalance: 50000,
      version: 1,
      idempotencyKey: "EXISTING_ACC_1",
    });
    await adminCtxDb.collection("organizations").doc(ORG_ID).collection("stone_colors").doc("color_Taunsa_Pink").set({
      name: "Taunsa Pink",
      description: "Existing color",
      isActive: true,
      hexCode: "#D4AF37",
      version: 1,
      idempotencyKey: "EXISTING_COLOR_1",
    });
  });

  const ownerDb = testEnv.authenticatedContext(OWNER_UID, { email: "owner@salzastone.com" }).firestore();
  const orgRef = ownerDb.collection("organizations").doc(ORG_ID);

  // Overwriting existing account with version: 1 (migration batch.set payload) MUST FAIL
  await assertFails(orgRef.collection("accounts").doc("acc_existing_01").set({
    id: "acc_existing_01",
    code: "1010",
    name: "Cash in Hand Overwritten",
    category: "ASSET",
    subCategory: "CASH",
    isSystem: true,
    isActive: true,
    openingBalance: 999999,
    version: 1,
    idempotencyKey: "OVERWRITE_ACC_1",
  }));

  // Overwriting existing stone_colors with version: 1 (migration batch.set payload) MUST FAIL
  await assertFails(orgRef.collection("stone_colors").doc("color_Taunsa_Pink").set({
    name: "Taunsa Pink",
    description: "Overwritten color",
    isActive: true,
    hexCode: "#000000",
    version: 1,
    idempotencyKey: "OVERWRITE_COLOR_1",
  }));
});

