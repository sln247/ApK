const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");
const crypto = require("node:crypto");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ADMIN_UID = "admin_isp_owner";
const ADMIN_EMAIL = "sidratulmuntahahumaysha@gmail.com";
const ALICE_UID = "alice_customer_1";
const BOB_UID = "bob_customer_2";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function sha256Hex(value) {
  return crypto.createHash("sha256").update(value).digest("hex");
}

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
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
  }
});

function buildValidProfile(uid, overrides = {}) {
  const now = new Date(Date.now() - 2000);
  return {
    userId: uid,
    customerName: "Tariqul Islam",
    subscriberId: "RI-2048",
    linkedSubscriberKey: "ri_2048",
    phoneNumber: "01711000111",
    packageName: "Rocket Fiber 50 Mbps",
    monthlyFeeBdt: 1200,
    dueAmountBdt: 1200,
    billingCycle: "Monthly • Due 10th",
    connectionStatus: "DUE",
    bkashMerchantNumber: "01700000001",
    nagadMerchantNumber: "01800000002",
    rocketMerchantNumber: "01900000003",
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

function buildValidPayment(uid, overrides = {}) {
  const now = new Date(Date.now() - 2000);
  return {
    userId: uid,
    subscriberId: "RI-2048",
    gateway: "BKASH",
    amountBdt: 1200,
    transactionId: "BKA9X72LM4",
    senderNumber: "01711000111",
    billingMonth: "November 2026",
    paymentType: "MONTHLY_BILL",
    status: "SUBMITTED",
    note: "Monthly broadband payment",
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

function buildValidComplaint(uid, overrides = {}) {
  const now = new Date(Date.now() - 2000);
  return {
    userId: uid,
    subscriberId: "pppoe_tariq01",
    phoneNumber: "01711000111",
    category: "SLOW_SPEED",
    priority: "NORMAL",
    subject: "Evening bandwidth drop",
    description: "Download speed drops below 10 Mbps after 8 PM.",
    status: "OPEN",
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

function buildValidIspConfig(adminUid, overrides = {}) {
  const now = new Date(Date.now() - 2000);
  return {
    ispName: "Rocket Internet ISP",
    bkashMerchantNumber: "01700000001",
    nagadMerchantNumber: "01800000002",
    rocketMerchantNumber: "01900000003",
    supportNotice: "Send Money using your PPPoE username as reference.",
    updatedByUid: adminUid,
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

function buildValidSyncedSubscriber(adminUid, key, claimToken, overrides = {}) {
  const now = new Date(Date.now() - 2000);
  return {
    subscriberKey: key,
    subscriberId: "tariq_pppoe",
    customerName: "Tariqul Islam",
    phoneNumber: "01711000111",
    packageName: "Rocket Fiber 50 Mbps",
    monthlyFeeBdt: 1200,
    dueAmountBdt: 1200,
    billingCycle: "Monthly • Due 10th",
    connectionStatus: "DUE",
    claimToken,
    linkedUserId: "",
    syncedByAdminUid: adminUid,
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

function buildValidClaim(adminUid, key, claimToken, overrides = {}) {
  const now = new Date(Date.now() - 2000);
  return {
    subscriberKey: key,
    subscriberId: "tariq_pppoe",
    linkedUserId: "",
    syncedByAdminUid: adminUid,
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

test("Unauthenticated users cannot read or write billing profiles, payments, or synced subscribers", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("billing_profile").get()
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("billing_profile")
      .doc("current")
      .set(buildValidProfile(ALICE_UID))
  );
  await assertFails(unauthDb.collection("subscribers").get());
  await assertFails(unauthDb.collection("isp_config").doc("public_wallets").get());
});

test("Authenticated owner cannot self-clear due on billing profile, but can update non-billing fields", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const profileRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("billing_profile")
    .doc("current");

  // Unlinked profile creation
  await assertSucceeds(profileRef.set(buildValidProfile(ALICE_UID, { linkedSubscriberKey: "" })));
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("billing_profile").get()
  );

  // Customer CANNOT self-clear due or force connectionStatus = ACTIVE
  await assertFails(
    profileRef.update({
      dueAmountBdt: 0,
      connectionStatus: "ACTIVE",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Customer CAN update non-billing contact details without lowering due
  await assertSucceeds(
    profileRef.update({
      phoneNumber: "01799887766",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  await assertFails(
    profileRef.update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  await assertFails(
    profileRef.update({
      isAdmin: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Authenticated owner can submit bKash/Nagad/Rocket payments as SUBMITTED, but cannot self-verify TxnID", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const paymentsCol = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("payments");

  await assertSucceeds(
    paymentsCol.doc("pay_bkash").set(buildValidPayment(ALICE_UID, { gateway: "BKASH" }))
  );
  await assertSucceeds(
    paymentsCol
      .doc("pay_nagad")
      .set(buildValidPayment(ALICE_UID, { gateway: "NAGAD", transactionId: "NGD55210AA" }))
  );
  await assertSucceeds(
    paymentsCol
      .doc("pay_rocket")
      .set(buildValidPayment(ALICE_UID, { gateway: "ROCKET", transactionId: "RKT88123ZZ" }))
  );

  await assertSucceeds(paymentsCol.get());

  // Customer CANNOT self-verify or reject their own payment
  await assertFails(
    paymentsCol.doc("pay_bkash").update({
      status: "VERIFIED",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    paymentsCol.doc("pay_bkash").update({
      status: "REJECTED",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Customer CAN edit note while SUBMITTED
  await assertSucceeds(
    paymentsCol.doc("pay_bkash").update({
      note: "Updated sender reference",
      updatedAt: new Date(Date.now() - 800),
    })
  );

  // Verified Admin marks payment VERIFIED -> customer can no longer mutate or delete it
  const adminDb = testEnv
    .authenticatedContext(ADMIN_UID, {
      email: ADMIN_EMAIL,
      email_verified: true,
    })
    .firestore();
  await assertSucceeds(
    adminDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("payments")
      .doc("pay_bkash")
      .update({
        status: "VERIFIED",
        updatedAt: new Date(Date.now() - 700),
      })
  );

  await assertFails(
    paymentsCol.doc("pay_bkash").update({
      note: "Tampered after verify",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(paymentsCol.doc("pay_bkash").delete());
});

test("Cross-user access is strictly denied", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    await db
      .collection("users")
      .doc(BOB_UID)
      .collection("billing_profile")
      .doc("current")
      .set(buildValidProfile(BOB_UID));
    await db
      .collection("users")
      .doc(BOB_UID)
      .collection("payments")
      .doc("bob_pay")
      .set(buildValidPayment(BOB_UID));
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).collection("billing_profile").get()
  );
  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).collection("payments").doc("bob_pay").get()
  );
  await assertFails(
    aliceDb
      .collection("users")
      .doc(BOB_UID)
      .collection("payments")
      .doc("alice_inject")
      .set(buildValidPayment(ALICE_UID))
  );
  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).collection("complaints").get()
  );
});

test("Authenticated owner can create and resolve complaints with terminal lock", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const complaintsCol = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("complaints");

  await assertSucceeds(
    complaintsCol.doc("comp_1").set(buildValidComplaint(ALICE_UID))
  );

  // Owner cannot skip directly to IN_PROGRESS
  await assertFails(
    complaintsCol.doc("comp_1").update({
      status: "IN_PROGRESS",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  await assertSucceeds(
    complaintsCol.doc("comp_1").update({
      status: "RESOLVED",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  await assertFails(
    complaintsCol.doc("comp_1").update({
      status: "OPEN",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(complaintsCol.doc("comp_1").delete());
});

test("Admin email spoofing (email_verified=false) is rejected for Admin collections and inbox", async () => {
  const spoofedAdminDb = testEnv
    .authenticatedContext("spoof_uid", {
      email: ADMIN_EMAIL,
      email_verified: false,
    })
    .firestore();

  await assertFails(
    spoofedAdminDb
      .collection("isp_config")
      .doc("public_wallets")
      .set(buildValidIspConfig("spoof_uid"))
  );
  await assertFails(spoofedAdminDb.collection("subscribers").get());
  await assertFails(spoofedAdminDb.collectionGroup("payments").get());
  await assertFails(spoofedAdminDb.collectionGroup("complaints").get());
});

test("Verified Admin syncs Main Panel subscribers & ISP wallets; Customer links via PPPoE claim without PII leakage", async () => {
  const adminDb = testEnv
    .authenticatedContext(ADMIN_UID, {
      email: ADMIN_EMAIL,
      email_verified: true,
    })
    .firestore();

  const subKey = "tariq_pppoe";
  const claimToken = sha256Hex(`${subKey}:SecretPass99`);

  // 1. Admin publishes ISP public Send Money wallets
  await assertSucceeds(
    adminDb
      .collection("isp_config")
      .doc("public_wallets")
      .set(buildValidIspConfig(ADMIN_UID))
  );

  // 2. Admin syncs subscriber and zero-PII claim record (both single and WriteBatch like AdminSyncRepository.upsertSyncedSubscriber)
  await assertSucceeds(
    adminDb
      .collection("subscriber_claims")
      .doc(claimToken)
      .set(buildValidClaim(ADMIN_UID, subKey, claimToken))
  );
  await assertSucceeds(
    adminDb
      .collection("subscribers")
      .doc(subKey)
      .set(buildValidSyncedSubscriber(ADMIN_UID, subKey, claimToken))
  );

  for (const [docKey, rawId] of [
    ["sl_120", "SL-120"],
    ["sl", "SL"],
  ]) {
    const token = sha256Hex(`${docKey}:123456`);
    const batchCreate = adminDb.batch();
    batchCreate.set(
      adminDb.collection("subscriber_claims").doc(token),
      buildValidClaim(ADMIN_UID, docKey, token, { subscriberId: rawId })
    );
    batchCreate.set(
      adminDb.collection("subscribers").doc(docKey),
      buildValidSyncedSubscriber(ADMIN_UID, docKey, token, {
        subscriberId: rawId,
        phoneNumber: "",
      })
    );
    await assertSucceeds(batchCreate.commit());

    const batchUpdate = adminDb.batch();
    batchUpdate.update(adminDb.collection("subscriber_claims").doc(token), {
      subscriberKey: docKey,
      subscriberId: rawId,
      linkedUserId: "",
      syncedByAdminUid: ADMIN_UID,
      updatedAt: new Date(Date.now() - 1000),
    });
    batchUpdate.update(adminDb.collection("subscribers").doc(docKey), {
      subscriberId: rawId,
      customerName: "Updated Client",
      phoneNumber: "01711000222",
      packageName: "Rocket Fiber 50 Mbps",
      monthlyFeeBdt: 1000,
      dueAmountBdt: 500,
      billingCycle: "Monthly • Due 10th",
      connectionStatus: "DUE",
      claimToken: token,
      linkedUserId: "",
      syncedByAdminUid: ADMIN_UID,
      updatedAt: new Date(Date.now() - 1000),
    });
    await assertSucceeds(batchUpdate.commit());
  }

  // 3. Regular customers CANNOT list subscribers or claims, and Bob CANNOT read Tariq's PII without claiming
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(bobDb.collection("subscribers").get());
  await assertFails(bobDb.collection("subscriber_claims").get());
  await assertFails(bobDb.collection("subscribers").doc(subKey).get());
  await assertFails(
    bobDb.collection("isp_config").doc("public_wallets").set(buildValidIspConfig(BOB_UID))
  );

  // 4. Customer Alice reads public ISP wallets (allowed for signed-in users via get)
  await assertSucceeds(bobDb.collection("isp_config").doc("public_wallets").get());

  // 5. Alice knows PPPoE username + password -> computes claimToken -> claims account
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertSucceeds(aliceDb.collection("subscriber_claims").doc(claimToken).get());
  await assertSucceeds(
    aliceDb.collection("subscriber_claims").doc(claimToken).update({
      linkedUserId: ALICE_UID,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertSucceeds(
    aliceDb.collection("subscribers").doc(subKey).update({
      linkedUserId: ALICE_UID,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Now Alice can read her own synced Main Panel record and link her billing profile (matching server due)
  await assertSucceeds(aliceDb.collection("subscribers").doc(subKey).get());
  const aliceProfileRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("billing_profile")
    .doc("current");

  // Tampered due = 0 during linked profile creation MUST fail
  await assertFails(
    aliceProfileRef.set(
      buildValidProfile(ALICE_UID, {
        subscriberId: "tariq_pppoe",
        linkedSubscriberKey: subKey,
        dueAmountBdt: 0,
        connectionStatus: "ACTIVE",
      })
    )
  );

  // Genuine synced due = 1200 succeeds
  await assertSucceeds(
    aliceProfileRef.set(
      buildValidProfile(ALICE_UID, {
        subscriberId: "tariq_pppoe",
        linkedSubscriberKey: subKey,
        dueAmountBdt: 1200,
        connectionStatus: "DUE",
      })
    )
  );

  // 6. Bob STILL cannot read Alice's synced subscriber PII or re-claim the already claimed token
  await assertFails(bobDb.collection("subscribers").doc(subKey).get());
  await assertFails(
    bobDb.collection("subscriber_claims").doc(claimToken).update({
      linkedUserId: BOB_UID,
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Verified Admin can verify or reject customer TxnIDs & clear due across billing_profile and subscribers", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const aliceProfileRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("billing_profile")
    .doc("current");
  await assertSucceeds(
    aliceProfileRef.set(
      buildValidProfile(ALICE_UID, {
        linkedSubscriberKey: "",
        dueAmountBdt: 1200,
        connectionStatus: "DUE",
      })
    )
  );

  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("payments")
      .doc("pay_1")
      .set(buildValidPayment(ALICE_UID))
  );
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("payments")
      .doc("pay_bad")
      .set(buildValidPayment(ALICE_UID, { transactionId: "FAKE9999" }))
  );
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("complaints")
      .doc("comp_1")
      .set(buildValidComplaint(ALICE_UID))
  );

  // Non-admin cannot run collectionGroup queries
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(bobDb.collectionGroup("payments").get());
  await assertFails(bobDb.collectionGroup("complaints").get());

  // Verified Admin can list payments & complaints, reject invalid TxnID, verify valid TxnID, and clear Due
  const adminDb = testEnv
    .authenticatedContext(ADMIN_UID, {
      email: ADMIN_EMAIL,
      email_verified: true,
    })
    .firestore();

  await assertSucceeds(adminDb.collectionGroup("payments").get());
  await assertSucceeds(adminDb.collectionGroup("complaints").get());

  await assertSucceeds(
    adminDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("payments")
      .doc("pay_bad")
      .update({
        status: "REJECTED",
        note: "TxnID not received in merchant wallet",
        updatedAt: new Date(Date.now() - 1000),
      })
  );

  await assertSucceeds(
    adminDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("payments")
      .doc("pay_1")
      .update({
        status: "VERIFIED",
        updatedAt: new Date(Date.now() - 1000),
      })
  );

  await assertSucceeds(
    adminDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("billing_profile")
      .doc("current")
      .update({
        dueAmountBdt: 0,
        connectionStatus: "ACTIVE",
        updatedAt: new Date(Date.now() - 1000),
      })
  );

  await assertSucceeds(
    adminDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("complaints")
      .doc("comp_1")
      .update({
        status: "IN_PROGRESS",
        updatedAt: new Date(Date.now() - 1000),
      })
  );
});
