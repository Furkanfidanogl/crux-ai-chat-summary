const assert = require("node:assert/strict");
const { randomUUID } = require("node:crypto");
const { test } = require("node:test");
const { initializeApp, deleteApp } = require("firebase-admin/app");
const { getFirestore } = require("firebase-admin/firestore");
const quota = require("../quota");

const host = process.env.FIRESTORE_EMULATOR_HOST;
const local = /^127\.0\.0\.1:\d+$/.test(host ?? "");
const project = "demo-crux-p02";

function clientToken(uid, provider = "password") {
  const base64 = (data) => Buffer.from(JSON.stringify(data)).toString("base64url");
  const now = Math.floor(Date.now() / 1000);
  return base64({ alg: "none", typ: "JWT" }) + "." + base64({
    aud: project, iss: "https://securetoken.google.com/" + project,
    sub: uid, user_id: uid, iat: now, exp: now + 3600, auth_time: now,
    email: uid + "@example.test", firebase: { sign_in_provider: provider },
  }) + ".";
}

function client(path, uid, method, fields, provider) {
  return fetch("http://" + host + "/v1/projects/" + project
      + "/databases/(default)/documents/" + path, {
    method,
    headers: { Authorization: "Bearer " + clientToken(uid, provider), "Content-Type": "application/json" },
    ...(fields ? { body: JSON.stringify({ fields }) } : {}),
    signal: AbortSignal.timeout(5000),
  });
}

test("Candidate rules allow private chats and disallow client writes to quota and entitlements",
    { skip: !local }, async () => {
      const uid = "acct-" + randomUUID();
      const profile = "users/" + uid;
      const today = new Date().toISOString().slice(0, 10);
      const str = (stringValue) => ({ stringValue });
      const zero = { integerValue: "0" };
      const initial = {
        uid: str(uid), email: str(uid + "@example.test"), created_at: { timestampValue: new Date().toISOString() },
        plan_type: str("free"), premium_expiry_date: { nullValue: null }, usage_date: str(today),
        daily_credits: zero, total_saved_time: zero, total_summaries: zero,
      };
      const created = await client(profile, uid, "PATCH", initial);
      assert.equal(created.status, 200, await created.text());
      assert.equal((await client(profile, uid, "GET")).status, 200);
      assert.equal((await client(profile, "different-user", "GET")).status, 403);
      for (const fields of [
        { ...initial, plan_type: str("premium") },
        { ...initial, daily_credits: { integerValue: "3" } },
      ]) {
        assert.equal((await client(profile, uid, "PATCH", fields)).status, 403);
      }
      for (const path of ["cruxEntitlements/" + uid, "cruxUsageTotals/" + uid, "cruxPlayClaims/test",
        "cruxQuota/" + uid + "/days/" + today, "cruxQuota/" + uid + "/requests/test"]) {
        assert.equal((await client(path, uid, "PATCH", { state: str("test") })).status, 403);
        assert.equal((await client(path, uid, "GET")).status, 403);
      }
      const context = profile + "/private/context";
      const note = { note: str("x".repeat(1000)) };
      assert.equal((await client(context, uid, "PATCH", note)).status, 200);
      assert.equal((await client(context, uid, "GET")).status, 200);
      for (const method of ["GET", "PATCH", "DELETE"]) {
        assert.equal((await client(context, "other", method, method === "PATCH" ? note : null)).status, 403);
      }
      for (const invalid of [{ note: str("") }, { note: str("x".repeat(1001)) }, { ...note, extra: zero }]) {
        assert.equal((await client(context, uid, "PATCH", invalid)).status, 403);
      }
      assert.equal((await client(context, uid, "DELETE")).status, 200);
      const chat = profile + "/chats/history";
      assert.equal((await client(chat, uid, "PATCH", { title: str("Local test") })).status, 200);
      assert.equal((await client(chat + "/messages/first", uid, "PATCH", { text: str("Local test") })).status, 200);
      assert.equal((await client(chat, "different-user", "GET")).status, 403);
      assert.equal((await client(chat, uid, "GET", null, "anonymous")).status, 403);
    });

