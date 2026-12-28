const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

const ALICE_UID = "uid_alice_001";
const ALICE_EMAIL = "alice@water.sys";
const BOB_UID = "uid_bob_002";
const BOB_EMAIL = "bob@water.sys";
const CAROL_UID = "uid_carol_003";
const CAROL_EMAIL = "carol@water.sys";
const DAVE_UID = "uid_dave_004";
const DAVE_EMAIL = "dave@water.sys";
const EVE_UID = "uid_eve_005";
const EVE_EMAIL = "eve@water.sys";

const WS_ID = "WS-A1B2C3D4E5F6";
const WS_OTHER = "WS-Z9Y8X7W6V5U4";

const OWNER_PERMISSIONS = ["OWNER_ALL", "MANAGE_MEMBERS", "SYNC_READ", "SYNC_WRITE"];
const ADMIN_PERMISSIONS = ["MANAGE_MEMBERS", "SYNC_READ", "SYNC_WRITE"];
const MEMBER_PERMISSIONS = ["SYNC_READ", "SYNC_WRITE"];

function recentTimestamp(offsetMs = 1500) {
  return new Date(Date.now() - offsetMs);
}

function futureTimestamp() {
  return new Date(Date.now() + 60_000);
}

function verifiedContext(uid, email) {
  return testEnv.authenticatedContext(uid, {
    email,
    email_verified: true,
  });
}

function unverifiedContext(uid, email) {
  return testEnv.authenticatedContext(uid, {
    email,
    email_verified: false,
  });
}

function buildCreateWorkspaceBatch(db, { wsId, ownerUid, ownerEmail, name, ts = recentTimestamp() }) {
  const wsRef = db.collection("workspaces").doc(wsId);
  const memberRef = wsRef.collection("members").doc(ownerEmail);
  const userWsRef = db.collection("users").doc(ownerUid).collection("workspaces").doc(wsId);

  const batch = db.batch();
  batch.set(wsRef, {
    ownerUid,
    ownerEmail,
    name,
    createdAt: ts,
    updatedAt: ts,
  });
  batch.set(memberRef, {
    email: ownerEmail,
    uid: ownerUid,
    role: "owner",
    appRole: "OWNER",
    allowedWellIds: ["*"],
    permissions: OWNER_PERMISSIONS,
    addedBy: ownerUid,
    addedAt: ts,
    joinedAt: ts,
  });
  batch.set(userWsRef, {
    workspaceId: wsId,
    name,
    role: "owner",
    ownerUid,
    email: ownerEmail,
    joinedAt: ts,
  });
  return batch;
}

function dataDoc(wsRef, collection, docId) {
  return wsRef.collection("data").doc(collection).collection("items").doc(docId);
}

function waterVoucherMeta({
  uid,
  type = "WATER",
  status = "PENDING",
  amount = 5000,
  discount = 0,
  paidAmount = 0,
  requestedQty = 10,
  pumpedQty = 0,
  deliveredQty = 0,
  receivedQty = 0,
  pricePerUnit = 500,
  creatorRole = "TREASURER",
  approverId = "",
  approverRole = "",
  coApproverId = "",
  coApproverRole = "",
  linkedVoucherId = "",
} = {}) {
  return {
    type,
    status,
    amount,
    discount,
    paidAmount,
    requestedQty,
    pumpedQty,
    deliveredQty,
    receivedQty,
    pricePerUnit,
    createdBy: uid,
    creatorRole,
    beneficiaryId: "B-1",
    approverId,
    approverRole,
    coApproverId,
    coApproverRole,
    linkedVoucherId,
  };
}

function expenseMeta({
  uid = "U-1",
  status = "WAITING_MANAGER",
  amount = 5000,
  paid = 0,
  qty = 0,
  receivedQty = 0,
  managerApproverId = "",
  accountantApproverId = "",
} = {}) {
  return {
    status,
    amount,
    paid,
    qty,
    receivedQty,
    createdBy: uid,
    managerApproverId,
    accountantApproverId,
  };
}

function dataPayload({
  key,
  wellId = "W-001",
  json = `{"id":"${key}"}`,
  uid,
  deviceId = "DEV-1",
  ts = recentTimestamp(),
  ownerUid = "",
  meta = null,
}) {
  const payload = {
    key,
    wellId,
    json,
    updatedAt: ts,
    updatedBy: uid,
    deviceId,
  };
  if (ownerUid) {
    payload.ownerUid = ownerUid;
  }
  if (meta !== null) {
    payload.meta = meta;
  }
  return payload;
}

async function seedWells(db, wsId, wellIds = ["W-001"], uid = ALICE_UID) {
  const wsRef = db.collection("workspaces").doc(wsId);
  for (const w of wellIds) {
    await assertSucceeds(
      dataDoc(wsRef, "wells", w).set(
        dataPayload({ key: w, wellId: w, json: `{"id":"${w}","name":"${w}"}`, uid })
      )
    );
  }
}

function buildAtomicRedeemBatch(
  db,
  {
    wsId = WS_ID,
    wsName,
    ownerUid = ALICE_UID,
    inviteId,
    codeHash,
    uid,
    email,
    role,
    appRole,
    allowedWellIds,
    permissions,
    addedBy = ALICE_UID,
    ts = recentTimestamp(),
  }
) {
  const batch = db.batch();
  batch.update(db.collection("inviteLookups").doc(codeHash), {
    status: "ACCEPTED",
    usedAt: ts,
    acceptedByUid: uid,
    acceptedByEmail: email,
  });
  batch.set(db.collection("workspaces").doc(wsId).collection("members").doc(email), {
    email,
    uid,
    role,
    appRole,
    allowedWellIds,
    permissions,
    addedBy,
    addedAt: ts,
    joinedAt: ts,
    inviteToken: codeHash,
  });
  batch.update(db.collection("workspaces").doc(wsId).collection("invites").doc(inviteId), {
    status: "ACCEPTED",
    acceptedByUid: uid,
  });
  batch.set(db.collection("users").doc(uid).collection("workspaces").doc(wsId), {
    workspaceId: wsId,
    name: wsName,
    role,
    ownerUid,
    email,
    joinedAt: ts,
  });
  return batch;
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

test("1. Unauthenticated users are denied all workspace, member, and data operations", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const batch = buildCreateWorkspaceBatch(unauthDb, {
    wsId: WS_ID,
    ownerUid: ALICE_UID,
    ownerEmail: ALICE_EMAIL,
    name: "منظومة غير مصادق",
  });
  await assertFails(batch.commit());
  await assertFails(unauthDb.collection("workspaces").doc(WS_ID).get());
  await assertFails(unauthDb.collection("workspaces").doc(WS_ID).collection("members").get());
  await assertFails(unauthDb.collection("workspaces").doc(WS_ID).collection("data").doc("vouchers").collection("items").get());
});

test("2. Authenticated user with unverified email is denied creating or joining workspaces", async () => {
  const aliceUnverifiedDb = unverifiedContext(ALICE_UID, ALICE_EMAIL).firestore();
  const batch = buildCreateWorkspaceBatch(aliceUnverifiedDb, {
    wsId: WS_ID,
    ownerUid: ALICE_UID,
    ownerEmail: ALICE_EMAIL,
    name: "منظومة غير مؤكدة",
  });
  await assertFails(batch.commit());
});

test("3. Verified user atomically creates workspace, owner membership, and user workspace link", async () => {
  const aliceDb = verifiedContext(ALICE_UID, ALICE_EMAIL).firestore();
  const batch = buildCreateWorkspaceBatch(aliceDb, {
    wsId: WS_ID,
    ownerUid: ALICE_UID,
    ownerEmail: ALICE_EMAIL,
    name: "منظومة مياه ميزان",
  });
  await assertSucceeds(batch.commit());

  const wsSnap = await assertSucceeds(aliceDb.collection("workspaces").doc(WS_ID).get());
  if (!wsSnap.exists || wsSnap.data().ownerUid !== ALICE_UID) {
    throw new Error("Workspace document missing or ownerUid mismatch");
  }
  const memberSnap = await assertSucceeds(
    aliceDb.collection("workspaces").doc(WS_ID).collection("members").doc(ALICE_EMAIL).get()
  );
  if (!memberSnap.exists || memberSnap.data().role !== "owner" || memberSnap.data().appRole !== "OWNER") {
    throw new Error("Owner membership missing or wrong role/appRole");
  }
  const userWsSnap = await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("workspaces").doc(WS_ID).get()
  );
  if (!userWsSnap.exists || userWsSnap.data().role !== "owner") {
    throw new Error("User workspace index missing or wrong role");
  }
});

test("4. Invalid workspace ID, empty name, extra keys, and future timestamps are rejected", async () => {
  const aliceDb = verifiedContext(ALICE_UID, ALICE_EMAIL).firestore();

  await assertFails(
    buildCreateWorkspaceBatch(aliceDb, {
      wsId: "invalid-ws-id",
      ownerUid: ALICE_UID,
      ownerEmail: ALICE_EMAIL,
      name: "منظومة صالحة",
    }).commit()
  );

  await assertFails(
    buildCreateWorkspaceBatch(aliceDb, {
      wsId: WS_ID,
      ownerUid: ALICE_UID,
      ownerEmail: ALICE_EMAIL,
      name: "",
    }).commit()
  );

  await assertFails(
    buildCreateWorkspaceBatch(aliceDb, {
      wsId: WS_ID,
      ownerUid: ALICE_UID,
      ownerEmail: ALICE_EMAIL,
      name: "منظومة وقت مزيف",
      ts: futureTimestamp(),
    }).commit()
  );

  await assertFails(
    aliceDb.collection("workspaces").doc(WS_ID).set({
      ownerUid: ALICE_UID,
      ownerEmail: ALICE_EMAIL,
      name: "منظومة",
      createdAt: recentTimestamp(),
      updatedAt: recentTimestamp(),
      injectedField: true,
    })
  );
});

test("5. Cannot spoof another owner, forge owner membership, or steal workspace ownership", async () => {
  const aliceDb = verifiedContext(ALICE_UID, ALICE_EMAIL).firestore();
  const bobDb = verifiedContext(BOB_UID, BOB_EMAIL).firestore();

  await assertFails(
    buildCreateWorkspaceBatch(bobDb, {
      wsId: WS_ID,
      ownerUid: ALICE_UID,
      ownerEmail: ALICE_EMAIL,
      name: "منظومة منتحلة",
    }).commit()
  );

  await assertSucceeds(
    buildCreateWorkspaceBatch(aliceDb, {
      wsId: WS_ID,
      ownerUid: ALICE_UID,
      ownerEmail: ALICE_EMAIL,
      name: "منظومة المياه الأصلية",
    }).commit()
  );

  await assertFails(bobDb.collection("workspaces").doc(WS_ID).get());
  await assertFails(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL).set({
      email: BOB_EMAIL,
      uid: BOB_UID,
      role: "owner",
      appRole: "OWNER",
      allowedWellIds: ["*"],
      permissions: OWNER_PERMISSIONS,
      addedBy: BOB_UID,
      addedAt: recentTimestamp(),
      joinedAt: recentTimestamp(),
    })
  );
  await assertFails(
    bobDb.collection("users").doc(BOB_UID).collection("workspaces").doc(WS_ID).set({
      workspaceId: WS_ID,
      name: "تسلل",
      role: "member",
      ownerUid: ALICE_UID,
      email: BOB_EMAIL,
      joinedAt: recentTimestamp(),
    })
  );
});

test("6. Invited member joins cleanly, binds own UID, and cannot escalate role, appRole, or allowedWellIds", async () => {
  const aliceDb = verifiedContext(ALICE_UID, ALICE_EMAIL).firestore();
  const bobDb = verifiedContext(BOB_UID, BOB_EMAIL).firestore();
  const eveDb = verifiedContext(EVE_UID, EVE_EMAIL).firestore();

  await assertSucceeds(
    buildCreateWorkspaceBatch(aliceDb, {
      wsId: WS_ID,
      ownerUid: ALICE_UID,
      ownerEmail: ALICE_EMAIL,
      name: "بئر الخير",
    }).commit()
  );

  await assertSucceeds(
    aliceDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL).set({
      email: BOB_EMAIL,
      role: "member",
      appRole: "TREASURER",
      allowedWellIds: ["W-001"],
      permissions: MEMBER_PERMISSIONS,
      addedBy: ALICE_UID,
      addedAt: recentTimestamp(),
    })
  );

  await assertFails(eveDb.collection("workspaces").doc(WS_ID).get());

  const wsSnap = await assertSucceeds(bobDb.collection("workspaces").doc(WS_ID).get());
  await assertSucceeds(bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL).get());

  // Cannot escalate role, appRole, or expand allowedWellIds while joining
  await assertFails(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL).update({
      uid: BOB_UID,
      role: "admin",
      joinedAt: recentTimestamp(),
    })
  );
  await assertFails(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL).update({
      uid: BOB_UID,
      appRole: "OWNER",
      joinedAt: recentTimestamp(),
    })
  );
  await assertFails(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL).update({
      uid: BOB_UID,
      allowedWellIds: ["*"],
      joinedAt: recentTimestamp(),
    })
  );

  // Valid join: bind uid + joinedAt only
  const joinBatch = bobDb.batch();
  const ts = recentTimestamp();
  joinBatch.update(bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL), {
    uid: BOB_UID,
    joinedAt: ts,
  });
  joinBatch.set(bobDb.collection("users").doc(BOB_UID).collection("workspaces").doc(WS_ID), {
    workspaceId: WS_ID,
    name: wsSnap.data().name,
    role: "member",
    ownerUid: wsSnap.data().ownerUid,
    email: BOB_EMAIL,
    joinedAt: ts,
  });
  await assertSucceeds(joinBatch.commit());

  await assertFails(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(CAROL_EMAIL).set({
      email: CAROL_EMAIL,
      role: "member",
      appRole: "ALL",
      allowedWellIds: ["W-001"],
      permissions: MEMBER_PERMISSIONS,
      addedBy: BOB_UID,
      addedAt: recentTimestamp(),
    })
  );
  await assertFails(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(ALICE_EMAIL).delete()
  );
});

