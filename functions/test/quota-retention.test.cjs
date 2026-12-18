const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const quota = require("../quota");
const { memoryFirestore } = require("./memory-firestore.cjs");

// A TTL field applies to every collection with this ID, even below unrelated parents.
// Catch literal schema changes at review time. External writers need a separate live check.
test("reserve requests and days collection IDs for the quota writer", () => {
  const root = path.resolve(__dirname, "..");
  const reserved = /(?:collection(?:Group)?\s*\(\s*["'`]|\/)(?:requests|days)(?:["'`]|\/)/;
  const sources = fs.readdirSync(root).filter(f => f.endsWith(".js") && f !== "quota.js");
  for (const name of sources) {
    assert.doesNotMatch(fs.readFileSync(path.join(root, name), "utf8"), reserved, name);
  }
  const writer = fs.readFileSync(path.join(root, "quota.js"), "utf8");
  assert.equal(writer.match(/\.collection\(["'](?:requests|days)["']\)/g)?.length, 2);
  const android = path.resolve(root, "../app/src/main/java/com/furkanfidanoglu/cruxaisummarize");
  if (fs.existsSync(android)) {
    for (const name of fs.readdirSync(android, { recursive: true }).filter(f => /\.(java|kt)$/.test(f))) {
      const code = fs.readFileSync(path.join(android, name), "utf8");
      if (/FirebaseFirestore|\.collection\(|\.document\(/.test(code)) assert.doesNotMatch(code, reserved, name);
    }
  }
});

test("only the intended per-user documents expire, after exactly 48 hours", async () => {
  const db = memoryFirestore();
  const now = Date.UTC(2026, 11, 17, 23, 59);
  const uid = "synthetic";
  const note = "users/synthetic/private/context";
  db.docs.set(note, { note: "private" });
  const request = quota.requestIdentity("0288f295-9711-4008-ade4-799271340ae9", ["temporary"]);
  request.temporary = true;
  const reservation = await quota.reserve(db, uid, request, async () => {}, now);
  await quota.settle(db, uid, reservation, "private answer", 1, "test-model");
  const records = [...db.docs].filter(([, data]) => data.expiresAt instanceof Date);
  assert.deepEqual(records.map(([key]) => key).sort(), [
    "cruxQuota/synthetic/days/" + quota.dayKey(now), "cruxQuota/synthetic/requests/" + request.id,
  ]);
  for (const [, data] of records) {
    assert.equal(data.expiresAt.getTime() - now, 48 * 3600 * 1000);
    assert.doesNotMatch(JSON.stringify(data), /private answer|test-model/);
  }
  assert.deepEqual(db.docs.get(note), { note: "private" });
});
