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
const EVE_UID = "uid_eve_004";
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
  if (!memberSnap.exists || memberSnap.data().role !== "owner") {
    throw new Error("Owner membership missing or wrong role");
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

  // Extra unexpected field rejected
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

  // Bob cannot create a workspace claiming Alice is the owner
  await assertFails(
    buildCreateWorkspaceBatch(bobDb, {
      wsId: WS_ID,
      ownerUid: ALICE_UID,
      ownerEmail: ALICE_EMAIL,
      name: "منظومة منتحلة",
    }).commit()
  );

  // Alice creates legitimate workspace
  await assertSucceeds(
    buildCreateWorkspaceBatch(aliceDb, {
      wsId: WS_ID,
      ownerUid: ALICE_UID,
      ownerEmail: ALICE_EMAIL,
      name: "منظومة المياه الأصلية",
    }).commit()
  );

  // Bob (not invited) cannot forge member doc or user workspace link or read workspace
  await assertFails(bobDb.collection("workspaces").doc(WS_ID).get());
  await assertFails(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL).set({
      email: BOB_EMAIL,
      uid: BOB_UID,
      role: "owner",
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

test("6. Invited member joins workspace cleanly, binds own UID, and cannot escalate role", async () => {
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

  // Owner invites Bob (without uid/joinedAt initially, matching CloudSyncEngine.addMember)
  await assertSucceeds(
    aliceDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL).set({
      email: BOB_EMAIL,
      role: "member",
      permissions: MEMBER_PERMISSIONS,
      addedBy: ALICE_UID,
      addedAt: recentTimestamp(),
    })
  );

  // Eve (not invited) still cannot read or join
  await assertFails(eveDb.collection("workspaces").doc(WS_ID).get());

  // Bob reads workspace & his invitation doc
  const wsSnap = await assertSucceeds(bobDb.collection("workspaces").doc(WS_ID).get());
  await assertSucceeds(bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL).get());

  // Bob cannot escalate his own role to admin or owner while joining
  await assertFails(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL).update({
      uid: BOB_UID,
      role: "admin",
      joinedAt: recentTimestamp(),
    })
  );

  // Bob atomically binds uid + joinedAt and writes users/{bobUid}/workspaces/{ws}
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

  // Regular member Bob cannot add Carol or elevate himself
  await assertFails(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(CAROL_EMAIL).set({
      email: CAROL_EMAIL,
      role: "member",
      permissions: MEMBER_PERMISSIONS,
      addedBy: BOB_UID,
      addedAt: recentTimestamp(),
    })
  );
  // Bob cannot delete Owner Alice
  await assertFails(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(ALICE_EMAIL).delete()
  );
});

test("7. Owner promotes member to admin; admin manages members but cannot alter or remove owner", async () => {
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

  // Alice updates Bob to admin while preserving Bob's uid/joinedAt (matches CloudSyncEngine.addMember update)
  await assertSucceeds(
    aliceDb.collection("workspaces").doc(WS_ID).collection("members").doc(BOB_EMAIL).update({
      role: "admin",
      permissions: ADMIN_PERMISSIONS,
      addedBy: ALICE_UID,
      addedAt: recentTimestamp(),
    })
  );

  // Admin Bob invites Carol
  await assertSucceeds(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(CAROL_EMAIL).set({
      email: CAROL_EMAIL,
      role: "member",
      permissions: MEMBER_PERMISSIONS,
      addedBy: BOB_UID,
      addedAt: recentTimestamp(),
    })
  );

  // Admin Bob CANNOT downgrade, modify, or delete Owner Alice
  await assertFails(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(ALICE_EMAIL).update({
      role: "member",
      permissions: MEMBER_PERMISSIONS,
      addedBy: BOB_UID,
      addedAt: recentTimestamp(),
    })
  );
  await assertFails(
    bobDb.collection("workspaces").doc(WS_ID).collection("members").doc(ALICE_EMAIL).delete()
  );
  // Owner Alice cannot delete herself
  await assertFails(
    aliceDb.collection("workspaces").doc(WS_ID).collection("members").doc(ALICE_EMAIL).delete()
  );
});

test("8. Financial/audit collections cannot be deleted and cross-workspace data access is blocked", async () => {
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

  const voucherRef = aliceDb
    .collection("workspaces").doc(WS_ID)
    .collection("data").doc("vouchers")
    .collection("items").doc("V-001");
  await assertSucceeds(
    voucherRef.set({
      key: "V-001",
      json: "{\"id\":\"V-001\"}",
      updatedAt: recentTimestamp(),
      updatedBy: ALICE_UID,
      deviceId: "DEV-1",
    })
  );
  // Financial voucher deletion blocked even for owner
  await assertFails(voucherRef.delete());

  // Operational item (e.g. beneficiaries) can be written & deleted by member
  const benRef = aliceDb
    .collection("workspaces").doc(WS_ID)
    .collection("data").doc("beneficiaries")
    .collection("items").doc("B-001");
  await assertSucceeds(
    benRef.set({
      key: "B-001",
      json: "{\"id\":\"B-001\"}",
      updatedAt: recentTimestamp(),
      updatedBy: ALICE_UID,
      deviceId: "DEV-1",
    })
  );
  await assertSucceeds(benRef.delete());

  // Cross-workspace isolation: Bob (owner of WS_OTHER) cannot read or write Alice's WS_ID data
  await assertFails(
    bobDb.collection("workspaces").doc(WS_ID).collection("data").doc("vouchers").collection("items").doc("V-001").get()
  );
  await assertFails(
    bobDb.collection("workspaces").doc(WS_ID).collection("data").doc("vouchers").collection("items").doc("V-999").set({
      key: "V-999",
      json: "{}",
      updatedAt: recentTimestamp(),
      updatedBy: BOB_UID,
      deviceId: "DEV-2",
    })
  );
});