test("7. Owner promotes member to admin; admin cannot elevate self/assign OWNER or out-of-scope wells", async () => {
  const aliceDb = verifiedContext(ALICE_UID, ALICE_EMAIL).firestore();
  const bobDb = verifiedContext(BOB_UID, BOB_EMAIL).firestore();

  await assertSucceeds(
    buildCreateWorkspaceBatch(aliceDb, {
      wsId: WS_ID,
      ownerUid: ALICE_UID,
      ownerEmail: ALICE_EMAIL,
      name: "منظومة الإدارة",
    }).commit()
  );

  await assertSucceeds(
    aliceDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL).set({
      email: BOB_EMAIL,
      role: "member",
      appRole: "TREASURER",
      allowedWellIds: ["W-001"],
      permissions: MEMBER_PERMISSIONS,
      addedBy: ALICE_UID,
      addedAt: recentTimestamp(),
    })
  );
  await assertSucceeds(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL).update({
      uid: BOB_UID,
      joinedAt: recentTimestamp(),
    })
  );

  // Alice promotes Bob to admin MANAGER scoped strictly to W-001
  await assertSucceeds(
    aliceDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL).update({
      role: "admin",
      appRole: "MANAGER",
      allowedWellIds: ["W-001"],
      permissions: ADMIN_PERMISSIONS,
      addedBy: ALICE_UID,
      addedAt: recentTimestamp(),
    })
  );

  // Scoped admin Bob can invite Carol into W-001
  await assertSucceeds(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(CAROL_EMAIL).set({
      email: CAROL_EMAIL,
      role: "member",
      appRole: "TREASURER",
      allowedWellIds: ["W-001"],
      permissions: MEMBER_PERMISSIONS,
      addedBy: BOB_UID,
      addedAt: recentTimestamp(),
    })
  );

  // Scoped admin Bob CANNOT grant W-002, ALL, *, or OWNER appRole, nor alter himself or Alice
  await assertFails(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(DAVE_EMAIL).set({
      email: DAVE_EMAIL,
      role: "member",
      appRole: "TREASURER",
      allowedWellIds: ["W-002"],
      permissions: MEMBER_PERMISSIONS,
      addedBy: BOB_UID,
      addedAt: recentTimestamp(),
    })
  );
  await assertFails(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(DAVE_EMAIL).set({
      email: DAVE_EMAIL,
      role: "member",
      appRole: "ALL",
      allowedWellIds: ["W-001"],
      permissions: MEMBER_PERMISSIONS,
      addedBy: BOB_UID,
      addedAt: recentTimestamp(),
    })
  );
  await assertFails(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(DAVE_EMAIL).set({
      email: DAVE_EMAIL,
      role: "member",
      appRole: "OWNER",
      allowedWellIds: ["W-001"],
      permissions: MEMBER_PERMISSIONS,
      addedBy: BOB_UID,
      addedAt: recentTimestamp(),
    })
  );
  await assertFails(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL).update({
      role: "admin",
      appRole: "MANAGER",
      allowedWellIds: ["*"],
      addedBy: BOB_UID,
      addedAt: recentTimestamp(),
    })
  );
  await assertFails(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(ALICE_EMAIL).delete()
  );
  await assertFails(
    aliceDb.collection("workspaces").doc(WS_ID).collection("members").doc(ALICE_EMAIL).delete()
  );
});

test("8. Financial/audit collections cannot be deleted and cross-workspace access is blocked", async () => {
  const aliceDb = verifiedContext(ALICE_UID, ALICE_EMAIL).firestore();
  const bobDb = verifiedContext(BOB_UID, BOB_EMAIL).firestore();

  await assertSucceeds(
    buildCreateWorkspaceBatch(aliceDb, {
      wsId: WS_ID,
      ownerUid: ALICE_UID,
      ownerEmail: ALICE_EMAIL,
      name: "مساحة أليس",
    }).commit()
  );
  await assertSucceeds(
    buildCreateWorkspaceBatch(bobDb, {
      wsId: WS_OTHER,
      ownerUid: BOB_UID,
      ownerEmail: BOB_EMAIL,
      name: "مساحة بوب",
    }).commit()
  );

  await seedWells(aliceDb, WS_ID, ["W-001"], ALICE_UID);
  const wsRef = aliceDb.collection("workspaces").doc(WS_ID);
  const voucherRef = dataDoc(wsRef, "vouchers", "V-001");
  await assertSucceeds(
    voucherRef.set(dataPayload({ key: "V-001", wellId: "W-001", uid: ALICE_UID, meta: waterVoucherMeta({ uid: ALICE_UID }) }))
  );
  await assertFails(voucherRef.delete());

  const benRef = dataDoc(wsRef, "beneficiaries", "B-001");
  await assertSucceeds(benRef.set(dataPayload({ key: "B-001", wellId: "W-001", uid: ALICE_UID, meta: {} })));
  // Requirement #10: hard deletes blocked on ALL data collections
  await assertFails(benRef.delete());

  await assertFails(
    bobDb.collection("workspaces").doc(WS_ID).collection("data").doc("vouchers").collection("items").doc("V-001").get()
  );
  await assertFails(
    bobDb.collection("workspaces").doc(WS_ID).collection("data").doc("vouchers").collection("items").doc("V-999").set(
      dataPayload({ key: "V-999", wellId: "W-001", uid: BOB_UID, deviceId: "DEV-2", meta: waterVoucherMeta({ uid: BOB_UID }) })
    )
  );
});

test("9. Server-side well isolation blocks W-001 member from direct read, unfiltered list, or write on W-002", async () => {
  const aliceDb = verifiedContext(ALICE_UID, ALICE_EMAIL).firestore();
  const bobDb = verifiedContext(BOB_UID, BOB_EMAIL).firestore();

  await assertSucceeds(
    buildCreateWorkspaceBatch(aliceDb, {
      wsId: WS_ID,
      ownerUid: ALICE_UID,
      ownerEmail: ALICE_EMAIL,
      name: "منظومة الآبار المتعددة",
    }).commit()
  );

  // Add Bob strictly to well W-001
  await assertSucceeds(
    aliceDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL).set({
      email: BOB_EMAIL,
      role: "member",
      appRole: "TREASURER",
      allowedWellIds: ["W-001"],
      permissions: MEMBER_PERMISSIONS,
      addedBy: ALICE_UID,
      addedAt: recentTimestamp(),
    })
  );
  await assertSucceeds(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL).update({
      uid: BOB_UID,
      joinedAt: recentTimestamp(),
    })
  );

  // Owner seeds wells + data in W-001, W-002, and org-wide (*)
  await seedWells(aliceDb, WS_ID, ["W-001", "W-002"], ALICE_UID);
  const aliceWs = aliceDb.collection("workspaces").doc(WS_ID);
  await assertSucceeds(
    dataDoc(aliceWs, "vouchers", "V-W1").set(
      dataPayload({ key: "V-W1", wellId: "W-001", uid: ALICE_UID, meta: waterVoucherMeta({ uid: ALICE_UID }) })
    )
  );
  await assertSucceeds(
    dataDoc(aliceWs, "vouchers", "V-W2").set(
      dataPayload({ key: "V-W2", wellId: "W-002", uid: ALICE_UID, meta: waterVoucherMeta({ uid: ALICE_UID }) })
    )
  );
  await assertSucceeds(dataDoc(aliceWs, "organizations", "ORG-1").set(dataPayload({ key: "ORG-1", wellId: "*", uid: ALICE_UID })));

  const bobWs = bobDb.collection("workspaces").doc(WS_ID);
  const bobVouchersCol = bobWs.collection("data").doc("vouchers").collection("items");

  // Bob CAN read W-001 voucher and query strictly ["W-001"]; querying "*" MUST fail
  await assertSucceeds(bobVouchersCol.doc("V-W1").get());
  await assertSucceeds(bobWs.collection("data").doc("organizations").collection("items").doc("ORG-1").get());
  const scopedQuery = await assertSucceeds(bobVouchersCol.where("wellId", "in", ["W-001"]).get());
  if (scopedQuery.size !== 1 || scopedQuery.docs[0].id !== "V-W1") {
    throw new Error("Scoped query must return only W-001 data");
  }
  await assertFails(bobVouchersCol.where("wellId", "in", ["W-001", "*"]).get());

  // Direct read of W-002 document MUST fail on server
  await assertFails(bobVouchersCol.doc("V-W2").get());

  // Unfiltered collection list query MUST fail on server (rules are not filters)
  await assertFails(bobVouchersCol.get());

  // Direct create / update on W-002 MUST fail on server
  await assertFails(
    bobVouchersCol.doc("V-W2-HACK").set(
      dataPayload({ key: "V-W2-HACK", wellId: "W-002", uid: BOB_UID, meta: waterVoucherMeta({ uid: BOB_UID }) })
    )
  );
  await assertFails(
    bobVouchersCol.doc("V-W2").update(
      dataPayload({ key: "V-W2", wellId: "W-002", uid: BOB_UID, meta: waterVoucherMeta({ uid: BOB_UID }) })
    )
  );
  // Cannot move W-001 voucher into W-002
  await assertFails(
    bobVouchersCol.doc("V-W1").update(
      dataPayload({ key: "V-W1", wellId: "W-002", uid: BOB_UID, meta: waterVoucherMeta({ uid: BOB_UID }) })
    )
  );

  // Legitimate write on W-001 succeeds
  await assertSucceeds(
    bobVouchersCol.doc("V-W1-BOB").set(
      dataPayload({ key: "V-W1-BOB", wellId: "W-001", uid: BOB_UID, meta: waterVoucherMeta({ uid: BOB_UID }) })
    )
  );
});

test("10. Firestore rejects any document containing passwordHash, sessionId, or isDeveloper:true", async () => {
  const aliceDb = verifiedContext(ALICE_UID, ALICE_EMAIL).firestore();
  await assertSucceeds(
    buildCreateWorkspaceBatch(aliceDb, {
      wsId: WS_ID,
      ownerUid: ALICE_UID,
      ownerEmail: ALICE_EMAIL,
      name: "منظومة الأسرار",
    }).commit()
  );
  await seedWells(aliceDb, WS_ID, ["W-001"], ALICE_UID);

  const wsRef = aliceDb.collection("workspaces").doc(WS_ID);

  // Non-empty passwordHash on users -> DENIED
  await assertFails(
    dataDoc(wsRef, "users", "U-1").set(
      dataPayload({
        key: "U-1",
        wellId: "*",
        json: '{"id":"U-1","name":"Ali","passwordHash":"sha256_secret_hash","isDeveloper":false}',
        uid: ALICE_UID,
      })
    )
  );

  // isDeveloper:true -> DENIED (via structured meta and JSON check)
  await assertFails(
    dataDoc(wsRef, "users", "U-DEV").set(
      dataPayload({
        key: "U-DEV",
        wellId: "*",
        json: '{"id":"U-DEV","name":"Dev","passwordHash":"","isDeveloper":true}',
        uid: ALICE_UID,
        meta: { isDeveloper: true },
      })
    )
  );

  // Non-empty passwordHash on beneficiaryRegistrations -> DENIED
  await assertFails(
    dataDoc(wsRef, "beneficiaryRegistrations", "REG-1").set(
      dataPayload({
        key: "REG-1",
        wellId: "W-001",
        json: '{"id":"REG-1","passwordHash":"secret123"}',
        uid: ALICE_UID,
        meta: {},
      })
    )
  );

  // Non-empty sessionId on audit -> DENIED
  await assertFails(
    dataDoc(wsRef, "audit", "A-1").set(
      dataPayload({
        key: "A-1",
        wellId: "W-001",
        json: '{"id":"A-1","action":"LOGIN","sessionId":"SID-SECRET-001"}',
        uid: ALICE_UID,
      })
    )
  );

  // Clean sanitized user & audit documents -> SUCCEEDS
  await assertSucceeds(
    dataDoc(wsRef, "users", "U-1").set(
      dataPayload({
        key: "U-1",
        wellId: "*",
        json: '{"id":"U-1","name":"Ali","passwordHash":"","isDeveloper":false}',
        uid: ALICE_UID,
        meta: { isDeveloper: false },
      })
    )
  );
  await assertSucceeds(
    dataDoc(wsRef, "audit", "A-1").set(
      dataPayload({
        key: "A-1",
        wellId: "W-001",
        json: '{"id":"A-1","action":"LOGIN","sessionId":""}',
        uid: ALICE_UID,
      })
    )
  );
});

test("11. Server-side operational RBAC enforces strict collection write boundaries per appRole", async () => {
  const aliceDb = verifiedContext(ALICE_UID, ALICE_EMAIL).firestore();
  const bobDb = verifiedContext(BOB_UID, BOB_EMAIL).firestore(); // DISTRIBUTOR
  const carolDb = verifiedContext(CAROL_UID, CAROL_EMAIL).firestore(); // AUDITOR
  const daveDb = verifiedContext(DAVE_UID, DAVE_EMAIL).firestore(); // TREASURER

  await assertSucceeds(
    buildCreateWorkspaceBatch(aliceDb, {
      wsId: WS_ID,
      ownerUid: ALICE_UID,
      ownerEmail: ALICE_EMAIL,
      name: "منظومة الصلاحيات",
    }).commit()
  );

  const inviteAndJoin = async (db, uid, email, appRole) => {
    await assertSucceeds(
      aliceDb.collection("workspaces").doc(WS_ID).collection("members").doc(email).set({
        email,
        role: "member",
        appRole,
        allowedWellIds: ["W-001"],
        permissions: MEMBER_PERMISSIONS,
        addedBy: ALICE_UID,
        addedAt: recentTimestamp(),
      })
    );
    await assertSucceeds(
      db.collection("workspaces").doc(WS_ID).collection("members").doc(email).update({
        uid,
        joinedAt: recentTimestamp(),
      })
    );
  };

  await inviteAndJoin(bobDb, BOB_UID, BOB_EMAIL, "DISTRIBUTOR");
  await inviteAndJoin(carolDb, CAROL_UID, CAROL_EMAIL, "AUDITOR");
  await inviteAndJoin(daveDb, DAVE_UID, DAVE_EMAIL, "TREASURER");

  await seedWells(aliceDb, WS_ID, ["W-001"], ALICE_UID);

  // Distributor Bob: CAN write deliveries, CANNOT write payments/expenses/wells/vouchers
  const bobWs = bobDb.collection("workspaces").doc(WS_ID);
  await assertSucceeds(
    dataDoc(bobWs, "deliveries", "DLV-1").set(
      dataPayload({ key: "DLV-1", uid: BOB_UID, meta: { qty: 10, voucherId: "V-1" } })
    )
  );
  await assertFails(
    dataDoc(bobWs, "payments", "PAY-1").set(
      dataPayload({ key: "PAY-1", uid: BOB_UID, meta: { kind: "COLLECTION", amount: 5000, beforeApproval: false } })
    )
  );
  await assertFails(
    dataDoc(bobWs, "expenses", "EXP-1").set(dataPayload({ key: "EXP-1", uid: BOB_UID, meta: expenseMeta({ uid: BOB_UID }) }))
  );
  await assertFails(dataDoc(bobWs, "wells", "W-001").set(dataPayload({ key: "W-001", uid: BOB_UID })));

  // Auditor Carol: CAN read W-001 deliveries and write auditNotes, CANNOT write vouchers or payments
  const carolWs = carolDb.collection("workspaces").doc(WS_ID);
  await assertSucceeds(dataDoc(carolWs, "deliveries", "DLV-1").get());
  await assertSucceeds(dataDoc(carolWs, "auditNotes", "AN-1").set(dataPayload({ key: "AN-1", uid: CAROL_UID })));
  await assertFails(
    dataDoc(carolWs, "vouchers", "V-1").set(
      dataPayload({ key: "V-1", uid: CAROL_UID, meta: waterVoucherMeta({ uid: CAROL_UID }) })
    )
  );
  await assertFails(
    dataDoc(carolWs, "payments", "PAY-1").set(
      dataPayload({ key: "PAY-1", uid: CAROL_UID, meta: { kind: "COLLECTION", amount: 5000, beforeApproval: false } })
    )
  );

  // Treasurer Dave: CAN write payments & water vouchers, CANNOT write deliveries/pumpingSessions/organizations
  const daveWs = daveDb.collection("workspaces").doc(WS_ID);
  await assertSucceeds(
    dataDoc(daveWs, "vouchers", "V-1").set(
      dataPayload({ key: "V-1", uid: DAVE_UID, meta: waterVoucherMeta({ uid: DAVE_UID }) })
    )
  );
  await assertSucceeds(
    dataDoc(daveWs, "payments", "PAY-1").set(
      dataPayload({ key: "PAY-1", uid: DAVE_UID, meta: { kind: "COLLECTION", amount: 5000, beforeApproval: false } })
    )
  );
  await assertFails(
    dataDoc(daveWs, "deliveries", "DLV-2").set(
      dataPayload({ key: "DLV-2", uid: DAVE_UID, meta: { qty: 10, voucherId: "V-1" } })
    )
  );
  await assertFails(
    dataDoc(daveWs, "pumpingSessions", "PS-1").set(
      dataPayload({ key: "PS-1", uid: DAVE_UID, meta: { status: "RUNNING", qty: 0, meterBeforeNum: 100, meterAfterNum: -1, voucherId: "V-1" } })
    )
  );
  await assertFails(dataDoc(daveWs, "organizations", "ORG-2").set(dataPayload({ key: "ORG-2", wellId: "*", uid: DAVE_UID })));
});

