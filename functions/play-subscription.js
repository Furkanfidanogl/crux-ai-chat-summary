const { createHash } = require("node:crypto");
const { HttpsError } = require("firebase-functions/v2/https");

const PACKAGE = "com.furkanfidanoglu.cruxaisummarize";
const PRODUCT = "premium_monthly";
const API = "https://androidpublisher.googleapis.com/androidpublisher/v3/applications/" + PACKAGE;
const TOKEN = /^[A-Za-z0-9._~-]{8,2048}$/;
const PREMIUM_STATES = new Set([
  "SUBSCRIPTION_STATE_ACTIVE", "SUBSCRIPTION_STATE_IN_GRACE_PERIOD", "SUBSCRIPTION_STATE_CANCELED",
]);
const REFRESH_MS = 6 * 60 * 60 * 1000;
let publisherAccess;
let accessRequest;

const hash = (value) => createHash("sha256").update(value).digest("hex");

async function googleFetch(url, options = {}) {
  try {
    return await fetch(url, { ...options, signal: AbortSignal.timeout(8000), redirect: "error" });
  } catch (_) {
    throw new HttpsError("unavailable", "PLAY_VERIFICATION_UNAVAILABLE");
  }
}

async function publisherToken() {
  if (publisherAccess?.expires > Date.now() + 60_000) return publisherAccess.token;
  if (!accessRequest) {
    accessRequest = acquirePublisherToken().finally(() => { accessRequest = null; });
  }
  return accessRequest;
}

async function acquirePublisherToken() {
  const identity = process.env.PLAY_PUBLISHER_SERVICE_ACCOUNT;
  if (!identity || !/^[a-z0-9-]+@[a-z0-9.-]+\.iam\.gserviceaccount\.com$/.test(identity)) {
    throw new HttpsError("failed-precondition", "PLAY_VERIFIER_NOT_CONFIGURED");
  }
  const metadata = await googleFetch(
      "http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/token",
      { headers: { "Metadata-Flavor": "Google" } });
  if (!metadata.ok) throw new HttpsError("unavailable", "PLAY_VERIFICATION_UNAVAILABLE");
  const credentials = await metadata.json();
  const result = await googleFetch("https://iamcredentials.googleapis.com/v1/projects/-/serviceAccounts/"
      + encodeURIComponent(identity) + ":generateAccessToken", {
    method: "POST",
    headers: { Authorization: "Bearer " + credentials.access_token, "Content-Type": "application/json" },
    body: JSON.stringify({ scope: ["https://www.googleapis.com/auth/androidpublisher"] }),
  });
  if (!result.ok) throw new HttpsError("unavailable", "PLAY_VERIFICATION_UNAVAILABLE");
  const access = await result.json();
  publisherAccess = { token: access.accessToken, expires: Date.parse(access.expireTime) };
  if (typeof publisherAccess.token !== "string" || !Number.isFinite(publisherAccess.expires)) {
    throw new HttpsError("unavailable", "PLAY_VERIFICATION_UNAVAILABLE");
  }
  return publisherAccess.token;
}

async function playCall(path, method) {
  return googleFetch(API + path, {
    method,
    headers: { Authorization: "Bearer " + await publisherToken(),
      ...(method === "POST" ? { "Content-Type": "application/json" } : {}) },
    ...(method === "POST" ? { body: "{}" } : {}),
  });
}

const publisher = {
  async lookup(token) {
    const result = await playCall("/purchases/subscriptionsv2/tokens/" + encodeURIComponent(token), "GET");
    if ([404, 410].includes(result.status)) return null;
    if (result.status === 400) throw new HttpsError("invalid-argument", "INVALID_PLAY_TOKEN");
    if (!result.ok) throw new HttpsError("unavailable", "PLAY_VERIFICATION_UNAVAILABLE");
    return result.json();
  },
  async acknowledge(token) {
    const result = await playCall("/purchases/subscriptions/" + PRODUCT
        + "/tokens/" + encodeURIComponent(token) + ":acknowledge", "POST");
    if (!result.ok) {
      const latest = await this.lookup(token);
      if (latest?.acknowledgementState !== "ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED") {
        throw new HttpsError("unavailable", "PLAY_ACKNOWLEDGEMENT_PENDING");
      }
    }
  },
};

