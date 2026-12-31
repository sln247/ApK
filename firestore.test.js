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
    connectionDate: "2022-03-14",
    address: "House 12, Road 4",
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
      connectionDate: "2022-04-01",
      address: "House 15, Road 6",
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
  // Knowing the password is not enough: self-linking is refused.
  await assertFails(
    aliceDb.collection("subscriber_claims").doc(claimToken).update({
      linkedUserId: ALICE_UID,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    aliceDb.collection("subscribers").doc(subKey).update({
      linkedUserId: ALICE_UID,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  // The customer files a request, and only for herself.
  const request = {
    userId: ALICE_UID,
    email: "",
    subscriberKey: subKey,
    claimToken,
    createdAt: new Date(Date.now() - 1000),
  };
  await assertFails(aliceDb.collection("link_requests").doc("someone_else").set(request));
  await assertSucceeds(aliceDb.collection("link_requests").doc(ALICE_UID).set(request));
  // The admin grants the link.
  const approval = adminDb.batch();
  const change = {
    linkedUserId: ALICE_UID,
    syncedByAdminUid: ADMIN_UID,
    updatedAt: new Date(Date.now() - 900),
  };
  approval.update(adminDb.collection("subscriber_claims").doc(claimToken), change);
  approval.update(adminDb.collection("subscribers").doc(subKey), change);
  approval.delete(adminDb.collection("link_requests").doc(ALICE_UID));
  await assertSucceeds(approval.commit());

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

test("Verified Admin syncs extended Client List & Active Monitoring fields, while customer cannot tamper", async () => {
  const adminDb = testEnv
    .authenticatedContext(ADMIN_UID, {
      email: ADMIN_EMAIL,
      email_verified: true,
    })
    .firestore();
  const subKey = "sl_110";
  const token = sha256Hex(`${subKey}:1234`);

  await assertSucceeds(
    adminDb.collection("subscribers").doc(subKey).set(
      buildValidSyncedSubscriber(ADMIN_UID, subKey, token, {
        subscriberId: "SL@110",
        rawPanelStatus: "Active",
        zoneArea: "Mirpur-10",
        subZoneBox: "Box-A4",
        connectionType: "PPPoE",
        ipAddress: "10.10.20.110",
        macAddress: "AA:BB:CC:DD:EE:01",
        activeOnline: true,
        hasMonitoringSnapshot: true,
        liveIp: "10.10.20.110",
        uptime: "04:25:10",
        callerIdMac: "AA:BB:CC:DD:EE:01",
        rxRate: "24.5 Mbps",
        txRate: "12.1 Mbps",
        rxTotal: "3.2 GB",
        txTotal: "1.1 GB",
        nasInterface: "ether2-pppoe",
        pingDetails: "3.4 ms • 0% loss",
        linkedUserId: ALICE_UID,
      })
    )
  );

  // Admin can update live traffic & pingDetails
  await assertSucceeds(
    adminDb.collection("subscribers").doc(subKey).update({
      rxRate: "28.0 Mbps",
      pingDetails: "2.9 ms • 0% loss",
      syncedByAdminUid: ADMIN_UID,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Oversized pingDetails (> 120 chars) is rejected
  await assertFails(
    adminDb.collection("subscribers").doc(subKey).update({
      pingDetails: "x".repeat(121),
      syncedByAdminUid: ADMIN_UID,
      updatedAt: new Date(Date.now() - 400),
    })
  );

  // Linked customer cannot tamper with pingDetails or monitoring fields
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertFails(
    aliceDb.collection("subscribers").doc(subKey).update({
      pingDetails: "1.0 ms • tampered",
      updatedAt: new Date(Date.now() - 300),
    })
  );

  // Admin can prune stale subscribers
  await assertSucceeds(adminDb.collection("subscribers").doc(subKey).delete());

  // Customer cannot delete subscribers
  await assertFails(aliceDb.collection("subscribers").doc(subKey).delete());
});

test("Linked customer and verified Admin can exchange real-time support_chats messages without cross-user leaks", async () => {
  const adminDb = testEnv
    .authenticatedContext(ADMIN_UID, {
      email: ADMIN_EMAIL,
      email_verified: true,
    })
    .firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  const subKey = "sl_110";
  const token = sha256Hex(`${subKey}:1234`);
  await assertSucceeds(
    adminDb.collection("subscribers").doc(subKey).set(
      buildValidSyncedSubscriber(ADMIN_UID, subKey, token, {
        subscriberId: "SL@110",
        linkedUserId: ALICE_UID,
      })
    )
  );

  const now = new Date(Date.now() - 1000);
  // Alice can observe non-existent thread cleanly and start a chat as CUSTOMER
  await assertSucceeds(aliceDb.collection("support_chats").doc(subKey).get());
  await assertSucceeds(
    aliceDb.collection("support_chats").doc(subKey).set({
      subscriberKey: subKey,
      subscriberId: "SL@110",
      customerName: "Alice",
      linkedUserId: ALICE_UID,
      lastMessage: "Amar net slow hocche",
      lastSenderRole: "CUSTOMER",
      unreadForAdmin: 1,
      unreadForCustomer: 0,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    aliceDb
      .collection("support_chats")
      .doc(subKey)
      .collection("messages")
      .doc("msg_1")
      .set({
        subscriberKey: subKey,
        senderUid: ALICE_UID,
        senderRole: "CUSTOMER",
        senderName: "Alice",
        text: "Amar net slow hocche",
        createdAt: now,
      })
  );

  // Customer cannot spoof ADMIN role
  await assertFails(
    aliceDb
      .collection("support_chats")
      .doc(subKey)
      .collection("messages")
      .doc("msg_spoof")
      .set({
        subscriberKey: subKey,
        senderUid: ALICE_UID,
        senderRole: "ADMIN",
        senderName: "Fake Admin",
        text: "Forged reply",
        createdAt: now,
      })
  );

  // Bob cannot list or read Alice's chat
  await assertFails(bobDb.collection("support_chats").get());
  await assertFails(bobDb.collection("support_chats").doc(subKey).get());
  await assertFails(
    bobDb.collection("support_chats").doc(subKey).collection("messages").get()
  );

  // Admin can list threads, read messages, and reply as ADMIN
  await assertSucceeds(adminDb.collection("support_chats").get());
  await assertSucceeds(
    adminDb.collection("support_chats").doc(subKey).collection("messages").get()
  );
  const replyTime = new Date(Date.now() - 500);
  await assertSucceeds(
    adminDb
      .collection("support_chats")
      .doc(subKey)
      .collection("messages")
      .doc("msg_2")
      .set({
        subscriberKey: subKey,
        senderUid: ADMIN_UID,
        senderRole: "ADMIN",
        senderName: "Rocket ISP Admin",
        text: "Line check korchi apnar.",
        createdAt: replyTime,
      })
  );
  await assertSucceeds(
    adminDb.collection("support_chats").doc(subKey).update({
      lastMessage: "Line check korchi apnar.",
      lastSenderRole: "ADMIN",
      unreadForAdmin: 0,
      unreadForCustomer: 1,
      updatedAt: replyTime,
    })
  );

  // Alice can mark customer unread = 0
  await assertSucceeds(
    aliceDb.collection("support_chats").doc(subKey).update({
      unreadForCustomer: 0,
      updatedAt: new Date(Date.now() - 200),
    })
  );
});

test("Screen sharing sessions allow Admin request and Customer live stream with strict ownership & frame size limit", async () => {
  const adminDb = testEnv
    .authenticatedContext(ADMIN_UID, {
      email: ADMIN_EMAIL,
      email_verified: true,
    })
    .firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  const subKey = "sl_110";
  const token = sha256Hex(`${subKey}:1234`);
  await assertSucceeds(
    adminDb.collection("subscribers").doc(subKey).set(
      buildValidSyncedSubscriber(ADMIN_UID, subKey, token, {
        subscriberId: "SL@110",
        linkedUserId: ALICE_UID,
      })
    )
  );

  const now = new Date(Date.now() - 1000);
  await assertSucceeds(aliceDb.collection("screen_share_sessions").doc(subKey).get());

  // Admin requests screen share
  await assertSucceeds(
    adminDb.collection("screen_share_sessions").doc(subKey).set({
      subscriberKey: subKey,
      subscriberId: "SL@110",
      customerName: "Alice",
      linkedUserId: ALICE_UID,
      status: "REQUESTED",
      requestedByAdminUid: ADMIN_UID,
      frameBase64: "",
      frameSeq: 0,
      frameWidth: 0,
      frameHeight: 0,
      deviceInfo: "",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Bob cannot read or hijack session
  await assertFails(bobDb.collection("screen_share_sessions").get());
  await assertFails(bobDb.collection("screen_share_sessions").doc(subKey).get());
  await assertFails(
    bobDb.collection("screen_share_sessions").doc(subKey).update({
      linkedUserId: BOB_UID,
      status: "SHARING",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Alice starts sharing frames
  await assertSucceeds(
    aliceDb.collection("screen_share_sessions").doc(subKey).update({
      status: "SHARING",
      frameBase64: "AQIDBA==",
      frameSeq: 1,
      frameWidth: 360,
      frameHeight: 780,
      deviceInfo: "Android 14",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Oversized frame rejected
  await assertFails(
    aliceDb.collection("screen_share_sessions").doc(subKey).update({
      status: "SHARING",
      frameBase64: "A".repeat(360000),
      frameSeq: 2,
      updatedAt: new Date(Date.now() - 300),
    })
  );

  // Admin can view list and end session
  await assertSucceeds(adminDb.collection("screen_share_sessions").get());
  await assertSucceeds(
    adminDb.collection("screen_share_sessions").doc(subKey).update({
      status: "ENDED",
      requestedByAdminUid: ADMIN_UID,
      frameBase64: "",
      updatedAt: new Date(Date.now() - 200),
    })
  );
});

test("pppoe_users collection enforces admin-only atomic clear + batch-write and strict schema", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const adminDb = testEnv
    .authenticatedContext(ADMIN_UID, {
      email: ADMIN_EMAIL,
      email_verified: true,
    })
    .firestore();

  const now = new Date(Date.now() - 2000);
  const makePppoeUser = (key, subId, name) => ({
    subscriberKey: key,
    subscriberId: subId,
    customerName: name,
    phoneNumber: "01711000110",
    packageName: "50 Mbps",
    monthlyFeeBdt: 1000,
    dueAmountBdt: 0,
    billingCycle: "Monthly • Due 10th",
    connectionStatus: "ACTIVE",
    rawPanelStatus: "Active",
    zoneArea: "Zone A",
    subZoneBox: "Box 1",
    connectionType: "PPPoE",
    ipAddress: "10.0.0.10",
    macAddress: "AA:BB:CC:DD:EE:01",
    syncedByAdminUid: ADMIN_UID,
    syncBatchId: "batch_001",
    createdAt: now,
    updatedAt: now,
  });

  // Seed stale records as Admin
  const seedBatch = adminDb.batch();
  seedBatch.set(
    adminDb.collection("pppoe_users").doc("stale_old_1"),
    makePppoeUser("stale_old_1", "STALE@1", "Old User 1")
  );
  seedBatch.set(
    adminDb.collection("pppoe_users").doc("sl_110"),
    makePppoeUser("sl_110", "SL@110", "Old Name 110")
  );
  await assertSucceeds(seedBatch.commit());

  // Unauthenticated and non-admin customer reads/writes must fail
  await assertFails(unauthDb.collection("pppoe_users").get());
  await assertFails(aliceDb.collection("pppoe_users").get());
  await assertFails(aliceDb.collection("pppoe_users").doc("sl_110").get());
  await assertFails(
    aliceDb.collection("pppoe_users").doc("sl_111").set(makePppoeUser("sl_111", "SL@111", "Alice"))
  );

  // Admin executes atomic batch: deletes stale_old_1 and writes sl_110 + sl_111 preserving createdAt on sl_110
  const updateTs = new Date(Date.now() - 500);
  const atomicBatch = adminDb.batch();
  atomicBatch.delete(adminDb.collection("pppoe_users").doc("stale_old_1"));
  atomicBatch.set(
    adminDb.collection("pppoe_users").doc("sl_110"),
    {
      ...makePppoeUser("sl_110", "SL@110", "Updated Name 110"),
      syncBatchId: "batch_002",
      updatedAt: updateTs,
    }
  );
  atomicBatch.set(
    adminDb.collection("pppoe_users").doc("sl_111"),
    {
      ...makePppoeUser("sl_111", "SL@111", "New User 111"),
      syncBatchId: "batch_002",
      createdAt: updateTs,
      updatedAt: updateTs,
    }
  );
  await assertSucceeds(atomicBatch.commit());

  const snap = await assertSucceeds(adminDb.collection("pppoe_users").get());
  const keys = snap.docs.map((d) => d.id).sort();
  if (JSON.stringify(keys) !== JSON.stringify(["sl_110", "sl_111"])) {
    throw new Error(`Expected exact keys [sl_110, sl_111], got ${JSON.stringify(keys)}`);
  }

  // Reject future updatedAt or unknown fields
  await assertFails(
    adminDb.collection("pppoe_users").doc("sl_112").set({
      ...makePppoeUser("sl_112", "SL@112", "Future Ts"),
      updatedAt: new Date(Date.now() + 60000),
    })
  );
  await assertFails(
    adminDb.collection("pppoe_users").doc("sl_112").set({
      ...makePppoeUser("sl_112", "SL@112", "Extra Key"),
      unexpectedField: true,
    })
  );
});

test("app_releases and APK chunks allow admin publish, signed-in read-only, and block unauth/customer tamper/insecure HTTP URLs", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const adminDb = testEnv
    .authenticatedContext(ADMIN_UID, {
      email: ADMIN_EMAIL,
      email_verified: true,
    })
    .firestore();

  const now = new Date(Date.now() - 2000);
  const bundleId = "bundle_v2_001";
  const releaseDoc = {
    appId: "rocket_care",
    appName: "Rocket Care",
    packageName: "com.rocketisp.customer",
    versionCode: 2,
    versionName: "1.1",
    releaseNotes: "Built-in live self-updater and bug fixes",
    deliveryMode: "FIRESTORE_CHUNKS",
    packageBundleId: bundleId,
    chunkCount: 1,
    apkSizeBytes: 12,
    apkSha256: sha256Hex("fake-apk-bin"),
    apkDownloadUrl: "",
    isMandatory: false,
    publishedByUid: ADMIN_UID,
    createdAt: now,
    updatedAt: now,
  };
  const chunkDoc = {
    appId: "rocket_care",
    packageBundleId: bundleId,
    chunkIndex: 0,
    dataBase64: Buffer.from("fake-apk-bin").toString("base64"),
    updatedAt: now,
  };

  // Unauthenticated reads & writes must fail
  await assertFails(unauthDb.collection("app_releases").doc("rocket_care").get());
  await assertFails(unauthDb.collection("app_releases").doc("rocket_care").set(releaseDoc));

  // Customer cannot publish or tamper releases or chunks
  await assertFails(aliceDb.collection("app_releases").doc("rocket_care").set(releaseDoc));
  await assertFails(
    aliceDb
      .collection("app_releases")
      .doc("rocket_care")
      .collection("packages")
      .doc(bundleId)
      .collection("chunks")
      .doc("chunk_0000")
      .set(chunkDoc)
  );

  // Admin publishes chunk and release doc
  await assertSucceeds(
    adminDb
      .collection("app_releases")
      .doc("rocket_care")
      .collection("packages")
      .doc(bundleId)
      .collection("chunks")
      .doc("chunk_0000")
      .set(chunkDoc)
  );
  await assertSucceeds(
    adminDb.collection("app_releases").doc("rocket_care").set(releaseDoc)
  );

  // Signed-in Customer can read release manifest & chunks
  await assertSucceeds(aliceDb.collection("app_releases").doc("rocket_care").get());
  await assertSucceeds(
    aliceDb
      .collection("app_releases")
      .doc("rocket_care")
      .collection("packages")
      .doc(bundleId)
      .collection("chunks")
      .get()
  );

  // Customer cannot update or delete release
  await assertFails(
    aliceDb.collection("app_releases").doc("rocket_care").update({
      versionCode: 99,
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(aliceDb.collection("app_releases").doc("rocket_care").delete());

  // Admin can push DIRECT_HTTPS update, but non-HTTPS URL or invalid appId is rejected
  await assertFails(
    adminDb.collection("app_releases").doc("rocket_care").update({
      deliveryMode: "DIRECT_HTTPS",
      apkDownloadUrl: "http://insecure.example.com/app.apk",
      updatedAt: new Date(Date.now() - 400),
    })
  );
  await assertFails(
    adminDb.collection("app_releases").doc("unknown_app").set({
      ...releaseDoc,
      appId: "unknown_app",
    })
  );
  await assertSucceeds(
    adminDb.collection("app_releases").doc("rocket_care").update({
      versionCode: 3,
      versionName: "1.2",
      deliveryMode: "DIRECT_HTTPS",
      apkDownloadUrl: "https://updates.rocketisp.example/RocketCare-1.2.apk",
      chunkCount: 0,
      packageBundleId: "",
      updatedAt: new Date(Date.now() - 300),
    })
  );

  // Admin writes version history and config/current + config/rollback; customer cannot modify or read private version history
  const versionDoc = {
    versionId: "v_000003",
    appId: "rocket_care",
    versionCode: 3,
    versionName: "1.2",
    releaseTag: "care-v1.2",
    releaseStatus: "ACTIVE",
    apkDownloadUrl: "https://updates.rocketisp.example/RocketCare-1.2.apk",
    apkSha256: sha256Hex("care-1.2"),
    signingCertSha256: sha256Hex("cert-1"),
  };
  await assertSucceeds(
    adminDb.collection("app_releases").doc("rocket_care").collection("versions").doc("v_000003").set(versionDoc)
  );
  await assertSucceeds(
    adminDb.collection("app_releases").doc("rocket_care").collection("config").doc("current").set(versionDoc)
  );
  await assertSucceeds(
    aliceDb.collection("app_releases").doc("rocket_care").collection("config").doc("current").get()
  );
  await assertFails(
    aliceDb.collection("app_releases").doc("rocket_care").collection("versions").doc("v_000003").get()
  );
  await assertFails(
    aliceDb.collection("app_releases").doc("rocket_care").collection("config").doc("current").set(versionDoc)
  );
});

test("Verified Admin syncs genuine ISP monitoring telemetry (peaks, timestamp, samples) and customers cannot tamper with it", async () => {
  const adminDb = testEnv
    .authenticatedContext(ADMIN_UID, {
      email: ADMIN_EMAIL,
      email_verified: true,
    })
    .firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();

  const subKey = "tariq_mon";
  const claimToken = sha256Hex(`${subKey}:Pass1234`);
  const ts = Date.now() - 1000;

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
      .set(
        buildValidSyncedSubscriber(ADMIN_UID, subKey, claimToken, {
          activeOnline: true,
          hasMonitoringSnapshot: true,
          rxRate: "18.4 Mbps",
          txRate: "9.2 Mbps",
          rxTotal: "12.4 GB",
          txTotal: "2.1 GB",
          peakRxRate: "24.6 Mbps",
          peakTxRate: "11.5 Mbps",
          monitoringUpdatedAtMs: ts,
          trafficSamplesCsv: `18400000|9200000|${ts}`,
          pingDetails: "14 ms • 0% loss",
        })
      )
  );

  // Reject negative monitoringUpdatedAtMs and oversized trafficSamplesCsv
  await assertFails(
    adminDb.collection("subscribers").doc(subKey).update({
      monitoringUpdatedAtMs: -5,
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    adminDb.collection("subscribers").doc(subKey).update({
      trafficSamplesCsv: "x".repeat(520),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Customer claims and reads their own telemetry, but cannot tamper with monitoring fields
  // Knowing the password is not enough: self-linking is refused.
  await assertFails(
    aliceDb.collection("subscriber_claims").doc(claimToken).update({
      linkedUserId: ALICE_UID,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    aliceDb.collection("subscribers").doc(subKey).update({
      linkedUserId: ALICE_UID,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  // The customer files a request, and only for herself.
  const request = {
    userId: ALICE_UID,
    email: "",
    subscriberKey: subKey,
    claimToken,
    createdAt: new Date(Date.now() - 1000),
  };
  await assertFails(aliceDb.collection("link_requests").doc("someone_else").set(request));
  await assertSucceeds(aliceDb.collection("link_requests").doc(ALICE_UID).set(request));
  // The admin grants the link.
  const approval = adminDb.batch();
  const change = {
    linkedUserId: ALICE_UID,
    syncedByAdminUid: ADMIN_UID,
    updatedAt: new Date(Date.now() - 900),
  };
  approval.update(adminDb.collection("subscriber_claims").doc(claimToken), change);
  approval.update(adminDb.collection("subscribers").doc(subKey), change);
  approval.delete(adminDb.collection("link_requests").doc(ALICE_UID));
  await assertSucceeds(approval.commit());
  await assertSucceeds(aliceDb.collection("subscribers").doc(subKey).get());
  await assertFails(
    aliceDb.collection("subscribers").doc(subKey).update({
      rxRate: "999 Mbps",
      peakRxRate: "999 Mbps",
      updatedAt: new Date(Date.now() - 400),
    })
  );
});

test("notices allow Admin CRUD/toggle/push and authenticated read-only while blocking unauth and customer tampering", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const adminDb = testEnv
    .authenticatedContext(ADMIN_UID, {
      email: ADMIN_EMAIL,
      email_verified: true,
    })
    .firestore();

  const nowMs = Date.now() - 2000;
  const now = new Date(nowMs);
  const noticeDoc = {
    title: "Fiber Maintenance Tonight",
    description: "Core router upgrade between 2:00 AM and 2:30 AM.",
    publishedDateLabel: "06 Dec 2026",
    publishedAtMs: nowMs,
    updatedAtMs: nowMs,
    active: true,
    pushSequence: 1,
    createdByUid: ADMIN_UID,
    updatedByUid: ADMIN_UID,
    createdAt: now,
    updatedAt: now,
  };

  // Unauthenticated reads & writes rejected
  await assertFails(unauthDb.collection("notices").get());
  await assertFails(unauthDb.collection("notices").doc("notice_1").set(noticeDoc));

  // Customer cannot create, update, or delete notices
  await assertFails(aliceDb.collection("notices").doc("notice_1").set(noticeDoc));

  // Admin creates active notice
  await assertSucceeds(adminDb.collection("notices").doc("notice_1").set(noticeDoc));

  // Authenticated customer can list & read notices
  await assertSucceeds(aliceDb.collection("notices").get());
  await assertSucceeds(aliceDb.collection("notices").doc("notice_1").get());

  // Customer cannot deactivate, spoof, or delete notice
  await assertFails(
    aliceDb.collection("notices").doc("notice_1").update({
      active: false,
      updatedByUid: ALICE_UID,
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(aliceDb.collection("notices").doc("notice_1").delete());

  // Admin can deactivate and bump pushSequence while keeping createdAt/createdByUid immutable
  await assertSucceeds(
    adminDb.collection("notices").doc("notice_1").update({
      active: false,
      pushSequence: 2,
      updatedAtMs: Date.now() - 500,
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    adminDb.collection("notices").doc("notice_1").update({
      createdByUid: "other_admin",
      updatedAt: new Date(Date.now() - 400),
    })
  );
  await assertSucceeds(adminDb.collection("notices").doc("notice_1").delete());
});

test("fcm_tokens enforce strict owner-only registration and cross-user isolation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const unauthDb = testEnv.unauthenticatedContext().firestore();

  const tokenStr = "fcm_sample_token_value_1234567890_abcdef";
  const tokenId = sha256Hex(tokenStr);
  const now = new Date(Date.now() - 1000);
  const payload = {
    userId: ALICE_UID,
    subscriberKey: "sl_110",
    token: tokenStr,
    platform: "ANDROID",
    appId: "rocket_care",
    appVersionCode: 3,
    updatedAt: now,
  };

  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("fcm_tokens").doc(tokenId).set(payload)
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("fcm_tokens").doc(tokenId).set(payload)
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("fcm_tokens").doc(tokenId).get()
  );

  // Cross-user access denied
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("fcm_tokens").doc(tokenId).get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("fcm_tokens").doc(tokenId).set({
      ...payload,
      userId: BOB_UID,
    })
  );
});

test("Cloud Connect enforces server_vault lockout, role isolation, panel namespace isolation, and remote device revocation", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const adminDb = testEnv
    .authenticatedContext(ADMIN_UID, {
      email: ADMIN_EMAIL,
      email_verified: true,
    })
    .firestore();

  const now = new Date(Date.now() - 1000);
  const nowMs = Date.now() - 1000;

  // 1. /server_vault is strictly inaccessible to ALL client SDKs (even Admin)
  await assertFails(adminDb.collection("server_vault").doc(ADMIN_UID).get());
  await assertFails(
    adminDb.collection("server_vault").doc(ADMIN_UID).set({ secret: "abc" })
  );
  await assertFails(aliceDb.collection("server_vault").doc(ALICE_UID).get());

  // 2. Customer Alice CANNOT self-assign role = ADMIN on /cloud_accounts
  await assertFails(
    aliceDb.collection("cloud_accounts").doc(ALICE_UID).set({
      userId: ALICE_UID,
      email: "alice@example.com",
      displayName: "Alice",
      role: "ADMIN",
      activePanelId: "",
      syncStatus: "CONNECTED",
      lastSyncAtMs: 0,
      lastBackupAtMs: 0,
      autoBackupEnabled: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Customer Alice creates her own CUSTOMER Cloud Account
  await assertSucceeds(
    aliceDb.collection("cloud_accounts").doc(ALICE_UID).set({
      userId: ALICE_UID,
      email: "alice@example.com",
      displayName: "Alice",
      role: "CUSTOMER",
      activePanelId: "",
      syncStatus: "CONNECTED",
      lastSyncAtMs: 0,
      lastBackupAtMs: 0,
      autoBackupEnabled: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Customer cannot list cloud_accounts or read another user's Cloud Account
  await assertFails(unauthDb.collection("cloud_accounts").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("cloud_accounts").doc(ALICE_UID).get());
  await assertFails(adminDb.collection("cloud_accounts").get());

  // Customer cannot create ISP Panels or Admin devices under her account
  await assertFails(
    aliceDb.collection("cloud_accounts").doc(ALICE_UID).collection("panels").doc("p1").set({
      panelId: "p1",
      userId: ALICE_UID,
      panelName: "Panel 1",
      panelUrl: "https://rocketinternet.ispdigital.cloud",
      panelUsername: "reseller1",
      status: "ACTIVE",
      credentialStatus: "VAULT_ENCRYPTED",
      lastSuccessfulConnectionMs: nowMs,
      lastSyncAtMs: nowMs,
      subscriberCount: 0,
      onlineCount: 0,
      offlineCount: 0,
      archivedAtMs: 0,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertFails(
    aliceDb.collection("cloud_accounts").doc(ALICE_UID).collection("devices").doc("dev1").set({
      deviceId: "dev1",
      userId: ALICE_UID,
      appId: "rocket_isp_manager",
      deviceName: "Pixel 9",
      platform: "ANDROID",
      appVersionName: "1.2",
      authorized: true,
      revoked: false,
      lastActiveAtMs: nowMs,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Customer registers Rocket Care device, and once revoked cannot self-unrevoke
  await assertSucceeds(
    aliceDb.collection("cloud_accounts").doc(ALICE_UID).collection("devices").doc("care_dev_1").set({
      deviceId: "care_dev_1",
      userId: ALICE_UID,
      appId: "rocket_care",
      deviceName: "Samsung A55",
      platform: "ANDROID",
      appVersionName: "1.2",
      authorized: true,
      revoked: false,
      lastActiveAtMs: nowMs,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    aliceDb.collection("cloud_accounts").doc(ALICE_UID).collection("devices").doc("care_dev_1").update({
      authorized: false,
      revoked: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    aliceDb.collection("cloud_accounts").doc(ALICE_UID).collection("devices").doc("care_dev_1").update({
      authorized: true,
      revoked: false,
      updatedAt: new Date(Date.now() - 300),
    })
  );

  // Admin creates Admin Cloud Account + ISP Panel (must NOT expose panelPassword!) + Backup + Sync Log
  await assertSucceeds(
    adminDb.collection("cloud_accounts").doc(ADMIN_UID).set({
      userId: ADMIN_UID,
      email: ADMIN_EMAIL,
      displayName: "Rocket Admin",
      role: "ADMIN",
      activePanelId: "panel_main_1",
      syncStatus: "CONNECTED",
      lastSyncAtMs: nowMs,
      lastBackupAtMs: nowMs,
      autoBackupEnabled: true,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertFails(
    adminDb.collection("cloud_accounts").doc(ADMIN_UID).collection("panels").doc("panel_main_1").set({
      panelId: "panel_main_1",
      userId: ADMIN_UID,
      panelName: "Primary ISP Panel",
      panelUrl: "https://rocketinternet.ispdigital.cloud",
      panelUsername: "admin",
      panelPassword: "plaintext_forbidden",
      status: "ACTIVE",
      credentialStatus: "VAULT_ENCRYPTED",
      lastSuccessfulConnectionMs: nowMs,
      lastSyncAtMs: nowMs,
      subscriberCount: 10,
      onlineCount: 8,
      offlineCount: 2,
      archivedAtMs: 0,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    adminDb.collection("cloud_accounts").doc(ADMIN_UID).collection("panels").doc("panel_main_1").set({
      panelId: "panel_main_1",
      userId: ADMIN_UID,
      panelName: "Primary ISP Panel",
      panelUrl: "https://rocketinternet.ispdigital.cloud",
      panelUsername: "admin",
      status: "ACTIVE",
      credentialStatus: "VAULT_ENCRYPTED",
      lastSuccessfulConnectionMs: nowMs,
      lastSyncAtMs: nowMs,
      subscriberCount: 10,
      onlineCount: 8,
      offlineCount: 2,
      archivedAtMs: 0,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    adminDb
      .collection("cloud_accounts")
      .doc(ADMIN_UID)
      .collection("panels")
      .doc("panel_main_1")
      .collection("backups")
      .doc("bk_1")
      .set({
        backupId: "bk_1",
        userId: ADMIN_UID,
        panelId: "panel_main_1",
        panelUrl: "https://rocketinternet.ispdigital.cloud",
        backupType: "MANUAL",
        subscriberCount: 10,
        activeNoticeCount: 1,
        summary: "Manual snapshot of 10 subscribers",
        payloadJson: "{\"subscriberCount\":10}",
        createdAtMs: nowMs,
        createdAt: now,
      })
  );
  await assertSucceeds(
    adminDb.collection("cloud_accounts").doc(ADMIN_UID).collection("sync_logs").doc("log_1").set({
      logId: "log_1",
      userId: ADMIN_UID,
      panelId: "panel_main_1",
      eventType: "PANEL_SYNC",
      status: "SUCCESS",
      syncedCount: 10,
      onlineCount: 8,
      offlineCount: 2,
      message: "Synced 10 subscribers cleanly",
      source: "ANDROID_ADMIN",
      timestampMs: nowMs,
      createdAt: now,
    })
  );
  await assertFails(
    adminDb.collection("cloud_accounts").doc(ADMIN_UID).collection("sync_logs").doc("log_1").update({
      status: "ERROR",
    })
  );

  // Nested /server_vault/{uid}/panels/{panelId} strictly blocked from all client SDKs (even Admin)
  await assertFails(
    adminDb.collection("server_vault").doc(ADMIN_UID).collection("panels").doc("panel_main_1").get()
  );
  await assertFails(
    adminDb.collection("server_vault").doc(ADMIN_UID).collection("panels").doc("panel_main_1").set({
      encryptedCredentials: "v1:fake",
    })
  );
  await assertFails(
    aliceDb.collection("server_vault").doc(ADMIN_UID).collection("panels").doc("panel_main_1").get()
  );

  // /admins collection cannot be written or listed by anyone (prevents admin escalation)
  await assertFails(aliceDb.collection("admins").get());
  await assertFails(aliceDb.collection("admins").doc(ALICE_UID).set({ uid: ALICE_UID }));
  await assertFails(adminDb.collection("admins").get());
  await assertFails(adminDb.collection("admins").doc(BOB_UID).set({ uid: BOB_UID }));

  // Customer Alice cannot escalate her cloud_accounts role from CUSTOMER to ADMIN on update
  await assertFails(
    aliceDb.collection("cloud_accounts").doc(ALICE_UID).update({
      role: "ADMIN",
      updatedAt: new Date(Date.now() - 200),
    })
  );

  // Panel metadata rejects password / apiKey / encryptedCredentials fields
  await assertFails(
    adminDb.collection("cloud_accounts").doc(ADMIN_UID).collection("panels").doc("panel_main_2").set({
      panelId: "panel_main_2",
      userId: ADMIN_UID,
      panelName: "Secondary Panel",
      panelUrl: "https://rocketinternet.ispdigital.cloud",
      panelUsername: "admin2",
      encryptedCredentials: "forbidden_field",
      status: "ACTIVE",
      credentialStatus: "VAULT_ENCRYPTED",
      lastSuccessfulConnectionMs: nowMs,
      lastSyncAtMs: nowMs,
      subscriberCount: 0,
      onlineCount: 0,
      offlineCount: 0,
      archivedAtMs: 0,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Owner preferences enforce strict owner-only access and canonical schema
  await assertSucceeds(
    aliceDb.collection("cloud_accounts").doc(ALICE_UID).collection("preferences").doc("default").set({
      userId: ALICE_UID,
      language: "BN",
      autoBackupEnabled: true,
      monitoringNotificationsEnabled: true,
      noticeAlertsEnabled: true,
      updatedAt: now,
    })
  );
  await assertFails(
    bobDb.collection("cloud_accounts").doc(ALICE_UID).collection("preferences").doc("default").get()
  );
  await assertFails(
    aliceDb.collection("cloud_accounts").doc(ALICE_UID).collection("preferences").doc("default").set({
      userId: ALICE_UID,
      language: "BN",
      autoBackupEnabled: true,
      monitoringNotificationsEnabled: true,
      noticeAlertsEnabled: true,
      updatedAtMs: nowMs,
      updatedAt: now,
    })
  );
});

test("Subscriber & BillingProfile rules accept EXPIRED/UNKNOWN and valid remainingDays fields while rejecting out-of-range values", async () => {
  const adminDb = testEnv
    .authenticatedContext(ADMIN_UID, {
      email: ADMIN_EMAIL,
      email_verified: true,
    })
    .firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();

  const expiredToken = sha256Hex("sub_exp:pass");
  await assertSucceeds(
    adminDb
      .collection("subscribers")
      .doc("sub_exp")
      .set(
        buildValidSyncedSubscriber(ADMIN_UID, "sub_exp", expiredToken, {
          subscriberId: "sub_exp",
          connectionStatus: "EXPIRED",
          remainingDaysText: "Expired",
          remainingDaysCount: -2,
          linkedUserId: ALICE_UID,
        })
      )
  );

  await assertSucceeds(
    adminDb
      .collection("subscribers")
      .doc("sub_unk")
      .set(
        buildValidSyncedSubscriber(ADMIN_UID, "sub_unk", sha256Hex("sub_unk:pass"), {
          subscriberId: "sub_unk",
          connectionStatus: "UNKNOWN",
          remainingDaysText: "",
          remainingDaysCount: null,
          billingCycle: "",
        })
      )
  );

  // Reject invalid status or out-of-range remainingDaysCount or oversized remainingDaysText
  await assertFails(
    adminDb
      .collection("subscribers")
      .doc("sub_bad_status")
      .set(
        buildValidSyncedSubscriber(ADMIN_UID, "sub_bad_status", sha256Hex("sub_bad:pass"), {
          connectionStatus: "UNMONITORED",
        })
      )
  );
  await assertFails(
    adminDb
      .collection("subscribers")
      .doc("sub_bad_days")
      .set(
        buildValidSyncedSubscriber(ADMIN_UID, "sub_bad_days", sha256Hex("sub_days:pass"), {
          remainingDaysCount: 999999,
        })
      )
  );
  await assertFails(
    adminDb
      .collection("subscribers")
      .doc("sub_bad_text")
      .set(
        buildValidSyncedSubscriber(ADMIN_UID, "sub_bad_text", sha256Hex("sub_text:pass"), {
          remainingDaysText: "x".repeat(45),
        })
      )
  );

  // Owner can sync linked billing_profile matching EXPIRED subscriber
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("billing_profile")
      .doc("current")
      .set(
        buildValidProfile(ALICE_UID, {
          subscriberId: "sub_exp",
          linkedSubscriberKey: "sub_exp",
          connectionStatus: "EXPIRED",
          remainingDaysText: "Expired",
          remainingDaysCount: -2,
        })
      )
  );
});

test("Rocket Care multi-customer isolation blocks Customer B from reading or writing Customer A billing_profile, payments, complaints, link_requests, support_chats, and screen_share_sessions", async () => {
  const adminDb = testEnv
    .authenticatedContext(ADMIN_UID, {
      email: ADMIN_EMAIL,
      email_verified: true,
    })
    .firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 2000);
  const subKey = "alice_sub_1";
  const claimToken = sha256Hex("alice_sub_1:secret");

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
      .set(
        buildValidSyncedSubscriber(ADMIN_UID, subKey, claimToken, {
          subscriberId: "alice_pppoe",
          linkedUserId: ALICE_UID,
        })
      )
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("billing_profile").doc("current").set(
      buildValidProfile(ALICE_UID, {
        subscriberId: "alice_pppoe",
        linkedSubscriberKey: subKey,
        connectionStatus: "DUE",
      })
    )
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("payments").doc("pay_alice_1").set(
      buildValidPayment(ALICE_UID)
    )
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("complaints").doc("cmp_alice_1").set(
      buildValidComplaint(ALICE_UID)
    )
  );
  await assertSucceeds(
    aliceDb.collection("support_chats").doc(subKey).set({
      subscriberKey: subKey,
      subscriberId: "alice_pppoe",
      customerName: "Tariqul Islam",
      linkedUserId: ALICE_UID,
      lastMessage: "Need help with router",
      lastSenderRole: "CUSTOMER",
      unreadForAdmin: 1,
      unreadForCustomer: 0,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    adminDb.collection("screen_share_sessions").doc(subKey).set({
      subscriberKey: subKey,
      subscriberId: "alice_pppoe",
      customerName: "Tariqul Islam",
      linkedUserId: ALICE_UID,
      status: "REQUESTED",
      requestedByAdminUid: ADMIN_UID,
      frameBase64: "",
      frameSeq: 0,
      frameWidth: 0,
      frameHeight: 0,
      deviceInfo: "",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Bob (Customer B) cannot read or mutate ANY of Alice's private data
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("billing_profile").doc("current").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("billing_profile").doc("current").delete());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("payments").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("payments").doc("pay_alice_1").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("complaints").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("complaints").doc("cmp_alice_1").delete());
  await assertFails(bobDb.collection("link_requests").doc(ALICE_UID).get());
  await assertFails(
    bobDb.collection("link_requests").doc(ALICE_UID).set({
      userId: BOB_UID,
      email: "",
      subscriberKey: subKey,
      claimToken,
      createdAt: now,
    })
  );
  await assertFails(bobDb.collection("support_chats").doc(subKey).get());
  await assertFails(bobDb.collection("support_chats").doc(subKey).collection("messages").get());
  await assertFails(bobDb.collection("screen_share_sessions").doc(subKey).get());
  await assertFails(
    bobDb.collection("screen_share_sessions").doc(subKey).update({
      linkedUserId: BOB_UID,
      status: "SHARING",
      updatedAt: new Date(Date.now() - 500),
    })
  );
});