test("12. Sequences collection enforces monotonic +1 increments and well isolation", async () => {
  const aliceDb = verifiedContext(ALICE_UID, ALICE_EMAIL).firestore();
  const bobDb = verifiedContext(BOB_UID, BOB_EMAIL).firestore();

  await assertSucceeds(
    buildCreateWorkspaceBatch(aliceDb, {
      wsId: WS_ID,
      ownerUid: ALICE_UID,
      ownerEmail: ALICE_EMAIL,
      name: "منظومة التسلسل",
    }).commit()
  );
  await seedWells(aliceDb, WS_ID, ["W-001", "W-002"], ALICE_UID);
  await assertSucceeds(
    aliceDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL).set({
      email: BOB_EMAIL,
      role: "member",
      appRole: "TREASURER",
      allowedWellIds: ["W-001"],
      permissions: MEMBER_PERMISSIONS,
      addedBy: ALICE_UID,
      addedAt: recentTimestamp(),
    })
  );
  await assertSucceeds(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL).update({
      uid: BOB_UID,
      joinedAt: recentTimestamp(),
    })
  );

  const seqW1 = bobDb.collection("workspaces").doc(WS_ID).collection("sequences").doc("W-001|WATER");
  // Must start at 1
  await assertFails(seqW1.set({ wellId: "W-001", value: 5, updatedAt: recentTimestamp(), updatedBy: BOB_UID }));
  await assertSucceeds(seqW1.set({ wellId: "W-001", value: 1, updatedAt: recentTimestamp(), updatedBy: BOB_UID }));
  // Only +1 allowed
  await assertFails(seqW1.set({ wellId: "W-001", value: 1, updatedAt: recentTimestamp(), updatedBy: BOB_UID }));
  await assertFails(seqW1.set({ wellId: "W-001", value: 3, updatedAt: recentTimestamp(), updatedBy: BOB_UID }));
  await assertSucceeds(seqW1.set({ wellId: "W-001", value: 2, updatedAt: recentTimestamp(), updatedBy: BOB_UID }));

  // Bob cannot allocate sequence for W-002
  const seqW2 = bobDb.collection("workspaces").doc(WS_ID).collection("sequences").doc("W-002|WATER");
  await assertFails(seqW2.set({ wellId: "W-002", value: 1, updatedAt: recentTimestamp(), updatedBy: BOB_UID }));
});

test("13. Health check read/write succeeds only for verified workspace members on own UID", async () => {
  const aliceDb = verifiedContext(ALICE_UID, ALICE_EMAIL).firestore();
  const eveDb = verifiedContext(EVE_UID, EVE_EMAIL).firestore();

  await assertSucceeds(
    buildCreateWorkspaceBatch(aliceDb, {
      wsId: WS_ID,
      ownerUid: ALICE_UID,
      ownerEmail: ALICE_EMAIL,
      name: "منظومة الفحص",
    }).commit()
  );

  const aliceHealth = aliceDb.collection("workspaces").doc(WS_ID).collection("health").doc(ALICE_UID);
  await assertSucceeds(aliceHealth.set({ uid: ALICE_UID, checkedAt: recentTimestamp(), deviceId: "DEV-A" }));
  await assertSucceeds(aliceHealth.get());

  // Non-member cannot write or read health doc, nor can Alice spoof Bob's UID
  await assertFails(eveDb.collection("workspaces").doc(WS_ID).collection("health").doc(EVE_UID).set({
    uid: EVE_UID, checkedAt: recentTimestamp(), deviceId: "DEV-E"
  }));
  await assertFails(aliceDb.collection("workspaces").doc(WS_ID).collection("health").doc(BOB_UID).set({
    uid: BOB_UID, checkedAt: recentTimestamp(), deviceId: "DEV-A"
  }));
});

test("14. Owner publishes Manager invite (link + lookup) and Manager redeems atomically once", async () => {
  const aliceDb = verifiedContext(ALICE_UID, ALICE_EMAIL).firestore();
  const bobDb = verifiedContext(BOB_UID, BOB_EMAIL).firestore();
  const codeHash = "hash_mgr_code_001";
  const inviteId = "INV-MGR-001";

  await assertSucceeds(
    buildCreateWorkspaceBatch(aliceDb, {
      wsId: WS_ID,
      ownerUid: ALICE_UID,
      ownerEmail: ALICE_EMAIL,
      name: "منظومة الدعوة",
    }).commit()
  );

  await seedWells(aliceDb, WS_ID, ["W-001"], ALICE_UID);
  const pubBatch = aliceDb.batch();
  pubBatch.set(aliceDb.collection("workspaces").doc(WS_ID).collection("invites").doc(inviteId), {
    inviteId,
    codeHash,
    workspaceId: WS_ID,
    orgId: "ORG-1",
    wellId: "W-001",
    type: "MANAGER",
    role: "MANAGER",
    targetName: "بوب المدير",
    status: "PENDING",
    createdBy: "DEV",
    createdByName: "المطوّر",
    createdByUid: ALICE_UID,
    createdAtMs: 1000,
    expiresAtMs: Date.now() + 86_400_000,
    allowedPermissions: ["MANAGE_WELLS", "MANAGE_INVITES"],
  });
  pubBatch.set(aliceDb.collection("inviteLookups").doc(codeHash), {
    inviteId,
    codeHash,
    workspaceId: WS_ID,
    workspaceName: "منظومة الدعوة",
    orgId: "ORG-1",
    orgName: "مؤسسة الأمل",
    wellId: "W-001",
    wellName: "بئر الأمل",
    type: "MANAGER",
    role: "MANAGER",
    cloudRole: "admin",
    allowedWellIds: ["W-001"],
    allowedPermissions: ["MANAGE_WELLS", "MANAGE_INVITES"],
    phoneHashes: ["ph_bob_0500000001"],
    targetName: "بوب المدير",
    createdBy: "DEV",
    createdByName: "المطوّر",
    createdByUid: ALICE_UID,
    createdAtMs: 1000,
    expiresAtMs: Date.now() + 86_400_000,
    status: "PENDING",
    failedAttempts: 0,
  });
  pubBatch.set(aliceDb.collection("inviteLinks").doc(inviteId), {
    inviteId,
    codeHash,
    workspaceId: WS_ID,
    createdByUid: ALICE_UID,
    createdAtMs: 1000,
  });
  await assertSucceeds(pubBatch.commit());

  // Invitee cannot enumerate inviteLookups or inviteLinks collections
  await assertFails(bobDb.collection("inviteLookups").get());
  await assertFails(bobDb.collection("inviteLinks").get());

  // Invitee opens direct link -> resolves codeHash -> fetches lookup
  const linkSnap = await assertSucceeds(bobDb.collection("inviteLinks").doc(inviteId).get());
  if (linkSnap.data().codeHash !== codeHash) throw new Error("codeHash mismatch");
  await assertSucceeds(bobDb.collection("inviteLookups").doc(codeHash).get());

  // Partial redeem without updating workspaces/{wsId}/invites/{inviteId} MUST fail
  const partialBatch = bobDb.batch();
  const ts = recentTimestamp();
  partialBatch.update(bobDb.collection("inviteLookups").doc(codeHash), {
    status: "ACCEPTED",
    usedAt: ts,
    acceptedByUid: BOB_UID,
    acceptedByEmail: BOB_EMAIL,
  });
  partialBatch.set(bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL), {
    email: BOB_EMAIL,
    uid: BOB_UID,
    role: "admin",
    appRole: "MANAGER",
    allowedWellIds: ["W-001"],
    permissions: ADMIN_PERMISSIONS,
    addedBy: ALICE_UID,
    addedAt: ts,
    joinedAt: ts,
    inviteToken: codeHash,
  });
  await assertFails(partialBatch.commit());

  // Full atomic 4-doc transaction SUCCEEDS
  await assertSucceeds(
    buildAtomicRedeemBatch(bobDb, {
      wsName: "منظومة الدعوة",
      inviteId,
      codeHash,
      uid: BOB_UID,
      email: BOB_EMAIL,
      role: "admin",
      appRole: "MANAGER",
      allowedWellIds: ["W-001"],
      permissions: ADMIN_PERMISSIONS,
    }).commit()
  );
});

test("15. Invite replay, role/well escalation on redeem, and 5-attempt lockout are blocked by server rules", async () => {
  const aliceDb = verifiedContext(ALICE_UID, ALICE_EMAIL).firestore();
  const bobDb = verifiedContext(BOB_UID, BOB_EMAIL).firestore();
  const carolDb = verifiedContext(CAROL_UID, CAROL_EMAIL).firestore();
  const codeHash = "hash_staff_sec_001";
  const inviteId = "INV-STF-SEC-001";

  await assertSucceeds(
    buildCreateWorkspaceBatch(aliceDb, {
      wsId: WS_ID,
      ownerUid: ALICE_UID,
      ownerEmail: ALICE_EMAIL,
      name: "منظومة الحماية",
    }).commit()
  );

  await seedWells(aliceDb, WS_ID, ["W-001"], ALICE_UID);
  const pub1 = aliceDb.batch();
  pub1.set(aliceDb.collection("workspaces").doc(WS_ID).collection("invites").doc(inviteId), {
    inviteId,
    codeHash,
    workspaceId: WS_ID,
    orgId: "ORG-1",
    wellId: "W-001",
    type: "STAFF",
    role: "TREASURER",
    targetName: "أمين صندوق",
    status: "PENDING",
    createdBy: "DEV",
    createdByName: "المطوّر",
    createdByUid: ALICE_UID,
    createdAtMs: 1000,
    expiresAtMs: Date.now() + 86_400_000,
    allowedPermissions: [],
  });
  pub1.set(aliceDb.collection("inviteLookups").doc(codeHash), {
    inviteId,
    codeHash,
    workspaceId: WS_ID,
    workspaceName: "منظومة الحماية",
    orgId: "ORG-1",
    orgName: "مؤسسة الأمل",
    wellId: "W-001",
    wellName: "بئر 1",
    type: "STAFF",
    role: "TREASURER",
    cloudRole: "member",
    allowedWellIds: ["W-001"],
    allowedPermissions: [],
    phoneHashes: ["ph_bob"],
    targetName: "أمين صندوق",
    createdBy: "DEV",
    createdByName: "المطوّر",
    createdByUid: ALICE_UID,
    createdAtMs: 1000,
    expiresAtMs: Date.now() + 86_400_000,
    status: "PENDING",
    failedAttempts: 0,
  });
  await assertSucceeds(pub1.commit());

  // Tamper attempt 1: Escalate role to 'admin' / appRole to 'MANAGER' during redeem -> DENIED
  await assertFails(
    buildAtomicRedeemBatch(bobDb, {
      wsName: "منظومة الحماية",
      inviteId,
      codeHash,
      uid: BOB_UID,
      email: BOB_EMAIL,
      role: "admin",
      appRole: "MANAGER",
      allowedWellIds: ["W-001"],
      permissions: ADMIN_PERMISSIONS,
    }).commit()
  );

  // Tamper attempt 2: Expand allowedWellIds to '*' -> DENIED
  await assertFails(
    buildAtomicRedeemBatch(bobDb, {
      wsName: "منظومة الحماية",
      inviteId,
      codeHash,
      uid: BOB_UID,
      email: BOB_EMAIL,
      role: "member",
      appRole: "TREASURER",
      allowedWellIds: ["*"],
      permissions: MEMBER_PERMISSIONS,
    }).commit()
  );

  // Legitimate redeem succeeds once
  await assertSucceeds(
    buildAtomicRedeemBatch(bobDb, {
      wsName: "منظومة الحماية",
      inviteId,
      codeHash,
      uid: BOB_UID,
      email: BOB_EMAIL,
      role: "member",
      appRole: "TREASURER",
      allowedWellIds: ["W-001"],
      permissions: MEMBER_PERMISSIONS,
    }).commit()
  );

  // Replay by Carol -> DENIED
  await assertFails(
    buildAtomicRedeemBatch(carolDb, {
      wsName: "منظومة الحماية",
      inviteId,
      codeHash,
      uid: CAROL_UID,
      email: CAROL_EMAIL,
      role: "member",
      appRole: "TREASURER",
      allowedWellIds: ["W-001"],
      permissions: MEMBER_PERMISSIONS,
    }).commit()
  );

  // Cross-user DoS on inviteLookups.failedAttempts is blocked; lockout is isolated per caller UID
  const lockHash = "hash_lock_test";
  const lockPub = aliceDb.batch();
  lockPub.set(aliceDb.collection("workspaces").doc(WS_ID).collection("invites").doc("INV-LOCK"), {
    inviteId: "INV-LOCK",
    codeHash: lockHash,
    workspaceId: WS_ID,
    orgId: "ORG-1",
    wellId: "W-001",
    type: "STAFF",
    role: "ACCOUNTANT",
    targetName: "محاسب",
    status: "PENDING",
    createdBy: "DEV",
    createdByName: "المطوّر",
    createdByUid: ALICE_UID,
    createdAtMs: 1000,
    expiresAtMs: Date.now() + 86_400_000,
    allowedPermissions: [],
  });
  lockPub.set(aliceDb.collection("inviteLookups").doc(lockHash), {
    inviteId: "INV-LOCK",
    codeHash: lockHash,
    workspaceId: WS_ID,
    workspaceName: "منظومة الحماية",
    orgId: "ORG-1",
    orgName: "مؤسسة الأمل",
    wellId: "W-001",
    wellName: "بئر 1",
    type: "STAFF",
    role: "ACCOUNTANT",
    cloudRole: "member",
    allowedWellIds: ["W-001"],
    allowedPermissions: [],
    phoneHashes: ["ph_dave"],
    targetName: "محاسب",
    createdBy: "DEV",
    createdByName: "المطوّر",
    createdByUid: ALICE_UID,
    createdAtMs: 1000,
    expiresAtMs: Date.now() + 86_400_000,
    status: "PENDING",
    failedAttempts: 0,
  });
  await assertSucceeds(lockPub.commit());

  // External attacker Carol CANNOT tamper with shared failedAttempts to lock the invite globally
  await assertFails(carolDb.collection("inviteLookups").doc(lockHash).update({ failedAttempts: 5 }));

  // Per-UID attempt counter locks out ONLY Carol after 5 wrong tries
  const carolAttemptRef = carolDb.collection("inviteLookups").doc(lockHash).collection("attempts").doc(CAROL_UID);
  for (let i = 1; i <= 5; i++) {
    await assertSucceeds(carolAttemptRef.set({ uid: CAROL_UID, count: i, updatedAt: recentTimestamp() }));
  }
  await assertFails(carolAttemptRef.set({ uid: CAROL_UID, count: 6, updatedAt: recentTimestamp() }));
  await assertFails(carolDb.collection("inviteLookups").doc(lockHash).get());
  await assertFails(
    buildAtomicRedeemBatch(carolDb, {
      wsName: "منظومة الحماية",
      inviteId: "INV-LOCK",
      codeHash: lockHash,
      uid: CAROL_UID,
      email: CAROL_EMAIL,
      role: "member",
      appRole: "ACCOUNTANT",
      allowedWellIds: ["W-001"],
      permissions: MEMBER_PERMISSIONS,
    }).commit()
  );

  // Legitimate invitee Dave is NOT locked out by Carol's failed attempts and redeems cleanly
  const daveDb = verifiedContext(DAVE_UID, DAVE_EMAIL).firestore();
  await assertSucceeds(daveDb.collection("inviteLookups").doc(lockHash).get());
  await assertSucceeds(
    buildAtomicRedeemBatch(daveDb, {
      wsName: "منظومة الحماية",
      inviteId: "INV-LOCK",
      codeHash: lockHash,
      uid: DAVE_UID,
      email: DAVE_EMAIL,
      role: "member",
      appRole: "ACCOUNTANT",
      allowedWellIds: ["W-001"],
      permissions: MEMBER_PERMISSIONS,
    }).commit()
  );
});

