const assert = require("node:assert/strict");
const { createHash } = require("node:crypto");
const test = require("node:test");
const { memoryFirestore } = require("./memory-firestore.cjs");
const { verifyPurchase, summarizePurchase } = require("../play-subscription");

const NOW = Date.parse("2026-12-10T12:00:00Z");
const DAY = 86_400_000;
const TOKEN = "synthetic-purchase-token";
const accountId = (uid) => createHash("sha256").update(uid).digest("hex");

function fixture(state = "ACTIVE", uid = "test-user", expiry = NOW + DAY) {
  return {
    subscriptionState: "SUBSCRIPTION_STATE_" + state,
    externalAccountIdentifiers: uid ? { obfuscatedExternalAccountId: accountId(uid) } : {},
    lineItems: [{ productId: "premium_monthly", expiryTime: new Date(expiry).toISOString() }],
    acknowledgementState: "ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED",
  };
}

test("Play subscription status and expiry jointly determine entitlement", () => {
  for (const state of ["ACTIVE", "IN_GRACE_PERIOD", "CANCELED"]) {
    assert.equal(summarizePurchase(fixture(state), NOW).state, "premium");
  }
  for (const state of ["ON_HOLD", "PAUSED", "EXPIRED", "PENDING", "PENDING_PURCHASE_CANCELED"]) {
    assert.equal(summarizePurchase(fixture(state), NOW).state, "free");
  }
  assert.equal(summarizePurchase(fixture("ACTIVE", "test-user", NOW), NOW).state, "free");
  assert.throws(() => summarizePurchase({ lineItems: [{ productId: "different" }] }, NOW),
      { message: "PLAY_PRODUCT_MISMATCH" });
});

test("Pending or unbound purchases do not create a new entitlement", async () => {
  const db = memoryFirestore();
  const purchase = fixture("PENDING");
  const api = { lookup: async () => purchase };
  assert.deepEqual(await verifyPurchase(db, "test-user", TOKEN, api, NOW), { state: "free", pending: true });
  assert.equal(db.docs.size, 0);
  purchase.externalAccountIdentifiers = {};
  purchase.subscriptionState = "SUBSCRIPTION_STATE_ACTIVE";
  await assert.rejects(verifyPurchase(db, "test-user", TOKEN, api, NOW),
      { message: "PLAY_ACCOUNT_LINK_REQUIRED" });
  assert.equal(db.docs.size, 0);
});

test("A verified token stays with its owner and an expired purchase loses entitlement", async () => {
  const db = memoryFirestore();
  let purchase = fixture();
  const api = { lookup: async () => purchase };
  assert.equal((await verifyPurchase(db, "test-user", TOKEN, api, NOW)).state, "premium");
  assert.equal(db.docs.get("cruxEntitlements/test-user").expiresAtMs, NOW + DAY);
  purchase = fixture("ACTIVE", null);
  await assert.rejects(verifyPurchase(db, "other-user", TOKEN, api, NOW),
      { message: "PLAY_ACCOUNT_MISMATCH" });
  purchase = null;
  assert.equal((await verifyPurchase(db, "test-user", TOKEN, api, NOW + DAY, true)).state, "free");
  assert.equal(db.docs.get("cruxEntitlements/test-user").state, "free");
});

test("Acknowledgement can retry and a replaced token cannot supplant the latest entitlement", async () => {
  const db = memoryFirestore();
  let failures = 1;
  const purchases = new Map([[TOKEN, {
    ...fixture(), acknowledgementState: "ACKNOWLEDGEMENT_STATE_PENDING",
  }]]);
  const api = {
    lookup: async (token) => purchases.get(token),
    acknowledge: async () => {
      if (failures-- > 0) throw new Error("Synthetic temporary failure");
    },
  };
  await assert.rejects(verifyPurchase(db, "test-user", TOKEN, api, NOW), /temporary failure/);
  assert.equal((await verifyPurchase(db, "test-user", TOKEN, api, NOW + 1)).state, "premium");
  const newToken = "synthetic-replacement-token";
  purchases.set(newToken, { ...fixture("ACTIVE", null), linkedPurchaseToken: TOKEN });
  await verifyPurchase(db, "test-user", newToken, api, NOW + 2);
  await verifyPurchase(db, "test-user", TOKEN, api, NOW + 3);
  assert.equal(db.docs.get("cruxEntitlements/test-user").token, newToken);
});

test("A previously verified untagged receipt recovers its missing claim, never from editable profile data", async () => {
  const db = memoryFirestore();
  const api = { lookup: async () => fixture("ACTIVE", null) };
  const profile = { plan_type: "premium", premium_expiry_date: NOW + DAY };
  db.docs.set("users/test-user", profile);
  await assert.rejects(verifyPurchase(db, "test-user", TOKEN, api, NOW),
      { message: "PLAY_ACCOUNT_LINK_REQUIRED" });
  const key = "cruxEntitlements/test-user";
  const saved = { tokenHash: accountId(TOKEN), token: TOKEN, state: "premium", expiresAtMs: NOW - DAY };
  db.docs.set(key, { ...saved, token: TOKEN + "-other" });
  await assert.rejects(verifyPurchase(db, "test-user", TOKEN, api, NOW),
      { message: "PLAY_ACCOUNT_LINK_REQUIRED" });
  db.docs.set(key, saved);
  assert.equal((await verifyPurchase(db, "test-user", TOKEN, api, NOW)).state, "premium");
  assert.equal(db.docs.get("cruxPlayClaims/" + accountId(TOKEN)).uid, "test-user");
  assert.deepEqual(db.docs.get("users/test-user"), profile);
  await assert.rejects(verifyPurchase(db, "second", TOKEN, api, NOW), { message: "PLAY_ACCOUNT_MISMATCH" });
});

test("Out-of-order restores cannot shorten an unrelated paid period, same-token revocations still apply", async () => {
  const db = memoryFirestore();
  const long = TOKEN + "-long";
  const api = { lookup: async token => fixture("ACTIVE", "test-user", NOW + (token === long ? 31 : 1) * DAY) };
  for (const token of [TOKEN, long, TOKEN, long, TOKEN]) {
    await verifyPurchase(db, "test-user", token, api, NOW);
  }
  assert.equal(db.docs.get("cruxEntitlements/test-user").expiresAtMs, NOW + 31 * DAY);
  api.lookup = async () => fixture("EXPIRED");
  assert.equal((await verifyPurchase(db, "test-user", long, api, NOW + 1)).state, "free");
});

test("Play expiry boundaries hold for paid and suspended states regardless of profile dates", () => {
  for (const delta of [-DAY, -1, 0, 1, DAY, 31 * DAY]) {
    for (const state of ["ACTIVE", "CANCELED", "IN_GRACE_PERIOD", "PAUSED", "ON_HOLD", "EXPIRED"]) {
      const active = delta > 0 && ["ACTIVE", "CANCELED", "IN_GRACE_PERIOD"].includes(state);
      assert.equal(summarizePurchase(fixture(state, null, NOW + delta), NOW).state, active ? "premium" : "free");
    }
  }
});