test("Avatar owner can persist, replace and remove a picture without sharing it",
    { skip: !local }, async () => {
      const uid = randomUUID();
      const other = randomUUID();
      const path = "users/" + uid + "/private/avatar";
      const jpeg = (bytesValue) => ({ jpeg: { bytesValue } });
      const request = (user, method, data) => client(path, user, method, data, "google.com");
      for (const data of [jpeg("AQID"), jpeg("BAUG")]) {
        assert.equal((await request(uid, "PATCH", data)).status, 200);
        for (const method of ["GET", "PATCH", "DELETE"]) {
          assert.equal((await request(other, method, method === "PATCH" ? jpeg("AA==") : null)).status, 403);
        }
        const read = await request(uid, "GET");
        assert.equal(read.status, 200);
        assert.deepEqual((await read.json()).fields, data);
      }
      assert.equal((await request(uid, "DELETE")).status, 200);
      assert.equal((await request(uid, "GET")).status, 404);
    });

test("Avatar is private, size limited and unavailable during account deletion",
    { skip: !local }, async () => {
      const uid = randomUUID();
      const path = "users/" + uid + "/private/avatar";
      const jpeg = (n) => ({ jpeg: { bytesValue: Buffer.alloc(n, 1).toString("base64") } });
      const app = initializeApp({ projectId: project }, "avatar-" + uid);
      try {
        assert.equal((await client(path, uid, "PATCH", jpeg(65536), "google.com")).status, 200);
        assert.equal((await client(path, uid, "GET", null, "google.com")).status, 200);
        assert.equal((await client("users/" + uid + "/private", uid, "GET")).status, 403);
        for (const invalid of [jpeg(0), jpeg(65537), { jpeg: { stringValue: "x" } },
          { ...jpeg(8), extra: { booleanValue: true } }]) {
          assert.equal((await client(path, uid, "PATCH", invalid)).status, 403);
        }
        const deny = async (id, provider) => {
          for (const method of ["GET", "PATCH", "DELETE"]) {
            assert.equal((await client(path, id, method, method === "PATCH" ? jpeg(4) : null, provider)).status, 403);
          }
        };
        await deny(randomUUID(), "google.com");
        await deny(uid, "anonymous");
        assert.equal((await client(path, uid, "DELETE")).status, 200);
        await getFirestore(app).doc("cruxDeletions/" + uid).set({ stage: "auth" });
        await deny(uid, "google.com");
      } finally {
        await deleteApp(app);
      }
    });

test("Firestore transactions reserve once for parallel duplicate requests",
    { skip: !local }, async () => {
      const app = initializeApp({ projectId: project }, "emulator-test-" + randomUUID());
      try {
        const db = getFirestore(app);
        const uid = "acct-" + randomUUID();
        const now = Date.now();
        const identity = quota.requestIdentity(randomUUID(), ["test"]);
        const outcomes = await Promise.allSettled(Array.from({ length: 2 },
            () => quota.reserve(db, uid, identity, null, now)));
        const accepted = outcomes.filter((result) => result.status === "fulfilled");
        assert.equal(accepted.length, 1);
        assert.equal(outcomes.find((result) => result.status === "rejected").reason.message, "REQUEST_IN_PROGRESS");
        await quota.settle(db, uid, accepted[0].value, "Stored answer", 1);
        const replay = await quota.reserve(db, uid, identity, null, now);
        assert.equal(replay.response, "Stored answer");
        assert.equal(replay.status.remaining, 9);
        assert.equal((await quota.readUsage(db, uid, null, now)).summaries, 1);
      } finally {
        await deleteApp(app);
      }
    });

const { deleteAccount } = require("../account-deletion");
const demoStorage = process.env.STORAGE_EMULATOR_HOST === "http://127.0.0.1:9199";
const demoAuth = process.env.FIREBASE_AUTH_EMULATOR_HOST === "127.0.0.1:9099";