test("16. Scoped Manager can invite well staff cleanly, cannot invite MANAGER or other wells, and staff stays isolated", async () => {
  const aliceDb = verifiedContext(ALICE_UID, ALICE_EMAIL).firestore();
  const bobDb = verifiedContext(BOB_UID, BOB_EMAIL).firestore(); // Scoped Manager of W-001
  const carolDb = verifiedContext(CAROL_UID, CAROL_EMAIL).firestore(); // Treasurer of W-001

  await assertSucceeds(
    buildCreateWorkspaceBatch(aliceDb, {
      wsId: WS_ID,
      ownerUid: ALICE_UID,
      ownerEmail: ALICE_EMAIL,
      name: "منظومة المدير",
    }).commit()
  );
  await seedWells(aliceDb, WS_ID, ["W-001", "W-002"], ALICE_UID);

  // Add Bob as admin MANAGER strictly for W-001
  await assertSucceeds(
    aliceDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL).set({
      email: BOB_EMAIL,
      role: "admin",
      appRole: "MANAGER",
      allowedWellIds: ["W-001"],
      permissions: ADMIN_PERMISSIONS,
      addedBy: ALICE_UID,
      addedAt: recentTimestamp(),
    })
  );
  await assertSucceeds(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL).update({
      uid: BOB_UID,
      joinedAt: recentTimestamp(),
    })
  );

  // Bob CANNOT publish a MANAGER invite or a staff invite for W-002
  await assertFails(
    bobDb.collection("inviteLookups").doc("hash_illegal_mgr").set({
      inviteId: "INV-ILL-1",
      codeHash: "hash_illegal_mgr",
      workspaceId: WS_ID,
      workspaceName: "منظومة المدير",
      orgId: "ORG-1",
      orgName: "المؤسسة",
      wellId: "W-001",
      wellName: "بئر 1",
      type: "MANAGER",
      role: "MANAGER",
      cloudRole: "admin",
      allowedWellIds: ["W-001"],
      allowedPermissions: [],
      phoneHashes: ["ph_carol"],
      targetName: "مدير آخر",
      createdBy: BOB_UID,
      createdByName: "بوب",
      createdByUid: BOB_UID,
      createdAtMs: 1000,
      expiresAtMs: Date.now() + 86_400_000,
      status: "PENDING",
      failedAttempts: 0,
    })
  );
  await assertFails(
    bobDb.collection("inviteLookups").doc("hash_illegal_w2").set({
      inviteId: "INV-ILL-2",
      codeHash: "hash_illegal_w2",
      workspaceId: WS_ID,
      workspaceName: "منظومة المدير",
      orgId: "ORG-1",
      orgName: "المؤسسة",
      wellId: "W-002",
      wellName: "بئر 2",
      type: "STAFF",
      role: "TREASURER",
      cloudRole: "member",
      allowedWellIds: ["W-002"],
      allowedPermissions: [],
      phoneHashes: ["ph_carol"],
      targetName: "موظف بئر آخر",
      createdBy: BOB_UID,
      createdByName: "بوب",
      createdByUid: BOB_UID,
      createdAtMs: 1000,
      expiresAtMs: Date.now() + 86_400_000,
      status: "PENDING",
      failedAttempts: 0,
    })
  );

  // Bob CAN publish TREASURER invite strictly for W-001
  const staffHash = "hash_staff_w1";
  const staffInvId = "INV-STF-W1";
  const pubBatch = bobDb.batch();
  pubBatch.set(bobDb.collection("workspaces").doc(WS_ID).collection("invites").doc(staffInvId), {
    inviteId: staffInvId,
    codeHash: staffHash,
    workspaceId: WS_ID,
    orgId: "ORG-1",
    wellId: "W-001",
    type: "STAFF",
    role: "TREASURER",
    targetName: "كارول أمينة الصندوق",
    status: "PENDING",
    createdBy: "U-MGR",
    createdByName: "بوب",
    createdByUid: BOB_UID,
    createdAtMs: 1000,
    expiresAtMs: Date.now() + 86_400_000,
    allowedPermissions: [],
  });
  pubBatch.set(bobDb.collection("inviteLookups").doc(staffHash), {
    inviteId: staffInvId,
    codeHash: staffHash,
    workspaceId: WS_ID,
    workspaceName: "منظومة المدير",
    orgId: "ORG-1",
    orgName: "المؤسسة",
    wellId: "W-001",
    wellName: "بئر 1",
    type: "STAFF",
    role: "TREASURER",
    cloudRole: "member",
    allowedWellIds: ["W-001"],
    allowedPermissions: [],
    phoneHashes: ["ph_carol"],
    targetName: "كارول أمينة الصندوق",
    createdBy: "U-MGR",
    createdByName: "بوب",
    createdByUid: BOB_UID,
    createdAtMs: 1000,
    expiresAtMs: Date.now() + 86_400_000,
    status: "PENDING",
    failedAttempts: 0,
  });
  pubBatch.set(bobDb.collection("inviteLinks").doc(staffInvId), {
    inviteId: staffInvId,
    codeHash: staffHash,
    workspaceId: WS_ID,
    createdByUid: BOB_UID,
    createdAtMs: 1000,
  });
  await assertSucceeds(pubBatch.commit());

  // Carol redeems staff invite atomically and is strictly scoped to W-001
  await assertSucceeds(
    buildAtomicRedeemBatch(carolDb, {
      wsName: "منظومة المدير",
      inviteId: staffInvId,
      codeHash: staffHash,
      uid: CAROL_UID,
      email: CAROL_EMAIL,
      role: "member",
      appRole: "TREASURER",
      allowedWellIds: ["W-001"],
      permissions: MEMBER_PERMISSIONS,
      addedBy: BOB_UID,
    }).commit()
  );

  const aliceWs = aliceDb.collection("workspaces").doc(WS_ID);
  await assertSucceeds(
    dataDoc(aliceWs, "vouchers", "V-W1").set(
      dataPayload({ key: "V-W1", wellId: "W-001", uid: ALICE_UID, meta: waterVoucherMeta({ uid: ALICE_UID }) })
    )
  );
  await assertSucceeds(
    dataDoc(aliceWs, "vouchers", "V-W2").set(
      dataPayload({ key: "V-W2", wellId: "W-002", uid: ALICE_UID, meta: waterVoucherMeta({ uid: ALICE_UID }) })
    )
  );

  const carolWs = carolDb.collection("workspaces").doc(WS_ID);
  await assertSucceeds(dataDoc(carolWs, "vouchers", "V-W1").get());
  await assertFails(dataDoc(carolWs, "vouchers", "V-W2").get());
});

test("17. Admin can cancel a PENDING invite blocking subsequent redemption, and cannot cancel ACCEPTED invites", async () => {
  const aliceDb = verifiedContext(ALICE_UID, ALICE_EMAIL).firestore();
  const bobDb = verifiedContext(BOB_UID, BOB_EMAIL).firestore();
  const cancelHash = "hash_cancel_001";
  const cancelId = "INV-CANCEL-001";

  await assertSucceeds(
    buildCreateWorkspaceBatch(aliceDb, {
      wsId: WS_ID,
      ownerUid: ALICE_UID,
      ownerEmail: ALICE_EMAIL,
      name: "منظومة الإلغاء",
    }).commit()
  );

  await seedWells(aliceDb, WS_ID, ["W-001"], ALICE_UID);
  const pub = aliceDb.batch();
  pub.set(aliceDb.collection("workspaces").doc(WS_ID).collection("invites").doc(cancelId), {
    inviteId: cancelId,
    codeHash: cancelHash,
    workspaceId: WS_ID,
    orgId: "ORG-1",
    wellId: "W-001",
    type: "MANAGER",
    role: "MANAGER",
    targetName: "مدير",
    status: "PENDING",
    createdBy: "DEV",
    createdByName: "المطوّر",
    createdByUid: ALICE_UID,
    createdAtMs: 1000,
    expiresAtMs: Date.now() + 86_400_000,
    allowedPermissions: [],
  });
  pub.set(aliceDb.collection("inviteLookups").doc(cancelHash), {
    inviteId: cancelId,
    codeHash: cancelHash,
    workspaceId: WS_ID,
    workspaceName: "منظومة الإلغاء",
    orgId: "ORG-1",
    orgName: "مؤسسة",
    wellId: "W-001",
    wellName: "بئر 1",
    type: "MANAGER",
    role: "MANAGER",
    cloudRole: "admin",
    allowedWellIds: ["W-001"],
    allowedPermissions: [],
    phoneHashes: ["ph_bob"],
    targetName: "مدير",
    createdBy: "DEV",
    createdByName: "المطوّر",
    createdByUid: ALICE_UID,
    createdAtMs: 1000,
    expiresAtMs: Date.now() + 86_400_000,
    status: "PENDING",
    failedAttempts: 0,
  });
  await assertSucceeds(pub.commit());

  // Admin cancels invite atomically
  const cancelBatch = aliceDb.batch();
  cancelBatch.update(aliceDb.collection("workspaces").doc(WS_ID).collection("invites").doc(cancelId), { status: "CANCELLED" });
  cancelBatch.update(aliceDb.collection("inviteLookups").doc(cancelHash), { status: "CANCELLED" });
  await assertSucceeds(cancelBatch.commit());

  // Bob CANNOT redeem cancelled invite
  await assertFails(
    buildAtomicRedeemBatch(bobDb, {
      wsName: "منظومة الإلغاء",
      inviteId: cancelId,
      codeHash: cancelHash,
      uid: BOB_UID,
      email: BOB_EMAIL,
      role: "admin",
      appRole: "MANAGER",
      allowedWellIds: ["W-001"],
      permissions: ADMIN_PERMISSIONS,
    }).commit()
  );
});

test("18. Non-owner scoped admin CANNOT create, promote, modify, or delete admin/MANAGER/ALL members", async () => {
  const aliceDb = verifiedContext(ALICE_UID, ALICE_EMAIL).firestore();
  const bobDb = verifiedContext(BOB_UID, BOB_EMAIL).firestore(); // Scoped W-001 admin/MANAGER

  await assertSucceeds(
    buildCreateWorkspaceBatch(aliceDb, {
      wsId: WS_ID,
      ownerUid: ALICE_UID,
      ownerEmail: ALICE_EMAIL,
      name: "منظومة الترقيات",
    }).commit()
  );

  // Owner promotes Bob to admin MANAGER of W-001
  await assertSucceeds(
    aliceDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL).set({
      email: BOB_EMAIL,
      role: "admin",
      appRole: "MANAGER",
      allowedWellIds: ["W-001"],
      permissions: ADMIN_PERMISSIONS,
      addedBy: ALICE_UID,
      addedAt: recentTimestamp(),
    })
  );
  await assertSucceeds(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL).update({
      uid: BOB_UID,
      joinedAt: recentTimestamp(),
    })
  );

  // Exploit #1 blocked: Scoped admin Bob CANNOT create a new admin/MANAGER or ALL member directly
  await assertFails(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(CAROL_EMAIL).set({
      email: CAROL_EMAIL,
      role: "admin",
      appRole: "MANAGER",
      allowedWellIds: ["W-001"],
      permissions: ADMIN_PERMISSIONS,
      addedBy: BOB_UID,
      addedAt: recentTimestamp(),
    })
  );
  await assertFails(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(CAROL_EMAIL).set({
      email: CAROL_EMAIL,
      role: "member",
      appRole: "ALL",
      allowedWellIds: ["W-001"],
      permissions: MEMBER_PERMISSIONS,
      addedBy: BOB_UID,
      addedAt: recentTimestamp(),
    })
  );

  // Bob CAN add normal staff Carol (TREASURER on W-001)
  await assertSucceeds(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(CAROL_EMAIL).set({
      email: CAROL_EMAIL,
      role: "member",
      appRole: "TREASURER",
      allowedWellIds: ["W-001"],
      permissions: MEMBER_PERMISSIONS,
      addedBy: BOB_UID,
      addedAt: recentTimestamp(),
    })
  );

  // Bob CANNOT promote Carol to admin/MANAGER/ALL via update
  await assertFails(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(CAROL_EMAIL).update({
      role: "admin",
      appRole: "MANAGER",
      allowedWellIds: ["W-001"],
      permissions: ADMIN_PERMISSIONS,
      addedBy: BOB_UID,
      addedAt: recentTimestamp(),
    })
  );

  // Owner Alice creates another admin Dave (W-002); Bob CANNOT edit or delete Dave
  await assertSucceeds(
    aliceDb.collection("workspaces").doc(WS_ID).collection("members").doc(DAVE_EMAIL).set({
      email: DAVE_EMAIL,
      role: "admin",
      appRole: "MANAGER",
      allowedWellIds: ["W-002"],
      permissions: ADMIN_PERMISSIONS,
      addedBy: ALICE_UID,
      addedAt: recentTimestamp(),
    })
  );
  await assertFails(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(DAVE_EMAIL).delete()
  );
  // Owner Alice CAN promote/delete admin Dave, and Bob CAN delete staff Carol in W-001
  await assertSucceeds(bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(CAROL_EMAIL).delete());
  await assertSucceeds(aliceDb.collection("workspaces").doc(WS_ID).collection("members").doc(DAVE_EMAIL).delete());
});

