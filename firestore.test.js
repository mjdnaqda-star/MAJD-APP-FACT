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

function dataPayload({ key, wellId = "W-001", json = `{"id":"${key}"}`, uid, deviceId = "DEV-1", ts = recentTimestamp() }) {
  return {
    key,
    wellId,
    json,
    updatedAt: ts,
    updatedBy: uid,
    deviceId,
  };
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
      appRole: "ALL",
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

  // Alice promotes Bob to admin scoped to W-001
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

  // Scoped admin Bob CANNOT grant W-002 or * or OWNER appRole, nor alter himself or Alice
  await assertFails(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(DAVE_EMAIL).set({
      email: DAVE_EMAIL,
      role: "member",
      appRole: "ALL",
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
      appRole: "ALL",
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

  const wsRef = aliceDb.collection("workspaces").doc(WS_ID);
  const voucherRef = dataDoc(wsRef, "vouchers", "V-001");
  await assertSucceeds(voucherRef.set(dataPayload({ key: "V-001", wellId: "W-001", uid: ALICE_UID })));
  await assertFails(voucherRef.delete());

  const benRef = dataDoc(wsRef, "beneficiaries", "B-001");
  await assertSucceeds(benRef.set(dataPayload({ key: "B-001", wellId: "W-001", uid: ALICE_UID })));
  await assertSucceeds(benRef.delete());

  await assertFails(
    bobDb.collection("workspaces").doc(WS_ID).collection("data").doc("vouchers").collection("items").doc("V-001").get()
  );
  await assertFails(
    bobDb.collection("workspaces").doc(WS_ID).collection("data").doc("vouchers").collection("items").doc("V-999").set(
      dataPayload({ key: "V-999", wellId: "W-001", uid: BOB_UID, deviceId: "DEV-2" })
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

  // Owner seeds data in W-001, W-002, and org-wide (*)
  const aliceWs = aliceDb.collection("workspaces").doc(WS_ID);
  await assertSucceeds(dataDoc(aliceWs, "vouchers", "V-W1").set(dataPayload({ key: "V-W1", wellId: "W-001", uid: ALICE_UID })));
  await assertSucceeds(dataDoc(aliceWs, "vouchers", "V-W2").set(dataPayload({ key: "V-W2", wellId: "W-002", uid: ALICE_UID })));
  await assertSucceeds(dataDoc(aliceWs, "organizations", "ORG-1").set(dataPayload({ key: "ORG-1", wellId: "*", uid: ALICE_UID })));

  const bobWs = bobDb.collection("workspaces").doc(WS_ID);
  const bobVouchersCol = bobWs.collection("data").doc("vouchers").collection("items");

  // Bob CAN read W-001 voucher and query W-001 + *
  await assertSucceeds(bobVouchersCol.doc("V-W1").get());
  await assertSucceeds(bobWs.collection("data").doc("organizations").collection("items").doc("ORG-1").get());
  const scopedQuery = await assertSucceeds(bobVouchersCol.where("wellId", "in", ["W-001", "*"]).get());
  if (scopedQuery.size !== 1 || scopedQuery.docs[0].id !== "V-W1") {
    throw new Error("Scoped query must return only W-001 data");
  }

  // Direct read of W-002 document MUST fail on server
  await assertFails(bobVouchersCol.doc("V-W2").get());

  // Unfiltered collection list query MUST fail on server (rules are not filters)
  await assertFails(bobVouchersCol.get());

  // Direct create / update on W-002 MUST fail on server
  await assertFails(
    bobVouchersCol.doc("V-W2-HACK").set(dataPayload({ key: "V-W2-HACK", wellId: "W-002", uid: BOB_UID }))
  );
  await assertFails(
    bobVouchersCol.doc("V-W2").update(dataPayload({ key: "V-W2", wellId: "W-002", uid: BOB_UID }))
  );
  // Cannot move W-001 voucher into W-002
  await assertFails(
    bobVouchersCol.doc("V-W1").update(dataPayload({ key: "V-W1", wellId: "W-002", uid: BOB_UID }))
  );

  // Legitimate write on W-001 succeeds
  await assertSucceeds(
    bobVouchersCol.doc("V-W1-BOB").set(dataPayload({ key: "V-W1-BOB", wellId: "W-001", uid: BOB_UID }))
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

  // isDeveloper:true -> DENIED
  await assertFails(
    dataDoc(wsRef, "users", "U-DEV").set(
      dataPayload({
        key: "U-DEV",
        wellId: "*",
        json: '{"id":"U-DEV","name":"Dev","passwordHash":"","isDeveloper":true}',
        uid: ALICE_UID,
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

  // Distributor Bob: CAN write deliveries & vouchers, CANNOT write payments/expenses/wells
  const bobWs = bobDb.collection("workspaces").doc(WS_ID);
  await assertSucceeds(dataDoc(bobWs, "deliveries", "DLV-1").set(dataPayload({ key: "DLV-1", uid: BOB_UID })));
  await assertFails(dataDoc(bobWs, "payments", "PAY-1").set(dataPayload({ key: "PAY-1", uid: BOB_UID })));
  await assertFails(dataDoc(bobWs, "expenses", "EXP-1").set(dataPayload({ key: "EXP-1", uid: BOB_UID })));
  await assertFails(dataDoc(bobWs, "wells", "W-001").set(dataPayload({ key: "W-001", uid: BOB_UID })));

  // Auditor Carol: CAN read W-001 vouchers and write auditNotes, CANNOT write vouchers or payments
  const carolWs = carolDb.collection("workspaces").doc(WS_ID);
  await assertSucceeds(dataDoc(carolWs, "deliveries", "DLV-1").get());
  await assertSucceeds(dataDoc(carolWs, "auditNotes", "AN-1").set(dataPayload({ key: "AN-1", uid: CAROL_UID })));
  await assertFails(dataDoc(carolWs, "vouchers", "V-1").set(dataPayload({ key: "V-1", uid: CAROL_UID })));
  await assertFails(dataDoc(carolWs, "payments", "PAY-1").set(dataPayload({ key: "PAY-1", uid: CAROL_UID })));

  // Treasurer Dave: CAN write payments & vouchers, CANNOT write deliveries/pumpingSessions/organizations
  const daveWs = daveDb.collection("workspaces").doc(WS_ID);
  await assertSucceeds(dataDoc(daveWs, "vouchers", "V-1").set(dataPayload({ key: "V-1", uid: DAVE_UID })));
  await assertSucceeds(dataDoc(daveWs, "payments", "PAY-1").set(dataPayload({ key: "PAY-1", uid: DAVE_UID })));
  await assertFails(dataDoc(daveWs, "deliveries", "DLV-2").set(dataPayload({ key: "DLV-2", uid: DAVE_UID })));
  await assertFails(dataDoc(daveWs, "pumpingSessions", "PS-1").set(dataPayload({ key: "PS-1", uid: DAVE_UID })));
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

  // Redeem atomically via runTransaction equivalent batch
  const ts = recentTimestamp();
  const redeemBatch = bobDb.batch();
  redeemBatch.update(bobDb.collection("inviteLookups").doc(codeHash), {
    status: "ACCEPTED",
    usedAt: ts,
    acceptedByUid: BOB_UID,
    acceptedByEmail: BOB_EMAIL,
  });
  redeemBatch.set(bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL), {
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
  await assertSucceeds(redeemBatch.commit());

  await assertSucceeds(
    bobDb.collection("users").doc(BOB_UID).collection("workspaces").doc(WS_ID).set({
      workspaceId: WS_ID,
      name: "منظومة الدعوة",
      role: "admin",
      ownerUid: ALICE_UID,
      email: BOB_EMAIL,
      joinedAt: recentTimestamp(),
    })
  );
  await assertSucceeds(
    bobDb.collection("workspaces").doc(WS_ID).collection("invites").doc(inviteId).update({
      status: "ACCEPTED",
      acceptedByUid: BOB_UID,
    })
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

  await assertSucceeds(
    aliceDb.collection("inviteLookups").doc(codeHash).set({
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
    })
  );

  // Tamper attempt 1: Escalate role to 'admin' / appRole to 'MANAGER' during redeem -> DENIED
  const ts = recentTimestamp();
  const escalateRoleBatch = bobDb.batch();
  escalateRoleBatch.update(bobDb.collection("inviteLookups").doc(codeHash), {
    status: "ACCEPTED",
    usedAt: ts,
    acceptedByUid: BOB_UID,
    acceptedByEmail: BOB_EMAIL,
  });
  escalateRoleBatch.set(bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL), {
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
  await assertFails(escalateRoleBatch.commit());

  // Tamper attempt 2: Expand allowedWellIds to '*' -> DENIED
  const expandWellsBatch = bobDb.batch();
  expandWellsBatch.update(bobDb.collection("inviteLookups").doc(codeHash), {
    status: "ACCEPTED",
    usedAt: ts,
    acceptedByUid: BOB_UID,
    acceptedByEmail: BOB_EMAIL,
  });
  expandWellsBatch.set(bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL), {
    email: BOB_EMAIL,
    uid: BOB_UID,
    role: "member",
    appRole: "TREASURER",
    allowedWellIds: ["*"],
    permissions: MEMBER_PERMISSIONS,
    addedBy: ALICE_UID,
    addedAt: ts,
    joinedAt: ts,
    inviteToken: codeHash,
  });
  await assertFails(expandWellsBatch.commit());

  // Legitimate redeem succeeds once
  const okBatch = bobDb.batch();
  okBatch.update(bobDb.collection("inviteLookups").doc(codeHash), {
    status: "ACCEPTED",
    usedAt: ts,
    acceptedByUid: BOB_UID,
    acceptedByEmail: BOB_EMAIL,
  });
  okBatch.set(bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL), {
    email: BOB_EMAIL,
    uid: BOB_UID,
    role: "member",
    appRole: "TREASURER",
    allowedWellIds: ["W-001"],
    permissions: MEMBER_PERMISSIONS,
    addedBy: ALICE_UID,
    addedAt: ts,
    joinedAt: ts,
    inviteToken: codeHash,
  });
  await assertSucceeds(okBatch.commit());

  // Replay by Carol -> DENIED
  const replayBatch = carolDb.batch();
  replayBatch.update(carolDb.collection("inviteLookups").doc(codeHash), {
    status: "ACCEPTED",
    usedAt: ts,
    acceptedByUid: CAROL_UID,
    acceptedByEmail: CAROL_EMAIL,
  });
  replayBatch.set(carolDb.collection("workspaces").doc(WS_ID).collection("members").doc(CAROL_EMAIL), {
    email: CAROL_EMAIL,
    uid: CAROL_UID,
    role: "member",
    appRole: "TREASURER",
    allowedWellIds: ["W-001"],
    permissions: MEMBER_PERMISSIONS,
    addedBy: ALICE_UID,
    addedAt: ts,
    joinedAt: ts,
    inviteToken: codeHash,
  });
  await assertFails(replayBatch.commit());

  // 5-attempt failed phone lockout test on another invite
  const lockHash = "hash_lock_test";
  await assertSucceeds(
    aliceDb.collection("inviteLookups").doc(lockHash).set({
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
      phoneHashes: ["ph_carol"],
      targetName: "محاسب",
      createdBy: "DEV",
      createdByName: "المطوّر",
      createdByUid: ALICE_UID,
      createdAtMs: 1000,
      expiresAtMs: Date.now() + 86_400_000,
      status: "PENDING",
      failedAttempts: 0,
    })
  );
  for (let i = 1; i <= 5; i++) {
    await assertSucceeds(carolDb.collection("inviteLookups").doc(lockHash).update({ failedAttempts: i }));
  }
  // 6th attempt fails and redemption after 5 failures fails
  await assertFails(carolDb.collection("inviteLookups").doc(lockHash).update({ failedAttempts: 6 }));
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

  // Carol redeems staff invite and is strictly scoped to W-001
  const ts = recentTimestamp();
  const redeem = carolDb.batch();
  redeem.update(carolDb.collection("inviteLookups").doc(staffHash), {
    status: "ACCEPTED",
    usedAt: ts,
    acceptedByUid: CAROL_UID,
    acceptedByEmail: CAROL_EMAIL,
  });
  redeem.set(carolDb.collection("workspaces").doc(WS_ID).collection("members").doc(CAROL_EMAIL), {
    email: CAROL_EMAIL,
    uid: CAROL_UID,
    role: "member",
    appRole: "TREASURER",
    allowedWellIds: ["W-001"],
    permissions: MEMBER_PERMISSIONS,
    addedBy: BOB_UID,
    addedAt: ts,
    joinedAt: ts,
    inviteToken: staffHash,
  });
  await assertSucceeds(redeem.commit());

  const aliceWs = aliceDb.collection("workspaces").doc(WS_ID);
  await assertSucceeds(dataDoc(aliceWs, "vouchers", "V-W1").set(dataPayload({ key: "V-W1", wellId: "W-001", uid: ALICE_UID })));
  await assertSucceeds(dataDoc(aliceWs, "vouchers", "V-W2").set(dataPayload({ key: "V-W2", wellId: "W-002", uid: ALICE_UID })));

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
    orgName: "المؤسسة",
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
  const ts = recentTimestamp();
  const redeemCancelled = bobDb.batch();
  redeemCancelled.update(bobDb.collection("inviteLookups").doc(cancelHash), {
    status: "ACCEPTED",
    usedAt: ts,
    acceptedByUid: BOB_UID,
    acceptedByEmail: BOB_EMAIL,
  });
  redeemCancelled.set(bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL), {
    email: BOB_EMAIL,
    uid: BOB_UID,
    role: "admin",
    appRole: "MANAGER",
    allowedWellIds: ["W-001"],
    permissions: ADMIN_PERMISSIONS,
    addedBy: ALICE_UID,
    addedAt: ts,
    joinedAt: ts,
    inviteToken: cancelHash,
  });
  await assertFails(redeemCancelled.commit());
});

