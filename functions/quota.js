const { createHash, randomUUID } = require("node:crypto");
const { HttpsError } = require("firebase-functions/v2/https");

const LIMITS = { free: 10, premium: 30 };
const TEXT_PER_MINUTE = 12;
const LEASE_MS = 2 * 60 * 1000;
const RETENTION_MS = 48 * 60 * 60 * 1000;
const REQUEST_ID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;

function requireAccount(request) {
  const uid = request.auth?.uid;
  if (!uid) throw new HttpsError("unauthenticated", "AUTH_REQUIRED");
  if (request.auth.token?.firebase?.sign_in_provider === "anonymous") {
    throw new HttpsError("permission-denied", "ACCOUNT_REQUIRED");
  }
  return uid;
}

function dayKey(now) {
  return new Date(now).toISOString().slice(0, 10);
}

function planAt(entitlement, now) {
  if (entitlement?.state !== "premium" || entitlement.expiresAtMs <= now
      || !Number.isFinite(entitlement.expiresAtMs)) return "free";
  return "premium";
}

function quotaStatus(day, used, entitlement, now) {
  const plan = planAt(entitlement, now);
  return { day, plan, limit: LIMITS[plan], remaining: Math.max(0, LIMITS[plan] - used) };
}

function needsRefresh(plan, now) {
  return plan?.state === "premium" && !(plan.verifiedUntilMs > now && plan.expiresAtMs > now);
}

function safeCount(value) {
  return Number.isSafeInteger(value) && value >= 0 ? value : 0;
}

function incrementCount(value, increment) {
  return Math.min(Number.MAX_SAFE_INTEGER, safeCount(value) + increment);
}

async function readLegacyTotals(reader, db, uid) {
  const user = await reader.get(db.collection("users").doc(uid));
  const data = user.data();
  return { summaries: safeCount(data?.total_summaries), savedMinutes: safeCount(data?.total_saved_time) };
}

function refs(db, uid, day) {
  const root = db.collection("cruxQuota").doc(uid);
  return {
    root,
    day: root.collection("days").doc(day),
    entitlement: db.collection("cruxEntitlements").doc(uid),
  };
}

function usedCount(snapshot) {
  const count = snapshot.data()?.used ?? 0;
  if (!Number.isSafeInteger(count) || count < 0) throw new Error("Invalid daily quota state.");
  return count;
}

function requestIdentity(requestId, payload) {
  const id = requestId ?? randomUUID();
  if (typeof id !== "string" || !REQUEST_ID.test(id)) {
    throw new HttpsError("invalid-argument", "INVALID_REQUEST_ID");
  }
  const fingerprint = createHash("sha256").update(JSON.stringify(payload)).digest("hex");
  return { id, fingerprint };
}

async function checkActive(reader, db, uid) {
  const deletion = await reader.get(db.collection("cruxDeletions").doc(uid));
  if (deletion.data()) throw new HttpsError("failed-precondition", "DELETION_PENDING");
}