test("19. Financial & operational deletes blocked while approved cancellation/settlement updates succeed", async () => {
  const aliceDb = verifiedContext(ALICE_UID, ALICE_EMAIL).firestore();
  const bobDb = verifiedContext(BOB_UID, BOB_EMAIL).firestore(); // TREASURER W-001
  const carolDb = verifiedContext(CAROL_UID, CAROL_EMAIL).firestore(); // OPERATOR W-001

  await assertSucceeds(
    buildCreateWorkspaceBatch(aliceDb, {
      wsId: WS_ID,
      ownerUid: ALICE_UID,
      ownerEmail: ALICE_EMAIL,
      name: "منظومة السندات",
    }).commit()
  );
  const addAndJoin = async (db, uid, email, appRole) => {
    await assertSucceeds(
      aliceDb.collection("workspaces").doc(WS_ID).collection("members").doc(email).set({
        email,
        role: "member",
        appRole,
        allowedWellIds: ["W-001"],
        permissions: MEMBER_PERMISSIONS,
        addedBy: ALICE_UID,
        addedAt: recentTimestamp(),
      })
    );
    await assertSucceeds(
      db.collection("workspaces").doc(WS_ID).collection("members").doc(email).update({
        uid,
        joinedAt: recentTimestamp(),
      })
    );
  };
  await addAndJoin(bobDb, BOB_UID, BOB_EMAIL, "TREASURER");
  await addAndJoin(carolDb, CAROL_UID, CAROL_EMAIL, "OPERATOR");
  await seedWells(aliceDb, WS_ID, ["W-001"], ALICE_UID);

  const bobWs = bobDb.collection("workspaces").doc(WS_ID);
  const carolWs = carolDb.collection("workspaces").doc(WS_ID);

  // Create deposit, expense, pending & approved vouchers, and pumpingSession
  await assertSucceeds(dataDoc(bobWs, "deposits", "DEP-1").set(dataPayload({ key: "DEP-1", uid: BOB_UID, meta: { status: "PENDING" } })));
  await assertSucceeds(dataDoc(bobWs, "expenses", "EXP-1").set(dataPayload({ key: "EXP-1", uid: BOB_UID, meta: expenseMeta({ uid: BOB_UID }) })));
  await assertSucceeds(
    dataDoc(bobWs, "vouchers", "V-1").set(
      dataPayload({ key: "V-1", uid: BOB_UID, meta: waterVoucherMeta({ uid: BOB_UID, status: "PENDING" }) })
    )
  );
  await assertSucceeds(
    dataDoc(bobWs, "vouchers", "V-APP").set(
      dataPayload({
        key: "V-APP",
        uid: BOB_UID,
        meta: waterVoucherMeta({ uid: BOB_UID, status: "APPROVED", approverId: BOB_UID, approverRole: "TREASURER" }),
      })
    )
  );
  await assertSucceeds(
    dataDoc(carolWs, "pumpingSessions", "PS-1").set(
      dataPayload({
        key: "PS-1",
        uid: CAROL_UID,
        meta: { status: "RUNNING", qty: 0, meterBeforeNum: 100, meterAfterNum: -1, voucherId: "V-APP" },
      })
    )
  );

  // Exploit #2 & #3 blocked: Deleting financial or operational docs MUST fail
  await assertFails(dataDoc(bobWs, "deposits", "DEP-1").delete());
  await assertFails(dataDoc(bobWs, "expenses", "EXP-1").delete());
  await assertFails(dataDoc(bobWs, "vouchers", "V-1").delete());
  await assertFails(dataDoc(carolWs, "pumpingSessions", "PS-1").delete());

  // Key mutation & direct approved-voucher cancellation MUST fail
  await assertFails(
    dataDoc(bobWs, "vouchers", "V-1").update(
      dataPayload({ key: "V-HIJACK", uid: BOB_UID, meta: waterVoucherMeta({ uid: BOB_UID, status: "PENDING" }) })
    )
  );
  await assertFails(
    dataDoc(bobWs, "vouchers", "V-APP").update(
      dataPayload({
        key: "V-APP",
        uid: BOB_UID,
        meta: waterVoucherMeta({ uid: BOB_UID, status: "CANCELLED", approverId: BOB_UID, approverRole: "TREASURER" }),
      })
    )
  );

  // Pending voucher cancellation & deposit settlement via update SUCCEED
  await assertSucceeds(
    dataDoc(bobWs, "vouchers", "V-1").update(
      dataPayload({ key: "V-1", uid: BOB_UID, meta: waterVoucherMeta({ uid: BOB_UID, status: "CANCELLED" }) })
    )
  );
  await assertSucceeds(
    dataDoc(bobWs, "deposits", "DEP-1").update(
      dataPayload({ key: "DEP-1", uid: BOB_UID, meta: { status: "SETTLED" } })
    )
  );
});

test("20. Sensitive collections (counters, audit, executedTransactions, deviceChangeRequests) enforce role RBAC and immutability", async () => {
  const aliceDb = verifiedContext(ALICE_UID, ALICE_EMAIL).firestore();
  const benDb = verifiedContext(BOB_UID, BOB_EMAIL).firestore(); // BENEFICIARY W-001
  const audDb = verifiedContext(CAROL_UID, CAROL_EMAIL).firestore(); // AUDITOR W-001
  const treDb = verifiedContext(DAVE_UID, DAVE_EMAIL).firestore(); // TREASURER W-001

  await assertSucceeds(
    buildCreateWorkspaceBatch(aliceDb, {
      wsId: WS_ID,
      ownerUid: ALICE_UID,
      ownerEmail: ALICE_EMAIL,
      name: "منظومة التدقيق",
    }).commit()
  );
  const addAndJoin = async (db, uid, email, appRole) => {
    await assertSucceeds(
      aliceDb.collection("workspaces").doc(WS_ID).collection("members").doc(email).set({
        email, role: "member", appRole, allowedWellIds: ["W-001"],
        permissions: MEMBER_PERMISSIONS, addedBy: ALICE_UID, addedAt: recentTimestamp(),
      })
    );
    await assertSucceeds(
      db.collection("workspaces").doc(WS_ID).collection("members").doc(email).update({
        uid, joinedAt: recentTimestamp(),
      })
    );
  };
  await addAndJoin(benDb, BOB_UID, BOB_EMAIL, "BENEFICIARY");
  await addAndJoin(audDb, CAROL_UID, CAROL_EMAIL, "AUDITOR");
  await addAndJoin(treDb, DAVE_UID, DAVE_EMAIL, "TREASURER");
  await seedWells(aliceDb, WS_ID, ["W-001"], ALICE_UID);

  const benWs = benDb.collection("workspaces").doc(WS_ID);
  const audWs = audDb.collection("workspaces").doc(WS_ID);
  const treWs = treDb.collection("workspaces").doc(WS_ID);

  // Exploit #4 & #5 blocked: BENEFICIARY CANNOT write general counters, audit, or executedTransactions
  await assertFails(dataDoc(benWs, "counters", "c1").set(dataPayload({ key: "c1", uid: BOB_UID, meta: { value: 999 } })));
  await assertFails(dataDoc(benWs, "audit", "A-FAKE").set(dataPayload({ key: "A-FAKE", uid: BOB_UID })));
  await assertFails(dataDoc(benWs, "executedTransactions", "voucher:V-1").set(dataPayload({ key: "voucher:V-1", uid: BOB_UID })));
  await assertFails(dataDoc(benWs, "notifications", "N-ALL").set(dataPayload({ key: "N-ALL", wellId: "*", uid: BOB_UID })));

  // BENEFICIARY CAN create waterRequests, waterReq: counter, and deviceChangeRequests (create only) on W-001
  await assertSucceeds(
    dataDoc(benWs, "waterRequests", "WR-1").set(
      dataPayload({
        key: "WR-1",
        uid: BOB_UID,
        ownerUid: BOB_UID,
        meta: { status: "SUBMITTED", approvedVoucherId: "", reviewedBy: "", qty: 5 },
      })
    )
  );
  await assertSucceeds(
    dataDoc(benWs, "counters", "waterReq:W-001|DEV1").set(
      dataPayload({ key: "waterReq:W-001|DEV1", uid: BOB_UID, meta: { value: 1 } })
    )
  );
  await assertSucceeds(
    dataDoc(benWs, "deviceChangeRequests", "DCR-1").set(
      dataPayload({
        key: "DCR-1",
        uid: BOB_UID,
        ownerUid: BOB_UID,
        meta: { status: "PENDING", userId: BOB_UID, reviewedBy: "" },
      })
    )
  );
  // BENEFICIARY CANNOT approve/update deviceChangeRequests (only MANAGER/TREASURER/OWNER can)
  await assertFails(
    dataDoc(benWs, "deviceChangeRequests", "DCR-1").update(
      dataPayload({
        key: "DCR-1",
        uid: BOB_UID,
        ownerUid: BOB_UID,
        meta: { status: "APPROVED", userId: BOB_UID, reviewedBy: BOB_UID },
      })
    )
  );
  await assertSucceeds(
    dataDoc(treWs, "deviceChangeRequests", "DCR-1").update(
      dataPayload({
        key: "DCR-1",
        uid: DAVE_UID,
        ownerUid: BOB_UID,
        meta: { status: "APPROVED", userId: BOB_UID, reviewedBy: DAVE_UID },
      })
    )
  );

  // AUDITOR CANNOT write counters or executedTransactions, CAN create audit & auditNotes, CANNOT update/overwrite existing audit
  await assertFails(dataDoc(audWs, "counters", "c2").set(dataPayload({ key: "c2", uid: CAROL_UID, meta: { value: 1 } })));
  await assertFails(dataDoc(audWs, "executedTransactions", "tx-1").set(dataPayload({ key: "tx-1", uid: CAROL_UID })));
  await assertSucceeds(dataDoc(audWs, "audit", "A-AUD-1").set(dataPayload({ key: "A-AUD-1", uid: CAROL_UID })));
  await assertFails(dataDoc(audWs, "audit", "A-AUD-1").update(dataPayload({ key: "A-AUD-1", uid: CAROL_UID, json: '{"tampered":true}' })));

  // TREASURER CAN create executedTransactions (once only; update/delete blocked)
  await assertSucceeds(dataDoc(treWs, "executedTransactions", "tx-tre-1").set(dataPayload({ key: "tx-tre-1", uid: DAVE_UID })));
  await assertFails(dataDoc(treWs, "executedTransactions", "tx-tre-1").update(dataPayload({ key: "tx-tre-1", uid: DAVE_UID })));
  await assertFails(dataDoc(treWs, "executedTransactions", "tx-tre-1").delete());
});

test("21. Server enforces invite expiration on creation, lookup get, and redemption", async () => {
  const aliceDb = verifiedContext(ALICE_UID, ALICE_EMAIL).firestore();
  const bobDb = verifiedContext(BOB_UID, BOB_EMAIL).firestore();

  await assertSucceeds(
    buildCreateWorkspaceBatch(aliceDb, {
      wsId: WS_ID,
      ownerUid: ALICE_UID,
      ownerEmail: ALICE_EMAIL,
      name: "منظومة الصلاحية",
    }).commit()
  );

  await seedWells(aliceDb, WS_ID, ["W-001"], ALICE_UID);

  // Admin CANNOT publish an already-expired invite
  await assertFails(
    aliceDb.collection("inviteLookups").doc("hash_create_expired").set({
      inviteId: "INV-EXP-CREATE",
      codeHash: "hash_create_expired",
      workspaceId: WS_ID,
      workspaceName: "منظومة الصلاحية",
      orgId: "ORG-1",
      orgName: "مؤسسة",
      wellId: "W-001",
      wellName: "بئر 1",
      type: "STAFF",
      role: "TREASURER",
      cloudRole: "member",
      allowedWellIds: ["W-001"],
      allowedPermissions: [],
      phoneHashes: ["ph_bob"],
      targetName: "بوب",
      createdBy: "DEV",
      createdByName: "المطوّر",
      createdByUid: ALICE_UID,
      createdAtMs: 1000,
      expiresAtMs: Date.now() - 60_000,
      status: "PENDING",
      failedAttempts: 0,
    })
  );

  // Seed a historical expired PENDING invite via admin bypass (simulates invite that expired over time)
  const expHash = "hash_expired_existing";
  const expId = "INV-EXP-EXISTING";
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.doc(`workspaces/${WS_ID}/invites/${expId}`).set({
      inviteId: expId,
      codeHash: expHash,
      workspaceId: WS_ID,
      orgId: "ORG-1",
      wellId: "W-001",
      type: "STAFF",
      role: "TREASURER",
      targetName: "بوب",
      status: "PENDING",
      createdBy: "DEV",
      createdByName: "المطوّر",
      createdByUid: ALICE_UID,
      createdAtMs: 1000,
      expiresAtMs: Date.now() - 60_000,
      allowedPermissions: [],
    });
    await db.doc(`inviteLookups/${expHash}`).set({
      inviteId: expId,
      codeHash: expHash,
      workspaceId: WS_ID,
      workspaceName: "منظومة الصلاحية",
      orgId: "ORG-1",
      orgName: "مؤسسة",
      wellId: "W-001",
      wellName: "بئر 1",
      type: "STAFF",
      role: "TREASURER",
      cloudRole: "member",
      allowedWellIds: ["W-001"],
      allowedPermissions: [],
      phoneHashes: ["ph_bob"],
      targetName: "بوب",
      createdBy: "DEV",
      createdByName: "المطوّر",
      createdByUid: ALICE_UID,
      createdAtMs: 1000,
      expiresAtMs: Date.now() - 60_000,
      status: "PENDING",
      failedAttempts: 0,
    });
    await db.doc(`inviteLinks/${expId}`).set({
      inviteId: expId,
      codeHash: expHash,
      workspaceId: WS_ID,
      createdByUid: ALICE_UID,
      createdAtMs: 1000,
    });
  });

  // Exploit #6 blocked: Outsider CANNOT read or redeem expired invite
  await assertFails(bobDb.collection("inviteLinks").doc(expId).get());
  await assertFails(bobDb.collection("inviteLookups").doc(expHash).get());
  await assertFails(
    buildAtomicRedeemBatch(bobDb, {
      wsName: "منظومة الصلاحية",
      inviteId: expId,
      codeHash: expHash,
      uid: BOB_UID,
      email: BOB_EMAIL,
      role: "member",
      appRole: "TREASURER",
      allowedWellIds: ["W-001"],
      permissions: MEMBER_PERMISSIONS,
    }).commit()
  );
});

test("22. Scoped Manager CANNOT list, read, or cancel out-of-scope well or MANAGER invites", async () => {
  const aliceDb = verifiedContext(ALICE_UID, ALICE_EMAIL).firestore();
  const bobDb = verifiedContext(BOB_UID, BOB_EMAIL).firestore(); // Scoped W-001 MANAGER

  await assertSucceeds(
    buildCreateWorkspaceBatch(aliceDb, {
      wsId: WS_ID,
      ownerUid: ALICE_UID,
      ownerEmail: ALICE_EMAIL,
      name: "منظومة عزل الدعوات",
    }).commit()
  );
  await assertSucceeds(
    aliceDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL).set({
      email: BOB_EMAIL, role: "admin", appRole: "MANAGER", allowedWellIds: ["W-001"],
      permissions: ADMIN_PERMISSIONS, addedBy: ALICE_UID, addedAt: recentTimestamp(),
    })
  );
  await assertSucceeds(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL).update({
      uid: BOB_UID, joinedAt: recentTimestamp(),
    })
  );

  // Owner seeds W-001, W-002 wells + W-001 staff invite, W-002 staff invite, and MANAGER invite (valid well W-001)
  await seedWells(aliceDb, WS_ID, ["W-001", "W-002"], ALICE_UID);
  const seedInvite = (invId, hash, wellId, role) => {
    const b = aliceDb.batch();
    b.set(aliceDb.collection("workspaces").doc(WS_ID).collection("invites").doc(invId), {
      inviteId: invId, codeHash: hash, workspaceId: WS_ID, orgId: "ORG-1",
      wellId, type: role === "MANAGER" ? "MANAGER" : "STAFF", role,
      targetName: invId, status: "PENDING", createdBy: "DEV", createdByName: "المطوّر",
      createdByUid: ALICE_UID, createdAtMs: 1000, expiresAtMs: Date.now() + 86_400_000, allowedPermissions: [],
    });
    b.set(aliceDb.collection("inviteLookups").doc(hash), {
      inviteId: invId, codeHash: hash, workspaceId: WS_ID, workspaceName: "منظومة عزل الدعوات",
      orgId: "ORG-1", orgName: "مؤسسة", wellId, wellName: wellId,
      type: role === "MANAGER" ? "MANAGER" : "STAFF", role,
      cloudRole: role === "MANAGER" ? "admin" : "member",
      allowedWellIds: [wellId], allowedPermissions: [], phoneHashes: ["ph_1"],
      targetName: invId, createdBy: "DEV", createdByName: "المطوّر", createdByUid: ALICE_UID,
      createdAtMs: 1000, expiresAtMs: Date.now() + 86_400_000, status: "PENDING", failedAttempts: 0,
    });
    return b.commit();
  };
  await assertSucceeds(seedInvite("INV-W1", "hash_w1", "W-001", "TREASURER"));
  await assertSucceeds(seedInvite("INV-W2", "hash_w2", "W-002", "TREASURER"));
  await assertSucceeds(seedInvite("INV-MGR", "hash_mgr", "W-001", "MANAGER"));

  // Exploit #8 blocked: Unfiltered list or reading/cancelling W-002 or MANAGER invites MUST fail for scoped Bob
  await assertFails(bobDb.collection("workspaces").doc(WS_ID).collection("invites").get());
  await assertFails(bobDb.collection("workspaces").doc(WS_ID).collection("invites").doc("INV-W2").get());
  await assertFails(bobDb.collection("workspaces").doc(WS_ID).collection("invites").doc("INV-MGR").get());
  await assertFails(bobDb.collection("workspaces").doc(WS_ID).collection("invites").doc("INV-W2").update({ status: "CANCELLED" }));
  await assertFails(bobDb.collection("inviteLookups").doc("hash_w2").update({ status: "CANCELLED" }));
  await assertFails(bobDb.collection("inviteLookups").doc("hash_mgr").update({ status: "CANCELLED" }));

  // Scoped query for W-001 non-MANAGER invites and cancelling W-001 staff invite SUCCEEDS
  const w1Query = await assertSucceeds(
    bobDb.collection("workspaces").doc(WS_ID).collection("invites")
      .where("wellId", "==", "W-001")
      .where("role", "==", "TREASURER")
      .get()
  );
  if (w1Query.size !== 1) throw new Error("Expected 1 scoped W-001 invite");
  await assertSucceeds(bobDb.collection("workspaces").doc(WS_ID).collection("invites").doc("INV-W1").update({ status: "CANCELLED" }));
});