// Shared by the production-compatible rules and the next ruleset. Run only against the demo.
test("Both rulesets isolate chats, server records and attachments across accounts and deletion",
    { skip: !local || !demoStorage, timeout: 30000 }, async () => {
      const bucketName = project + ".appspot.com";
      const app = initializeApp({ projectId: project, storageBucket: bucketName }, randomUUID());
      const db = getFirestore(app);
      const uid = randomUUID(), other = randomUUID();
      const chat = "users/" + uid + "/chats/demo";
      const entry = { title: { stringValue: "Local sample" } };
      const marker = "cruxDeletions/" + uid;
      const file = require("firebase-admin/storage").getStorage(app).bucket()
          .file("uploads/" + uid + "/demo/" + randomUUID() + ".txt");
      const storage = async (id, method) => {
        const url = process.env.STORAGE_EMULATOR_HOST + "/v0/b/" + bucketName + "/o/" + encodeURIComponent(file.name);
        const result = await fetch(url, { method, headers: { Authorization: "Firebase " + clientToken(id) },
          redirect: "error", signal: AbortSignal.timeout(8000) });
        await result.body?.cancel();
        return result.status;
      };
      try {
        assert.equal((await client(chat, uid, "PATCH", entry)).status, 200);
        assert.equal((await client(chat, uid, "GET")).status, 200);
        for (const method of ["GET", "PATCH", "DELETE"]) {
          assert.equal((await client(chat, other, method, method === "PATCH" ? entry : null)).status, 403);
        }
        for (const path of [marker, "cruxEntitlements/" + uid, "cruxQuota/" + uid + "/days/demo"]) {
          assert.equal((await client(path, uid, "PATCH", entry)).status, 403);
        }
        await file.save("Demo", { resumable: false, contentType: "text/plain" });
        assert.equal(await storage(uid, "GET"), 200);
        assert.equal(await storage(other, "GET"), 403);
        assert.equal(await storage(other, "DELETE"), 403);
        await db.doc(marker).set({ stage: "storage" });
        assert.equal((await client(chat, uid, "PATCH", entry)).status, 403);
        assert.equal((await client(chat, uid, "DELETE")).status, 403);
        assert.equal(await storage(uid, "DELETE"), 403);
        assert.equal((await file.exists())[0], true);
      } finally {
        await file.delete({ ignoreNotFound: true });
        await db.doc(chat).delete();
        await db.doc(marker).delete();
        await db.terminate();
        await deleteApp(app);
      }
    });

test("Deletion requires fresh confirmation even with a signed-in account", async () => {
  for (const [confirm, age] of [[false, 0], ["local", 3600], ["different", 0]]) {
    await assert.rejects(deleteAccount({ auth: { uid: "local", token: {
      auth_time: Date.now() / 1000 - age,
    } }, data: { confirm } }, {}), { code: "failed-precondition" });
  }
});