async function reserve(db, uid, identity, refreshEntitlement, now = Date.now()) {
  const day = dayKey(now);
  const cost = identity.cost ?? 1;
  if (!Number.isInteger(cost) || cost < 0 || cost > 3) throw new HttpsError("invalid-argument", "INVALID_COST");
  const documents = refs(db, uid, day);
  const request = documents.root.collection("requests").doc(identity.id);
  const transact = (checkFreshness) => db.runTransaction(async (tx) => {
    await checkActive(tx, db, uid);
    const [prior, counter, entitlement] = await tx.getAll(request, documents.day, documents.entitlement);
    const saved = prior.data();
    const used = usedCount(counter);
    const plan = entitlement.data();
    const status = quotaStatus(day, used, plan, now);
    if (saved) {
      if (Boolean(saved.temporary) !== Boolean(identity.temporary)
          || saved.fingerprint !== identity.fingerprint) {
        throw new HttpsError("invalid-argument", "REQUEST_ID_CONFLICT");
      }
      if (saved.temporary && saved.state === "complete") {
        throw new HttpsError("failed-precondition", "TEMPORARY_ALREADY_COMPLETED");
      }
      if (saved.state === "complete") return {
        replay: true, response: saved.response, modelVersion: saved.modelVersion, status,
      };
      if (saved.state === "pending") {
        if (saved.leaseUntilMs > now) {
          throw new HttpsError("unavailable", "REQUEST_IN_PROGRESS", { reason: "REQUEST_IN_PROGRESS" });
        }
        throw new HttpsError("failed-precondition", "REQUEST_OUTCOME_UNKNOWN");
      }
      if (saved.state !== "released") throw new Error("Invalid request state.");
    }
    if (checkFreshness && refreshEntitlement && needsRefresh(plan, now)) return { refresh: plan };
    if (status.remaining < cost) {
      throw new HttpsError("resource-exhausted", "DAILY_LIMIT_REACHED", {
        ...status, reason: "DAILY_LIMIT_REACHED",
      });
    }
    const leaseUntilMs = now + LEASE_MS;
    // Count new text attempts, including failed attempts, independently of credits.
    // Replay and concurrent duplicates returned above never consume another slot.
    const minute = Math.floor(now / 60000);
    const priorCount = counter.data()?.textMinute === minute ? safeCount(counter.data().textCount) : 0;
    if (cost === 0 && priorCount >= TEXT_PER_MINUTE) {
      throw new HttpsError("resource-exhausted", "TEXT_RATE_LIMIT", { reason: "TEXT_RATE_LIMIT" });
    }
    tx.set(documents.day, {
      used: used + cost, expiresAt: new Date(now + RETENTION_MS),
      textMinute: minute, textCount: priorCount + (cost === 0 ? 1 : 0),
    });
    tx.set(request, {
      ...(identity.temporary ? { temporary: true } : {}),
      fingerprint: identity.fingerprint, day, cost, state: "pending",
      leaseUntilMs, expiresAt: new Date(now + RETENTION_MS),
    });
    return { request, counter: documents.day, leaseUntilMs, status: { ...status, remaining: status.remaining - cost } };
  });
  const decision = await transact(true);
  if (!decision.refresh) return decision;
  await refreshEntitlement(db, uid, decision.refresh, now);
  return transact(false);
}

async function settle(db, uid, reservation, response, savedMinutes, modelVersion) {
  const totals = db.collection("cruxUsageTotals").doc(uid);
  await db.runTransaction(async (tx) => {
    await checkActive(tx, db, uid);
    const snapshots = await tx.getAll(reservation.request, reservation.counter, totals);
    const state = snapshots[0].data();
    if (state?.state !== "pending" || state.leaseUntilMs !== reservation.leaseUntilMs) {
      throw new Error("Quota reservation is no longer current.");
    }
    if (response == null) {
      tx.update(reservation.counter, { used: Math.max(0, usedCount(snapshots[1]) - (state.cost ?? 1)) });
      tx.update(reservation.request, { state: "released" });
    } else {
      // Import display-only historical counts once. Access checks never read this legacy profile.
      const stats = snapshots[2].data() ?? await readLegacyTotals(tx, db, uid);
      tx.set(totals, {
        summaries: incrementCount(stats.summaries, 1),
        savedMinutes: incrementCount(stats.savedMinutes, savedMinutes),
      });
      tx.update(reservation.request, {
        state: "complete", ...(state.temporary ? {} : { response, ...(modelVersion ? { modelVersion } : {}) }),
      });
    }
  });
}

async function readUsage(db, uid, refreshEntitlement, now = Date.now()) {
  const day = dayKey(now);
  const documents = refs(db, uid, day);
  await checkActive({ get: ref => ref.get() }, db, uid);
  const read = () => db.getAll(documents.day, documents.entitlement, db.collection("cruxUsageTotals").doc(uid));
  let [counter, entitlement, totals] = await read();
  const plan = entitlement.data();
  if (refreshEntitlement && needsRefresh(plan, now)) {
    await refreshEntitlement(db, uid, plan, now);
    [counter, entitlement, totals] = await read();
  }
  const stats = totals.data() ?? await readLegacyTotals({ get: (ref) => ref.get() }, db, uid);
  return {
    ...quotaStatus(day, usedCount(counter), entitlement.data(), now),
    freeLimit: LIMITS.free,
    premiumLimit: LIMITS.premium,
    summaries: safeCount(stats.summaries),
    savedMinutes: safeCount(stats.savedMinutes),
  };
}

module.exports = { checkActive, requireAccount, dayKey, planAt, requestIdentity, reserve, settle, readUsage };