test("23. Legacy members missing appRole never receive ALL, yet still join, pass health, and read safely", async () => {
  const aliceDb = verifiedContext(ALICE_UID, ALICE_EMAIL).firestore();
  const legacyMemberDb = verifiedContext(BOB_UID, BOB_EMAIL).firestore();
  const legacyAdminDb = verifiedContext(CAROL_UID, CAROL_EMAIL).firestore();

  await assertSucceeds(
    buildCreateWorkspaceBatch(aliceDb, {
      wsId: WS_ID,
      ownerUid: ALICE_UID,
      ownerEmail: ALICE_EMAIL,
      name: "منظومة الأعضاء القدامى",
    }).commit()
  );
  await seedWells(aliceDb, WS_ID, ["W-001"], ALICE_UID);

  // Seed legacy member & legacy admin docs missing appRole (pre-migration shape) + sample data
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.doc(`workspaces/${WS_ID}/members/${BOB_EMAIL}`).set({
      email: BOB_EMAIL,
      role: "member",
      permissions: MEMBER_PERMISSIONS,
      addedBy: ALICE_UID,
      addedAt: recentTimestamp(),
    });
    await db.doc(`workspaces/${WS_ID}/members/${CAROL_EMAIL}`).set({
      email: CAROL_EMAIL,
      uid: CAROL_UID,
      role: "admin",
      allowedWellIds: ["W-001"],
      permissions: ADMIN_PERMISSIONS,
      addedBy: ALICE_UID,
      addedAt: recentTimestamp(),
      joinedAt: recentTimestamp(),
    });
    await db.doc(`workspaces/${WS_ID}/data/vouchers/items/V-LEG`).set(
      dataPayload({ key: "V-LEG", wellId: "W-001", uid: ALICE_UID, meta: waterVoucherMeta({ uid: ALICE_UID }) })
    );
  });

  // Legacy member missing appRole CANNOT create new members without appRole, CANNOT write data (gets NONE, never ALL)
  await assertFails(
    aliceDb.collection("workspaces").doc(WS_ID).collection("members").doc(DAVE_EMAIL).set({
      email: DAVE_EMAIL,
      role: "member",
      allowedWellIds: ["W-001"],
      permissions: MEMBER_PERMISSIONS,
      addedBy: ALICE_UID,
      addedAt: recentTimestamp(),
    })
  );
  // Legacy member CAN still bind UID & join workspace and pass health check, but gets NONE (no data read/write until role assigned)
  await assertSucceeds(
    legacyMemberDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL).update({
      uid: BOB_UID,
      joinedAt: recentTimestamp(),
    })
  );
  await assertSucceeds(legacyMemberDb.collection("workspaces").doc(WS_ID).get());
  await assertSucceeds(
    legacyMemberDb.collection("workspaces").doc(WS_ID).collection("health").doc(BOB_UID).set({
      uid: BOB_UID, checkedAt: recentTimestamp(), deviceId: "DEV-LEG",
    })
  );
  await assertFails(dataDoc(legacyMemberDb.collection("workspaces").doc(WS_ID), "vouchers", "V-LEG").get());
  await assertFails(
    dataDoc(legacyMemberDb.collection("workspaces").doc(WS_ID), "payments", "P-LEG").set(
      dataPayload({ key: "P-LEG", wellId: "W-001", uid: BOB_UID, meta: { kind: "COLLECTION", amount: 100, beforeApproval: false } })
    )
  );

  // Legacy admin missing appRole maps safely to MANAGER scoped to W-001 (CAN write expenses on W-001, CANNOT write payments)
  await assertSucceeds(
    dataDoc(legacyAdminDb.collection("workspaces").doc(WS_ID), "expenses", "E-LEG").set(
      dataPayload({ key: "E-LEG", wellId: "W-001", uid: CAROL_UID, meta: expenseMeta({ uid: CAROL_UID }) })
    )
  );
  await assertFails(
    dataDoc(legacyAdminDb.collection("workspaces").doc(WS_ID), "payments", "P-LEG2").set(
      dataPayload({ key: "P-LEG2", wellId: "W-001", uid: CAROL_UID, meta: { kind: "COLLECTION", amount: 100, beforeApproval: false } })
    )
  );
});

test("24. UID mismatch blocks data/health/sequence access even if member doc exists, and ALL/DEVELOPER roles are always rejected", async () => {
  const aliceDb = verifiedContext(ALICE_UID, ALICE_EMAIL).firestore();
  const bobDb = verifiedContext(BOB_UID, BOB_EMAIL).firestore();

  await assertSucceeds(
    buildCreateWorkspaceBatch(aliceDb, {
      wsId: WS_ID,
      ownerUid: ALICE_UID,
      ownerEmail: ALICE_EMAIL,
      name: "منظومة ربط الهوية",
    }).commit()
  );
  await seedWells(aliceDb, WS_ID, ["W-001"], ALICE_UID);

  // Pre-existing unbound member doc (uid missing) OR member doc bound to another UID
  await assertSucceeds(
    aliceDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL).set({
      email: BOB_EMAIL,
      role: "member",
      appRole: "TREASURER",
      allowedWellIds: ["W-001"],
      permissions: MEMBER_PERMISSIONS,
      addedBy: ALICE_UID,
      addedAt: recentTimestamp(),
    })
  );
  // Before binding UID, Bob CANNOT read or write workspace data/health/sequences
  await assertFails(dataDoc(bobDb.collection("workspaces").doc(WS_ID), "wells", "W-001").get());
  await assertFails(
    bobDb.collection("workspaces").doc(WS_ID).collection("health").doc(BOB_UID).set({
      uid: BOB_UID, checkedAt: recentTimestamp(), deviceId: "DEV-B",
    })
  );
  await assertFails(
    bobDb.collection("workspaces").doc(WS_ID).collection("sequences").doc("W-001|WATER").set({
      wellId: "W-001", value: 1, updatedAt: recentTimestamp(), updatedBy: BOB_UID,
    })
  );

  // Seed a spoofed UID mismatch doc via admin bypass
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().doc(`workspaces/${WS_ID}/members/${CAROL_EMAIL}`).set({
      email: CAROL_EMAIL,
      uid: "some_other_uid",
      role: "member",
      appRole: "TREASURER",
      allowedWellIds: ["W-001"],
      permissions: MEMBER_PERMISSIONS,
      addedBy: ALICE_UID,
      addedAt: recentTimestamp(),
    });
  });
  const carolDb = verifiedContext(CAROL_UID, CAROL_EMAIL).firestore();
  await assertFails(dataDoc(carolDb.collection("workspaces").doc(WS_ID), "wells", "W-001").get());
  await assertFails(
    carolDb.collection("workspaces").doc(WS_ID).collection("members").doc(CAROL_EMAIL).update({
      uid: CAROL_UID,
      joinedAt: recentTimestamp(),
    })
  );

  // DEVELOPER and ALL are blocked on both member creation and invite creation
  for (const forbidden of ["DEVELOPER", "ALL"]) {
    await assertFails(
      aliceDb.collection("workspaces").doc(WS_ID).collection("members").doc(DAVE_EMAIL).set({
        email: DAVE_EMAIL,
        role: "member",
        appRole: forbidden,
        allowedWellIds: ["W-001"],
        permissions: MEMBER_PERMISSIONS,
        addedBy: ALICE_UID,
        addedAt: recentTimestamp(),
      })
    );
    await assertFails(
      aliceDb.collection("workspaces").doc(WS_ID).collection("invites").doc(`INV-${forbidden}`).set({
        inviteId: `INV-${forbidden}`,
        codeHash: `hash_${forbidden}`,
        workspaceId: WS_ID,
        orgId: "ORG-1",
        wellId: "W-001",
        type: "STAFF",
        role: forbidden,
        targetName: "مرفوض",
        status: "PENDING",
        createdBy: "DEV",
        createdByName: "أليس",
        createdByUid: ALICE_UID,
        createdAtMs: 1000,
        expiresAtMs: Date.now() + 86_400_000,
        allowedPermissions: [],
      })
    );
  }
});

test("25. Non-existent wellIds and wildcard wellId='*' bypasses are blocked across all data and sequence writes", async () => {
  const aliceDb = verifiedContext(ALICE_UID, ALICE_EMAIL).firestore();
  const treDb = verifiedContext(BOB_UID, BOB_EMAIL).firestore();

  await assertSucceeds(
    buildCreateWorkspaceBatch(aliceDb, {
      wsId: WS_ID,
      ownerUid: ALICE_UID,
      ownerEmail: ALICE_EMAIL,
      name: "منظومة وجود البئر",
    }).commit()
  );
  await seedWells(aliceDb, WS_ID, ["W-001"], ALICE_UID);
  await assertSucceeds(
    aliceDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL).set({
      email: BOB_EMAIL, role: "member", appRole: "TREASURER", allowedWellIds: ["W-001", "W-999"],
      permissions: MEMBER_PERMISSIONS, addedBy: ALICE_UID, addedAt: recentTimestamp(),
    })
  );
  await assertSucceeds(
    treDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL).update({
      uid: BOB_UID, joinedAt: recentTimestamp(),
    })
  );

  const treWs = treDb.collection("workspaces").doc(WS_ID);
  // Even though W-999 is in Bob's list, wells/W-999 does NOT exist -> blocked!
  await assertFails(
    dataDoc(treWs, "vouchers", "V-GHOST").set(
      dataPayload({ key: "V-GHOST", wellId: "W-999", uid: BOB_UID, meta: waterVoucherMeta({ uid: BOB_UID }) })
    )
  );
  // Wildcard wellId='*' on well-scoped records MUST fail
  await assertFails(
    dataDoc(treWs, "vouchers", "V-WILD").set(
      dataPayload({ key: "V-WILD", wellId: "*", uid: BOB_UID, meta: waterVoucherMeta({ uid: BOB_UID }) })
    )
  );
  await assertFails(
    treWs.collection("sequences").doc("W-999|WATER").set({
      wellId: "W-999", value: 1, updatedAt: recentTimestamp(), updatedBy: BOB_UID,
    })
  );
  await assertFails(
    treWs.collection("sequences").doc("*|WATER").set({
      wellId: "*", value: 1, updatedAt: recentTimestamp(), updatedBy: BOB_UID,
    })
  );
});

test("26. Operational workflow RBAC: Treasurer -> Operator (pump) -> Distributor (deliver) and strict Beneficiary isolation", async () => {
  const aliceDb = verifiedContext(ALICE_UID, ALICE_EMAIL).firestore();
  const treDb = verifiedContext(BOB_UID, BOB_EMAIL).firestore(); // TREASURER
  const opDb = verifiedContext(CAROL_UID, CAROL_EMAIL).firestore(); // OPERATOR
  const distDb = verifiedContext(DAVE_UID, DAVE_EMAIL).firestore(); // DISTRIBUTOR
  const benDb = verifiedContext(EVE_UID, EVE_EMAIL).firestore(); // BENEFICIARY

  await assertSucceeds(
    buildCreateWorkspaceBatch(aliceDb, {
      wsId: WS_ID, ownerUid: ALICE_UID, ownerEmail: ALICE_EMAIL, name: "منظومة السندات المتكاملة",
    }).commit()
  );
  await seedWells(aliceDb, WS_ID, ["W-001"], ALICE_UID);

  const joinRole = async (db, uid, email, appRole) => {
    await assertSucceeds(
      aliceDb.collection("workspaces").doc(WS_ID).collection("members").doc(email).set({
        email, role: "member", appRole, allowedWellIds: ["W-001"],
        permissions: MEMBER_PERMISSIONS, addedBy: ALICE_UID, addedAt: recentTimestamp(),
      })
    );
    await assertSucceeds(
      db.collection("workspaces").doc(WS_ID).collection("members").doc(email).update({
        uid, joinedAt: recentTimestamp(),
      })
    );
  };
  await joinRole(treDb, BOB_UID, BOB_EMAIL, "TREASURER");
  await joinRole(opDb, CAROL_UID, CAROL_EMAIL, "OPERATOR");
  await joinRole(distDb, DAVE_UID, DAVE_EMAIL, "DISTRIBUTOR");
  await joinRole(benDb, EVE_UID, EVE_EMAIL, "BENEFICIARY");

  const treWs = treDb.collection("workspaces").doc(WS_ID);
  const opWs = opDb.collection("workspaces").doc(WS_ID);
  const distWs = distDb.collection("workspaces").doc(WS_ID);
  const benWs = benDb.collection("workspaces").doc(WS_ID);

  // 1) Treasurer creates & approves WATER voucher for Beneficiary Eve (ownerUid = EVE_UID)
  await assertSucceeds(
    dataDoc(treWs, "vouchers", "V-FLOW").set(
      dataPayload({
        key: "V-FLOW",
        uid: BOB_UID,
        ownerUid: EVE_UID,
        meta: waterVoucherMeta({ uid: BOB_UID, status: "APPROVED", approverId: BOB_UID, approverRole: "TREASURER" }),
      })
    )
  );
  // Treasurer CANNOT record pumping progress on the voucher
  await assertFails(
    dataDoc(treWs, "vouchers", "V-FLOW").update(
      dataPayload({
        key: "V-FLOW",
        uid: BOB_UID,
        ownerUid: EVE_UID,
        meta: waterVoucherMeta({
          uid: BOB_UID, status: "APPROVED", approverId: BOB_UID, approverRole: "TREASURER", pumpedQty: 5,
        }),
      })
    )
  );

  // 2) Operator records actual pumpedQty (0 -> 6), CANNOT tamper amount/pricePerUnit/deliveredQty
  await assertFails(
    dataDoc(opWs, "vouchers", "V-FLOW").update(
      dataPayload({
        key: "V-FLOW",
        uid: CAROL_UID,
        ownerUid: EVE_UID,
        meta: waterVoucherMeta({
          uid: BOB_UID, status: "APPROVED", approverId: BOB_UID, approverRole: "TREASURER", pumpedQty: 6, amount: 100,
        }),
      })
    )
  );
  await assertSucceeds(
    dataDoc(opWs, "vouchers", "V-FLOW").update(
      dataPayload({
        key: "V-FLOW",
        uid: CAROL_UID,
        ownerUid: EVE_UID,
        meta: waterVoucherMeta({
          uid: BOB_UID, status: "APPROVED", approverId: BOB_UID, approverRole: "TREASURER", pumpedQty: 6,
        }),
      })
    )
  );

  // 3) Distributor delivers <= pumpedQty (4 <= 6), CANNOT deliver > pumpedQty (8 > 6) or alter pumpedQty
  await assertFails(
    dataDoc(distWs, "vouchers", "V-FLOW").update(
      dataPayload({
        key: "V-FLOW",
        uid: DAVE_UID,
        ownerUid: EVE_UID,
        meta: waterVoucherMeta({
          uid: BOB_UID, status: "APPROVED", approverId: BOB_UID, approverRole: "TREASURER", pumpedQty: 6, deliveredQty: 8,
        }),
      })
    )
  );
  await assertSucceeds(
    dataDoc(distWs, "vouchers", "V-FLOW").update(
      dataPayload({
        key: "V-FLOW",
        uid: DAVE_UID,
        ownerUid: EVE_UID,
        meta: waterVoucherMeta({
          uid: BOB_UID, status: "APPROVED", approverId: BOB_UID, approverRole: "TREASURER", pumpedQty: 6, deliveredQty: 4,
        }),
      })
    )
  );

  // 4) Beneficiary Eve reads own voucher & own beneficiary record, CANNOT read others, modify balance, or self-approve waterRequest
  await assertSucceeds(
    dataDoc(treWs, "beneficiaries", "B-EVE").set(
      dataPayload({ key: "B-EVE", uid: BOB_UID, ownerUid: EVE_UID, meta: {} })
    )
  );
  await assertSucceeds(
    dataDoc(treWs, "beneficiaries", "B-OTHER").set(
      dataPayload({ key: "B-OTHER", uid: BOB_UID, ownerUid: "other_uid", meta: {} })
    )
  );
  await assertSucceeds(dataDoc(benWs, "vouchers", "V-FLOW").get());
  await assertSucceeds(dataDoc(benWs, "beneficiaries", "B-EVE").get());
  await assertFails(dataDoc(benWs, "beneficiaries", "B-OTHER").get());
  await assertFails(
    dataDoc(benWs, "beneficiaries", "B-EVE").update(
      dataPayload({ key: "B-EVE", uid: EVE_UID, ownerUid: EVE_UID, json: '{"balance":999999}', meta: {} })
    )
  );
  await assertFails(
    dataDoc(benWs, "waterRequests", "WR-SELF-APP").set(
      dataPayload({
        key: "WR-SELF-APP",
        uid: EVE_UID,
        ownerUid: EVE_UID,
        meta: { status: "APPROVED", approvedVoucherId: "V-FAKE", reviewedBy: EVE_UID, qty: 10 },
      })
    )
  );
});