test("Deletion fences old sessions, resumes partial work and keeps the other account intact",
    { skip: !local || !demoStorage || !demoAuth, timeout: 60000 }, async () => {
      const app = initializeApp({ projectId: project, storageBucket: project + ".appspot.com" }, randomUUID());
      const db = getFirestore(app);
      const bucket = require("firebase-admin/storage").getStorage(app).bucket();
      const auth = require("firebase-admin/auth").getAuth(app);
      const uid = randomUUID();
      const other = uid + "2";
      const request = { auth: { uid, token: { auth_time: Date.now() / 1000 } }, data: { confirm: uid } };
      const marker = db.doc("cruxDeletions/" + uid);
      const nested = db.doc("users/" + uid + "/chats/old/messages/msg/notes/id");
      const photo = db.doc("users/" + uid + "/private/avatar");
      const path = "uploads/" + uid + "/legacy.txt";
      const saved = bucket.file("uploads/" + other + "/legacy.txt");
      const claim = db.doc("cruxPlayClaims/" + uid);
      try {
        await auth.createUser({ uid });
        await nested.set({ test: true });
        await photo.set({ jpeg: Buffer.from("fixture") });
        const batch = db.batch();
        for (let i = 0; i < 52; i++) batch.set(db.doc("users/" + uid + "/chats/c" + i), { test: true });
        await batch.commit();
        await claim.set({ uid });
        await bucket.file(path).save("synthetic");
        await saved.save("synthetic");
        const broken = { getFiles: async () => [[{ delete: async () => { throw new Error("fixture"); } }]] };
        await assert.rejects(deleteAccount(request, { db, auth, bucket: broken }), { code: "unavailable" });
        assert.equal((await marker.get()).data().failedObjects, 1);
        assert.equal((await auth.getUser(uid)).uid, uid);
        assert.equal((await client("users/" + uid + "/chats/new", uid, "PATCH",
            { text: { stringValue: "late" } })).status, 403);
        await assert.rejects(quota.reserve(db, uid, quota.requestIdentity(randomUUID(), [])),
            { code: "failed-precondition" });
        await assert.rejects(deleteAccount(request, { db, bucket, auth: {
          deleteUser: async () => { throw new Error("fixture"); },
        } }), { code: "unavailable" });
        assert.equal((await marker.get()).data().stage, "auth");
        assert.equal((await nested.get()).exists, false);
        assert.equal((await photo.get()).exists, false);
        assert.equal((await db.collection("users/" + uid + "/chats").get()).size, 0);
        assert.equal((await bucket.file(path).exists())[0], false);
        assert.equal((await saved.exists())[0], true);
        assert.equal((await claim.get()).data().uid, undefined);
        for (let i = 0; i < 2; i++) assert.equal((await deleteAccount(request, { db, bucket, auth })).complete, true);
        await assert.rejects(auth.getUser(uid), { code: "auth/user-not-found" });
      } finally {
        await saved.delete({ ignoreNotFound: true });
        await db.terminate();
        await deleteApp(app);
      }
    });

test("Restoring a server-linked legacy purchase keeps prior usage and blocks a second account",
    { skip: !local }, async () => {
      const { verifyPurchase } = require("../play-subscription");
      const { createHash } = require("node:crypto");
      const app = initializeApp({ projectId: project }, randomUUID());
      const db = getFirestore(app);
      const uid = randomUUID(), other = randomUUID(), token = randomUUID(), now = Date.now();
      const claim = "cruxPlayClaims/" + createHash("sha256").update(token).digest("hex");
      const api = { lookup: async () => ({
        subscriptionState: "SUBSCRIPTION_STATE_ACTIVE",
        lineItems: [{ productId: "premium_monthly", expiryTime: new Date(now + 86400000).toISOString() }],
        acknowledgementState: "ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED",
      }) };
      try {
        const profile = db.doc("users/" + uid);
        await profile.set({ plan_type: "premium", premium_expiry_date: new Date(now - 86400000) });
        await db.doc("cruxQuota/" + uid + "/days/" + quota.dayKey(now)).set({ used: 4 });
        assert.equal((await client(claim, uid, "PATCH", { uid: { stringValue: uid } })).status, 403);
        await assert.rejects(verifyPurchase(db, uid, token, api, now), { message: "PLAY_ACCOUNT_LINK_REQUIRED" });
        await db.doc(claim).create({ uid });
        const results = await Promise.allSettled([uid, other, uid].map(id => verifyPurchase(db, id, token, api, now)));
        assert.deepEqual(results.map(x => x.status), ["fulfilled", "rejected", "fulfilled"]);
        assert.equal(results[1].reason.message, "PLAY_ACCOUNT_MISMATCH");
        const usage = await quota.readUsage(db, uid, null, now);
        assert.equal(usage.limit, 30);
        assert.equal(usage.remaining, 26);
        assert.equal((await quota.readUsage(db, other, null, now)).limit, 10);
        assert.equal((await profile.get()).data().premium_expiry_date.toMillis(), now - 86400000);
        await assert.rejects(verifyPurchase(db, uid, token, { lookup: async () => { throw Error("offline"); } }, now + 1),
            /offline/);
        assert.equal((await quota.readUsage(db, uid, null, now)).remaining, 26);
        await db.doc("cruxDeletions/" + uid).set({ stage: "storage" });
        await assert.rejects(verifyPurchase(db, uid, token, api, now + 2), { message: "DELETION_PENDING" });
      } finally {
        await db.terminate();
        await deleteApp(app);
      }
    });
