const { HttpsError } = require("firebase-functions/v2/https");
const { randomUUID } = require("node:crypto");
const { requireAccount } = require("./quota");

// A persistent marker fences stale sessions, including tokens issued before Auth deletion.
// Work is idempotent. A failed stage is repeated from the first remaining page.
async function deleteAccount(request, services, now = Date.now()) {
  const uid = requireAccount(request);
  const age = now - Number(request.auth.token?.auth_time) * 1000;
  if (request.data?.confirm !== uid || !Number.isFinite(age) || age < -30000 || age > 300000) {
    throw new HttpsError("failed-precondition", "RECENT_LOGIN_REQUIRED");
  }
  if (!/^[a-zA-Z0-9_-]{1,128}$/.test(uid)) throw new HttpsError("invalid-argument", "INVALID_ACCOUNT");
  const { db, auth, bucket } = services;
  const marker = db.collection("cruxDeletions").doc(uid);
  const lease = randomUUID();
  const pending = await db.runTransaction(async tx => {
    const previous = (await tx.get(marker)).data();
    if (previous?.stage === "complete") return false;
    if (previous?.until > now) throw new HttpsError("aborted", "DELETION_BUSY");
    tx.set(marker, { stage: "storage", lease, until: now + 360000, started: previous?.started ?? now });
    return true;
  });
  if (!pending) return { complete: true };
  let stage = "storage";
  try {
    // Re-list the first page, since successfully removed files disappear between requests.
    for (;;) {
      const [files] = await bucket.getFiles({ prefix: "uploads/" + uid + "/", maxResults: 50, autoPaginate: false });
      if (!files.length) break;
      const results = await Promise.allSettled(files.map(file => file.delete({ ignoreNotFound: true })));
      const failures = results.filter(result => result.status === "rejected").length;
      if (failures) {
        await marker.update({ failedObjects: failures });
        throw new Error("Storage incomplete");
      }
    }
    stage = "firestore";
    await marker.update({ stage, storageDone: true });
    const profile = db.collection("users").doc(uid);
    // Stable cursor, including older chats without a timestamp. recursiveDelete also
    // visits subcollections with missing ancestors in the final sweep.
    let cursor;
    for (;;) {
      const chats = profile.collection("chats").limit(50);
      const page = await (cursor ? chats.startAfter(cursor) : chats).get();
      if (page.empty) break;
      cursor = page.docs.at(-1);
      for (const chat of page.docs) await db.recursiveDelete(chat.ref);
    }
    for (const root of [profile, ...["cruxQuota", "cruxUsageTotals", "cruxEntitlements"]
        .map(name => db.collection(name).doc(uid))]) await db.recursiveDelete(root);
    // Keep the token hash reserved against reuse, without a personal account reference.
    for (;;) {
      const claims = await db.collection("cruxPlayClaims").where("uid", "==", uid).limit(200).get();
      if (claims.empty) break;
      const batch = db.batch();
      for (const claim of claims.docs) batch.set(claim.ref, { replaced: true, retired: true });
      await batch.commit();
    }
    stage = "auth";
    await marker.update({ stage, firestoreDone: true });
    try { await auth.deleteUser(uid); }
    catch (error) { if (error.code !== "auth/user-not-found") throw error; }
    await marker.set({ stage: "complete", completed: Date.now(), storageDone: true, firestoreDone: true });
    return { complete: true };
  } catch {
    await marker.update({ stage, failed: true, until: 0 });
    throw new HttpsError("unavailable", "DELETION_INCOMPLETE");
  }
}
module.exports = { deleteAccount };