test("27. Dual independent approval for expenses/purchases, immutable ledgers, and non-decreasing counters", async () => {
  const aliceDb = verifiedContext(ALICE_UID, ALICE_EMAIL).firestore();
  const mgrDb = verifiedContext(BOB_UID, BOB_EMAIL).firestore(); // MANAGER
  const acctDb = verifiedContext(CAROL_UID, CAROL_EMAIL).firestore(); // ACCOUNTANT
  const treDb = verifiedContext(DAVE_UID, DAVE_EMAIL).firestore(); // TREASURER
  const skDb = verifiedContext(EVE_UID, EVE_EMAIL).firestore(); // STOREKEEPER

  await assertSucceeds(
    buildCreateWorkspaceBatch(aliceDb, {
      wsId: WS_ID, ownerUid: ALICE_UID, ownerEmail: ALICE_EMAIL, name: "منظومة الاعتماد المزدوج",
    }).commit()
  );
  await seedWells(aliceDb, WS_ID, ["W-001"], ALICE_UID);

  const joinMember = async (db, uid, email, role, appRole) => {
    await assertSucceeds(
      aliceDb.collection("workspaces").doc(WS_ID).collection("members").doc(email).set({
        email, role, appRole, allowedWellIds: ["W-001"],
        permissions: role === "admin" ? ADMIN_PERMISSIONS : MEMBER_PERMISSIONS,
        addedBy: ALICE_UID, addedAt: recentTimestamp(),
      })
    );
    await assertSucceeds(
      db.collection("workspaces").doc(WS_ID).collection("members").doc(email).update({
        uid, joinedAt: recentTimestamp(),
      })
    );
  };
  await joinMember(mgrDb, BOB_UID, BOB_EMAIL, "admin", "MANAGER");
  await joinMember(acctDb, CAROL_UID, CAROL_EMAIL, "member", "ACCOUNTANT");
  await joinMember(treDb, DAVE_UID, DAVE_EMAIL, "member", "TREASURER");
  await joinMember(skDb, EVE_UID, EVE_EMAIL, "member", "STOREKEEPER");

  const mgrWs = mgrDb.collection("workspaces").doc(WS_ID);
  const acctWs = acctDb.collection("workspaces").doc(WS_ID);
  const treWs = treDb.collection("workspaces").doc(WS_ID);
  const skWs = skDb.collection("workspaces").doc(WS_ID);

  // Treasurer submits Purchase createdBy = DAVE_UID
  await assertSucceeds(
    dataDoc(treWs, "purchases", "PUR-1").set(
      dataPayload({ key: "PUR-1", uid: DAVE_UID, meta: expenseMeta({ uid: DAVE_UID, qty: 10 }) })
    )
  );
  // Accountant CANNOT skip Manager approval, Storekeeper CANNOT receive before dual approval, Treasurer CANNOT disburse early
  await assertFails(
    dataDoc(acctWs, "purchases", "PUR-1").update(
      dataPayload({
        key: "PUR-1",
        uid: CAROL_UID,
        meta: expenseMeta({ uid: DAVE_UID, status: "APPROVED", qty: 10, managerApproverId: CAROL_UID, accountantApproverId: CAROL_UID }),
      })
    )
  );
  await assertFails(
    dataDoc(skWs, "purchases", "PUR-1").update(
      dataPayload({ key: "PUR-1", uid: EVE_UID, meta: expenseMeta({ uid: DAVE_UID, qty: 10, receivedQty: 5 }) })
    )
  );
  await assertFails(
    dataDoc(treWs, "purchases", "PUR-1").update(
      dataPayload({ key: "PUR-1", uid: DAVE_UID, meta: expenseMeta({ uid: DAVE_UID, status: "EXECUTED", qty: 10, paid: 5000 }) })
    )
  );

  // Step 1: Manager signs -> WAITING_ACCOUNTANT
  await assertSucceeds(
    dataDoc(mgrWs, "purchases", "PUR-1").update(
      dataPayload({
        key: "PUR-1",
        uid: BOB_UID,
        meta: expenseMeta({ uid: DAVE_UID, status: "WAITING_ACCOUNTANT", qty: 10, managerApproverId: BOB_UID }),
      })
    )
  );
  // Same manager CANNOT also sign as Accountant
  await assertFails(
    dataDoc(mgrWs, "purchases", "PUR-1").update(
      dataPayload({
        key: "PUR-1",
        uid: BOB_UID,
        meta: expenseMeta({ uid: DAVE_UID, status: "APPROVED", qty: 10, managerApproverId: BOB_UID, accountantApproverId: BOB_UID }),
      })
    )
  );

  // Step 2: Accountant co-approves -> APPROVED (cannot modify amount!)
  await assertFails(
    dataDoc(acctWs, "purchases", "PUR-1").update(
      dataPayload({
        key: "PUR-1",
        uid: CAROL_UID,
        meta: expenseMeta({ uid: DAVE_UID, status: "APPROVED", amount: 9000, qty: 10, managerApproverId: BOB_UID, accountantApproverId: CAROL_UID }),
      })
    )
  );
  await assertSucceeds(
    dataDoc(acctWs, "purchases", "PUR-1").update(
      dataPayload({
        key: "PUR-1",
        uid: CAROL_UID,
        meta: expenseMeta({ uid: DAVE_UID, status: "APPROVED", qty: 10, managerApproverId: BOB_UID, accountantApproverId: CAROL_UID }),
      })
    )
  );

  // Step 3: Now Storekeeper can receive, Treasurer can execute, and immutable ledger updates fail
  await assertSucceeds(
    dataDoc(skWs, "purchases", "PUR-1").update(
      dataPayload({
        key: "PUR-1",
        uid: EVE_UID,
        meta: expenseMeta({ uid: DAVE_UID, status: "APPROVED", qty: 10, receivedQty: 10, managerApproverId: BOB_UID, accountantApproverId: CAROL_UID }),
      })
    )
  );
  await assertSucceeds(
    dataDoc(treWs, "purchases", "PUR-1").update(
      dataPayload({
        key: "PUR-1",
        uid: DAVE_UID,
        meta: expenseMeta({ uid: DAVE_UID, status: "EXECUTED", paid: 5000, qty: 10, receivedQty: 10, managerApproverId: BOB_UID, accountantApproverId: CAROL_UID }),
      })
    )
  );

  // Payment beforeApproval:true blocked; updating existing payment/meterReading/accountingEntry blocked
  await assertFails(
    dataDoc(treWs, "payments", "PAY-EARLY").set(
      dataPayload({ key: "PAY-EARLY", uid: DAVE_UID, meta: { kind: "COLLECTION", amount: 500, beforeApproval: true } })
    )
  );
  await assertSucceeds(
    dataDoc(treWs, "payments", "PAY-OK").set(
      dataPayload({ key: "PAY-OK", uid: DAVE_UID, meta: { kind: "EXPENSE", amount: 5000, beforeApproval: false } })
    )
  );
  await assertFails(
    dataDoc(treWs, "payments", "PAY-OK").update(
      dataPayload({ key: "PAY-OK", uid: DAVE_UID, meta: { kind: "EXPENSE", amount: 9000, beforeApproval: false } })
    )
  );
  // Decreasing meter reading rejected
  await assertFails(
    dataDoc(treWs, "meterReadings", "MR-DEC").set(
      dataPayload({ key: "MR-DEC", uid: DAVE_UID, meta: { beforeNum: 200, afterNum: 150 } })
    )
  );
});

test("28. Treasurer payment/increase steps, overpayment blocking, dual-approved disbursements, and monotonic pumping meters", async () => {
  const aliceDb = verifiedContext(ALICE_UID, ALICE_EMAIL).firestore();
  const mgrDb = verifiedContext(BOB_UID, BOB_EMAIL).firestore(); // MANAGER
  const acctDb = verifiedContext(CAROL_UID, CAROL_EMAIL).firestore(); // ACCOUNTANT
  const treDb = verifiedContext(DAVE_UID, DAVE_EMAIL).firestore(); // TREASURER
  const opDb = verifiedContext(EVE_UID, EVE_EMAIL).firestore(); // OPERATOR

  await assertSucceeds(
    buildCreateWorkspaceBatch(aliceDb, {
      wsId: WS_ID, ownerUid: ALICE_UID, ownerEmail: ALICE_EMAIL, name: "منظومة المدفوعات والموافقات",
    }).commit()
  );
  await seedWells(aliceDb, WS_ID, ["W-001"], ALICE_UID);

  const joinMember = async (db, uid, email, role, appRole) => {
    await assertSucceeds(
      aliceDb.collection("workspaces").doc(WS_ID).collection("members").doc(email).set({
        email, role, appRole, allowedWellIds: ["W-001"],
        permissions: role === "admin" ? ADMIN_PERMISSIONS : MEMBER_PERMISSIONS,
        addedBy: ALICE_UID, addedAt: recentTimestamp(),
      })
    );
    await assertSucceeds(
      db.collection("workspaces").doc(WS_ID).collection("members").doc(email).update({
        uid, joinedAt: recentTimestamp(),
      })
    );
  };
  await joinMember(mgrDb, BOB_UID, BOB_EMAIL, "admin", "MANAGER");
  await joinMember(acctDb, CAROL_UID, CAROL_EMAIL, "member", "ACCOUNTANT");
  await joinMember(treDb, DAVE_UID, DAVE_EMAIL, "member", "TREASURER");
  await joinMember(opDb, EVE_UID, EVE_EMAIL, "member", "OPERATOR");

  const mgrWs = mgrDb.collection("workspaces").doc(WS_ID);
  const acctWs = acctDb.collection("workspaces").doc(WS_ID);
  const treWs = treDb.collection("workspaces").doc(WS_ID);
  const opWs = opDb.collection("workspaces").doc(WS_ID);

  // 1) Approved WATER voucher: Treasurer can record remaining payment <= net (5000) and increase qty (10 -> 15) keeping pricePerUnit (500)
  await assertSucceeds(
    dataDoc(treWs, "vouchers", "V-PAY").set(
      dataPayload({
        key: "V-PAY", uid: DAVE_UID,
        meta: waterVoucherMeta({ uid: DAVE_UID, status: "APPROVED", approverId: DAVE_UID, approverRole: "TREASURER" }),
      })
    )
  );
  await assertFails(
    dataDoc(treWs, "vouchers", "V-PAY").update(
      dataPayload({
        key: "V-PAY", uid: DAVE_UID,
        meta: waterVoucherMeta({
          uid: DAVE_UID, status: "APPROVED", approverId: DAVE_UID, approverRole: "TREASURER", paidAmount: 6000,
        }),
      })
    )
  );
  await assertSucceeds(
    dataDoc(treWs, "vouchers", "V-PAY").update(
      dataPayload({
        key: "V-PAY", uid: DAVE_UID,
        meta: waterVoucherMeta({
          uid: DAVE_UID, status: "APPROVED", approverId: DAVE_UID, approverRole: "TREASURER", paidAmount: 5000,
        }),
      })
    )
  );

  await assertSucceeds(
    dataDoc(treWs, "vouchers", "V-INC").set(
      dataPayload({
        key: "V-INC", uid: DAVE_UID,
        meta: waterVoucherMeta({ uid: DAVE_UID, status: "APPROVED", approverId: DAVE_UID, approverRole: "TREASURER" }),
      })
    )
  );
  // Cannot alter pricePerUnit during increase
  await assertFails(
    dataDoc(treWs, "vouchers", "V-INC").update(
      dataPayload({
        key: "V-INC", uid: DAVE_UID,
        meta: waterVoucherMeta({
          uid: DAVE_UID, status: "APPROVED", approverId: DAVE_UID, approverRole: "TREASURER",
          requestedQty: 15, amount: 3000, pricePerUnit: 200,
        }),
      })
    )
  );
  await assertSucceeds(
    dataDoc(treWs, "vouchers", "V-INC").update(
      dataPayload({
        key: "V-INC", uid: DAVE_UID,
        meta: waterVoucherMeta({
          uid: DAVE_UID, status: "APPROVED", approverId: DAVE_UID, approverRole: "TREASURER",
          requestedQty: 15, amount: 7500, pricePerUnit: 500,
        }),
      })
    )
  );

  // 2) DISBURSEMENT dual approval: Manager creates PENDING -> Accountant approves -> Manager co-approves -> Treasurer executes
  const disbBase = (overrides = {}) => ({
    type: "DISBURSEMENT", status: "PENDING", amount: 1000, discount: 0, paidAmount: 0,
    pricePerUnit: 0, requestedQty: 0, pumpedQty: 0, deliveredQty: 0, receivedQty: 0,
    createdBy: BOB_UID, creatorRole: "MANAGER", approverId: "", approverRole: "",
    coApproverId: "", coApproverRole: "", beneficiaryId: "", linkedVoucherId: "",
    ...overrides,
  });
  await assertSucceeds(
    dataDoc(mgrWs, "vouchers", "V-DISB").set(
      dataPayload({ key: "V-DISB", uid: BOB_UID, meta: disbBase() })
    )
  );
  // Creator (Manager) cannot self-approve own disbursement
  await assertFails(
    dataDoc(mgrWs, "vouchers", "V-DISB").update(
      dataPayload({
        key: "V-DISB", uid: BOB_UID,
        meta: disbBase({ status: "APPROVED", approverId: BOB_UID, approverRole: "MANAGER" }),
      })
    )
  );
  // Accountant gives 1st signature -> APPROVED (still cannot be executed before co-approval!)
  await assertSucceeds(
    dataDoc(acctWs, "vouchers", "V-DISB").update(
      dataPayload({
        key: "V-DISB", uid: CAROL_UID,
        meta: disbBase({ status: "APPROVED", approverId: CAROL_UID, approverRole: "ACCOUNTANT" }),
      })
    )
  );
  await assertFails(
    dataDoc(treWs, "vouchers", "V-DISB").update(
      dataPayload({
        key: "V-DISB", uid: DAVE_UID,
        meta: disbBase({ status: "EXECUTED", approverId: CAROL_UID, approverRole: "ACCOUNTANT" }),
      })
    )
  );
  // Manager gives independent 2nd signature (coApprover != approver && != createdBy? Wait: coApprover != creator fails if creator IS Manager, so Alice/Owner or Accountant!=creator!)
  // Wait: Bob == createdBy, so let's verify coApproverId != createdBy blocks Bob, while Owner/Accountant2? Let's test Bob blocked AND Alice (Owner) co-approves -> Treasurer executes!
  await assertFails(
    dataDoc(mgrWs, "vouchers", "V-DISB").update(
      dataPayload({
        key: "V-DISB", uid: BOB_UID,
        meta: disbBase({
          status: "APPROVED", approverId: CAROL_UID, approverRole: "ACCOUNTANT",
          coApproverId: BOB_UID, coApproverRole: "MANAGER",
        }),
      })
    )
  );
  const aliceWs = aliceDb.collection("workspaces").doc(WS_ID);
  await assertSucceeds(
    dataDoc(aliceWs, "vouchers", "V-DISB").update(
      dataPayload({
        key: "V-DISB", uid: ALICE_UID,
        meta: disbBase({
          status: "APPROVED", approverId: CAROL_UID, approverRole: "ACCOUNTANT",
          coApproverId: ALICE_UID, coApproverRole: "OWNER",
        }),
      })
    )
  );
  await assertSucceeds(
    dataDoc(treWs, "vouchers", "V-DISB").update(
      dataPayload({
        key: "V-DISB", uid: DAVE_UID,
        meta: disbBase({
          status: "EXECUTED", approverId: CAROL_UID, approverRole: "ACCOUNTANT",
          coApproverId: ALICE_UID, coApproverRole: "OWNER",
        }),
      })
    )
  );

  // 3) Pumping session meters must never decrease
  await assertSucceeds(
    dataDoc(opWs, "pumpingSessions", "PS-MONO").set(
      dataPayload({
        key: "PS-MONO", uid: EVE_UID,
        meta: { status: "RUNNING", qty: 0, meterBeforeNum: 100, meterAfterNum: -1, voucherId: "V-PAY" },
      })
    )
  );
  await assertFails(
    dataDoc(opWs, "pumpingSessions", "PS-MONO").update(
      dataPayload({
        key: "PS-MONO", uid: EVE_UID,
        meta: { status: "COMPLETED", qty: 5, meterBeforeNum: 100, meterAfterNum: 90, voucherId: "V-PAY" },
      })
    )
  );
  await assertSucceeds(
    dataDoc(opWs, "pumpingSessions", "PS-MONO").update(
      dataPayload({
        key: "PS-MONO", uid: EVE_UID,
        meta: { status: "COMPLETED", qty: 10, meterBeforeNum: 100, meterAfterNum: 110, voucherId: "V-PAY" },
      })
    )
  );
});