function summarizePurchase(purchase, now) {
  const items = Array.isArray(purchase?.lineItems) ? purchase.lineItems : [];
  const matching = items.filter((item) => item?.productId === PRODUCT);
  if (!matching.length) throw new HttpsError("invalid-argument", "PLAY_PRODUCT_MISMATCH");
  const expiresAtMs = Math.max(0, ...matching.map((item) => Date.parse(item.expiryTime)).filter(Number.isFinite));
  const pending = purchase.subscriptionState === "SUBSCRIPTION_STATE_PENDING";
  const state = PREMIUM_STATES.has(purchase.subscriptionState) && expiresAtMs > now ? "premium" : "free";
  return { state, pending, expiresAtMs };
}

async function verifyPurchase(db, uid, token, api = publisher, now = Date.now(), refreshOnly = false) {
  if (typeof token !== "string" || !TOKEN.test(token)) {
    throw new HttpsError("invalid-argument", "INVALID_PLAY_TOKEN");
  }
  const tokenHash = hash(token);
  const claim = db.collection("cruxPlayClaims").doc(tokenHash);
  const entitlement = db.collection("cruxEntitlements").doc(uid);
  const purchase = await api.lookup(token);
  const linkedToken = purchase?.linkedPurchaseToken;
  const linked = typeof linkedToken === "string" && TOKEN.test(linkedToken) && linkedToken !== token
      ? db.collection("cruxPlayClaims").doc(hash(linkedToken)) : null;
  const summary = purchase ? summarizePurchase(purchase, now) : { state: "free", pending: false, expiresAtMs: 0 };

  const outcome = await db.runTransaction(async (tx) => {
    await require("./quota").checkActive(tx, db, uid);
    const [claimDoc, currentDoc, linkedDoc] = await tx.getAll(claim, entitlement, ...(linked ? [linked] : []));
    const ownClaim = claimDoc.data();
    const oldClaim = linkedDoc?.data();
    const taggedAccount = purchase?.externalAccountIdentifiers?.obfuscatedExternalAccountId;
    const matches = taggedAccount === hash(uid);
    if ((taggedAccount && !matches) || (ownClaim && ownClaim.uid !== uid)
        || (oldClaim && oldClaim.uid !== uid)) {
      throw new HttpsError("permission-denied", "PLAY_ACCOUNT_MISMATCH");
    }
    const current = currentDoc.data();
    // Older Play purchases have no account tag. Only trust a server-side
    // receipt for this exact account, never the editable v118 profile.
    const sameReceipt = current?.tokenHash === tokenHash && current?.token === token;
    if (!matches && !ownClaim && !oldClaim && !sameReceipt) {
      throw new HttpsError("failed-precondition", "PLAY_ACCOUNT_LINK_REQUIRED");
    }
    if (ownClaim?.replaced || (current?.checkedAtMs ?? 0) > now
        || (refreshOnly && current?.tokenHash !== tokenHash)) {
      return { state: current?.state ?? "free", pending: false, needsAck: false };
    }
    if (summary.pending) return { state: current?.state ?? "free", pending: true, needsAck: false };
    // A repeat restore of an older, unrelated purchase must not shorten
    // the paid period. A Play replacement or a revocation can supersede it.
    if (summary.state === "premium" && current?.state === "premium" && ownClaim
        && current.expiresAtMs > summary.expiresAtMs && current.tokenHash !== tokenHash
        && purchase.acknowledgementState === "ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED"
        && (!linked || current.tokenHash !== hash(linkedToken))) {
      return { state: "premium", pending: false, needsAck: false };
    }
    if (summary.state === "free" && current?.tokenHash !== tokenHash) {
      return { state: current?.state ?? "free", pending: false, needsAck: false };
    }
    if (summary.state === "premium") {
      tx.set(claim, { uid });
      if (linked) tx.set(linked, { uid, replaced: true });
    }
    tx.set(entitlement, { state: summary.state, expiresAtMs: summary.expiresAtMs,
      token, tokenHash, checkedAtMs: now, verifiedUntilMs: now + REFRESH_MS });
    return {
      state: summary.state, pending: false,
      needsAck: summary.state === "premium"
          && purchase.acknowledgementState === "ACKNOWLEDGEMENT_STATE_PENDING",
    };
  });
  if (outcome.needsAck) await api.acknowledge(token);
  return { state: outcome.state, pending: outcome.pending };
}

async function refreshEntitlement(db, uid, state, now = Date.now()) {
  if (state?.state !== "premium" || typeof state.token !== "string") return;
  if (state.expiresAtMs > now && state.verifiedUntilMs > now) return;
  await verifyPurchase(db, uid, state.token, publisher, now, true);
}

module.exports = { verifyPurchase, summarizePurchase, refreshEntitlement };