test("29. OWNER can sync workspace-level org/audit/notifications while staff remain strictly isolated from wellId='*'", async () => {
  const aliceDb = verifiedContext(ALICE_UID, ALICE_EMAIL).firestore();
  const bobDb = verifiedContext(BOB_UID, BOB_EMAIL).firestore();
  await assertSucceeds(
    buildCreateWorkspaceBatch(aliceDb, {
      wsId: WS_ID,
      ownerUid: ALICE_UID,
      ownerEmail: ALICE_EMAIL,
      name: "الجمعيه",
    }).commit()
  );
  const aliceWs = aliceDb.collection("workspaces").doc(WS_ID);
  await seedWells(aliceDb, WS_ID, ["W-001"], ALICE_UID);

  // OWNER creates org and workspace-level audit/notification with wellId='*'
  await assertSucceeds(
    dataDoc(aliceWs, "organizations", "ORG-1").set(
      dataPayload({ key: "ORG-1", wellId: "*", uid: ALICE_UID })
    )
  );
  await assertSucceeds(
    dataDoc(aliceWs, "audit", "A-ORG-1").set(
      dataPayload({ key: "A-ORG-1", wellId: "*", uid: ALICE_UID })
    )
  );
  await assertSucceeds(
    dataDoc(aliceWs, "notifications", "N-ORG-1").set(
      dataPayload({ key: "N-ORG-1", wellId: "*", uid: ALICE_UID })
    )
  );
  // Even OWNER cannot use wellId='*' on well-scoped collections like wells or vouchers
  await assertFails(
    dataDoc(aliceWs, "wells", "W-BAD").set(
      dataPayload({ key: "W-BAD", wellId: "*", uid: ALICE_UID })
    )
  );
  await assertFails(
    dataDoc(aliceWs, "vouchers", "V-BAD").set(
      dataPayload({ key: "V-BAD", wellId: "*", uid: ALICE_UID, meta: waterVoucherMeta({ uid: ALICE_UID }) })
    )
  );

  // Add Bob as MANAGER scoped strictly to W-001
  const now = recentTimestamp();
  await assertSucceeds(
    aliceWs.collection("members").doc(BOB_EMAIL).set({
      email: BOB_EMAIL,
      role: "admin",
      appRole: "MANAGER",
      allowedWellIds: ["W-001"],
      permissions: ADMIN_PERMISSIONS,
      addedBy: ALICE_UID,
      addedAt: now,
    })
  );
  await assertSucceeds(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL).update({
      uid: BOB_UID,
      joinedAt: now,
    })
  );
  const bobWs = bobDb.collection("workspaces").doc(WS_ID);

  // Bob (MANAGER) CANNOT write audit or notifications with wellId='*'
  await assertFails(
    dataDoc(bobWs, "audit", "A-BOB-STAR").set(
      dataPayload({ key: "A-BOB-STAR", wellId: "*", uid: BOB_UID })
    )
  );
  await assertFails(
    dataDoc(bobWs, "notifications", "N-BOB-STAR").set(
      dataPayload({ key: "N-BOB-STAR", wellId: "*", uid: BOB_UID })
    )
  );
  // Bob CAN write audit scoped to his assigned well W-001
  await assertSucceeds(
    dataDoc(bobWs, "audit", "A-BOB-W1").set(
      dataPayload({ key: "A-BOB-W1", wellId: "W-001", uid: BOB_UID })
    )
  );
});

test("30. Read RBAC is separated by role and beneficiaries can read only their own records", async () => {
  const ownerDb = verifiedContext(ALICE_UID, ALICE_EMAIL).firestore();
  await assertSucceeds(
    buildCreateWorkspaceBatch(ownerDb, {
      wsId: WS_ID, ownerUid: ALICE_UID, ownerEmail: ALICE_EMAIL, name: "اختبار عزل قراءة الأدوار",
    }).commit()
  );
  await seedWells(ownerDb, WS_ID, ["W-001"], ALICE_UID);

  const roles = [
    { uid: BOB_UID, email: BOB_EMAIL, role: "admin", appRole: "MANAGER" },
    { uid: CAROL_UID, email: CAROL_EMAIL, role: "member", appRole: "ACCOUNTANT" },
    { uid: DAVE_UID, email: DAVE_EMAIL, role: "member", appRole: "TREASURER" },
    { uid: EVE_UID, email: EVE_EMAIL, role: "member", appRole: "OPERATOR" },
    { uid: "uid_dist_006", email: "dist@water.sys", role: "member", appRole: "DISTRIBUTOR" },
    { uid: "uid_aud_007", email: "aud@water.sys", role: "member", appRole: "AUDITOR" },
    { uid: "uid_store_008", email: "store@water.sys", role: "member", appRole: "STOREKEEPER" },
    { uid: "uid_ben_009", email: "ben@water.sys", role: "member", appRole: "BENEFICIARY" },
  ];

  for (const member of roles) {
    await assertSucceeds(
      ownerDb.collection("workspaces").doc(WS_ID).collection("members").doc(member.email).set({
        email: member.email,
        role: member.role,
        appRole: member.appRole,
        allowedWellIds: ["W-001"],
        permissions: MEMBER_PERMISSIONS,
        addedBy: ALICE_UID,
        addedAt: recentTimestamp(),
      })
    );
    const memberDb = verifiedContext(member.uid, member.email).firestore();
    await assertSucceeds(
      memberDb.collection("workspaces").doc(WS_ID).collection("members").doc(member.email).update({
        uid: member.uid,
        joinedAt: recentTimestamp(),
      })
    );
  }

  // Seed business records without exercising write rules; this test targets read visibility.
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    const ws = db.collection("workspaces").doc(WS_ID);
    await Promise.all([
      dataDoc(ws, "payments", "PAY-RBAC").set(dataPayload({ key: "PAY-RBAC", uid: ALICE_UID })),
      dataDoc(ws, "pumpingSessions", "PUMP-RBAC").set(dataPayload({ key: "PUMP-RBAC", uid: ALICE_UID })),
      dataDoc(ws, "deliveries", "DEL-RBAC").set(dataPayload({ key: "DEL-RBAC", uid: ALICE_UID })),
      dataDoc(ws, "purchases", "PUR-RBAC").set(dataPayload({ key: "PUR-RBAC", uid: ALICE_UID })),
      dataDoc(ws, "vouchers", "V-BEN-OWN").set(dataPayload({
        key: "V-BEN-OWN", uid: ALICE_UID, ownerUid: "uid_ben_009",
      })),
      dataDoc(ws, "vouchers", "V-BEN-OTHER").set(dataPayload({
        key: "V-BEN-OTHER", uid: ALICE_UID, ownerUid: "uid_other_010",
      })),
    ]);
  });

  const manager = verifiedContext(BOB_UID, BOB_EMAIL).firestore();
  const accountant = verifiedContext(CAROL_UID, CAROL_EMAIL).firestore();
  const treasurer = verifiedContext(DAVE_UID, DAVE_EMAIL).firestore();
  const operator = verifiedContext(EVE_UID, EVE_EMAIL).firestore();
  const distributor = verifiedContext("uid_dist_006", "dist@water.sys").firestore();
  const auditor = verifiedContext("uid_aud_007", "aud@water.sys").firestore();
  const storekeeper = verifiedContext("uid_store_008", "store@water.sys").firestore();
  const beneficiary = verifiedContext("uid_ben_009", "ben@water.sys").firestore();

  const doc = (db, collection, id) => dataDoc(db.collection("workspaces").doc(WS_ID), collection, id);

  await assertSucceeds(doc(manager, "payments", "PAY-RBAC").get());
  await assertSucceeds(doc(manager, "pumpingSessions", "PUMP-RBAC").get());

  await assertSucceeds(doc(accountant, "payments", "PAY-RBAC").get());
  await assertFails(doc(accountant, "pumpingSessions", "PUMP-RBAC").get());

  await assertSucceeds(doc(treasurer, "payments", "PAY-RBAC").get());
  await assertFails(doc(treasurer, "pumpingSessions", "PUMP-RBAC").get());

  await assertSucceeds(doc(operator, "pumpingSessions", "PUMP-RBAC").get());
  await assertFails(doc(operator, "payments", "PAY-RBAC").get());

  await assertSucceeds(doc(distributor, "deliveries", "DEL-RBAC").get());
  await assertFails(doc(distributor, "payments", "PAY-RBAC").get());

  await assertSucceeds(doc(storekeeper, "purchases", "PUR-RBAC").get());
  await assertFails(doc(storekeeper, "payments", "PAY-RBAC").get());

  await assertSucceeds(doc(auditor, "payments", "PAY-RBAC").get());
  await assertSucceeds(doc(auditor, "pumpingSessions", "PUMP-RBAC").get());

  await assertSucceeds(doc(beneficiary, "vouchers", "V-BEN-OWN").get());
  await assertFails(doc(beneficiary, "vouchers", "V-BEN-OTHER").get());
});

test("31. Only Treasurer or OWNER can approve or reject trusted-device change requests", async () => {
  const ownerDb = verifiedContext(ALICE_UID, ALICE_EMAIL).firestore();
  const managerDb = verifiedContext(BOB_UID, BOB_EMAIL).firestore();
  const treasurerDb = verifiedContext(CAROL_UID, CAROL_EMAIL).firestore();

  await assertSucceeds(
    buildCreateWorkspaceBatch(ownerDb, {
      wsId: WS_ID, ownerUid: ALICE_UID, ownerEmail: ALICE_EMAIL, name: "اختبار اعتماد تغيير الجهاز",
    }).commit()
  );
  await seedWells(ownerDb, WS_ID, ["W-001"], ALICE_UID);

  for (const member of [
    { uid: BOB_UID, email: BOB_EMAIL, role: "admin", appRole: "MANAGER" },
    { uid: CAROL_UID, email: CAROL_EMAIL, role: "member", appRole: "TREASURER" },
  ]) {
    await assertSucceeds(
      ownerDb.collection("workspaces").doc(WS_ID).collection("members").doc(member.email).set({
        email: member.email, role: member.role, appRole: member.appRole,
        allowedWellIds: ["W-001"], permissions: MEMBER_PERMISSIONS,
        addedBy: ALICE_UID, addedAt: recentTimestamp(),
      })
    );
    await assertSucceeds(
      verifiedContext(member.uid, member.email).firestore()
        .collection("workspaces").doc(WS_ID).collection("members").doc(member.email)
        .update({ uid: member.uid, joinedAt: recentTimestamp() })
    );
  }

  await testEnv.withSecurityRulesDisabled(async (context) => {
    const ws = context.firestore().collection("workspaces").doc(WS_ID);
    await dataDoc(ws, "deviceChangeRequests", "DCR-TREASURER-ONLY").set(
      dataPayload({
        key: "DCR-TREASURER-ONLY",
        uid: ALICE_UID,
        ownerUid: "uid_beneficiary_target",
        meta: { status: "PENDING", userId: "uid_beneficiary_target", reviewedBy: "" },
      })
    );
  });

  const wsDoc = (db) => db.collection("workspaces").doc(WS_ID);
  const updateRequest = (db, uid) => dataDoc(wsDoc(db), "deviceChangeRequests", "DCR-TREASURER-ONLY")
    .update(dataPayload({
      key: "DCR-TREASURER-ONLY",
      uid,
      ownerUid: "uid_beneficiary_target",
      meta: { status: "APPROVED", userId: "uid_beneficiary_target", reviewedBy: uid },
    }));

  await assertFails(updateRequest(managerDb, BOB_UID));
  await assertSucceeds(updateRequest(treasurerDb, CAROL_UID));
});
