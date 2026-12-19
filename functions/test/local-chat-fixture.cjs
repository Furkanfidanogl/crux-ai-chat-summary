// Local Android regression fixture. All requests and replies are synthetic.
const http = require("node:http");
const net = require("node:net");
const assert = require("node:assert/strict");
const firestorePort = process.env.FIRESTORE_EMULATOR_HOST === "127.0.0.1:8181" ? 8181 : 8080;
const reconnect = new Map();
const firestoreSockets = new Set();
let blockedBy = null;
let premiumBy = null;
let usageBlockedBy = null;
let emptyBy = null;

// The Android SDK can open a transaction RPC after disableNetwork(). Cut the
// independent loopback transport so the reconnect regression cannot commit early.
const firestoreProxy = net.createServer(client => {
  if (blockedBy) {
    client.destroy();
    return;
  }
  const upstream = net.connect(firestorePort, "127.0.0.1");
  firestoreSockets.add(client);
  client.pipe(upstream).pipe(client);
  client.on("error", () => upstream.destroy());
  upstream.on("error", () => client.destroy());
  client.on("close", () => {
    firestoreSockets.delete(client);
    upstream.destroy();
  });
  upstream.on("close", () => client.destroy());
});
firestoreProxy.listen(18080, "127.0.0.1");

// Bind the admin SDK exclusively to the local demo before accepting requests.
assert.equal(process.env.FIREBASE_AUTH_EMULATOR_HOST, "127.0.0.1:9099");
assert.equal(process.env.FIRESTORE_EMULATOR_HOST, "127.0.0.1:" + firestorePort);
assert.equal(process.env.STORAGE_EMULATOR_HOST, "http://127.0.0.1:9199");
const app = require("firebase-admin/app").initializeApp({
  projectId: "demo-crux-p02", storageBucket: "demo-crux-p02.appspot.com",
}, "local-chat-fixture");
const auth = require("firebase-admin/auth").getAuth(app);

async function identifyDemoUser(authorization) {
  const bearer = /^Bearer (\S+)$/.exec(authorization || "");
  try {
    return await auth.verifyIdToken(bearer?.[1] ?? "");
  } catch {
    return null;
  }
}

const fixture = http.createServer(async (request, response) => {
  // Identify the caller before routing. Only synthetic controls can run without a user.
  const token = await identifyDemoUser(request.headers.authorization);
  if (request.headers.host !== "127.0.0.1:5001" || request.headers.origin) {
    response.writeHead(403).end();
    return;
  }
  const control = /^\/fixture\/([0-9a-f-]{36})\/(status|release|calls|disconnect|connect|usage-offline|usage-online|usage-premium|usage-empty)$/.exec(request.url);
  if (control) {
    const [, scenario, action] = control;
    const state = reconnect.get(scenario);
    if (action === "usage-premium" && request.method === "POST") {
      premiumBy = scenario;
      response.end("premium");
      return;
    }
    if (action === "usage-empty" && request.method === "POST") {
      emptyBy = scenario;
      response.end("empty");
      return;
    }
    if (action === "usage-offline" && request.method === "POST") {
      usageBlockedBy = scenario;
      response.end("offline");
      return;
    }
    if (action === "usage-online" && request.method === "POST") {
      if (premiumBy === scenario) premiumBy = null;
      if (emptyBy === scenario) emptyBy = null;
      if (usageBlockedBy === scenario) usageBlockedBy = null;
      response.end("online");
      return;
    }
    if (action === "disconnect" && request.method === "POST" && state?.release && blockedBy == null) {
      blockedBy = scenario;
      for (const socket of firestoreSockets) socket.destroy();
      response.end("offline");
      return;
    }
    if (action === "connect" && request.method === "POST" && blockedBy === scenario) {
      blockedBy = null;
      response.end("online");
      return;
    }
    if (action === "release" && request.method === "POST" && state?.release) {
      state.release();
      state.release = null;
    }
    response.end(action === "calls" ? String(state?.calls ?? 0)
      : state == null ? "waiting" : state.release ? "awaiting" : "released");
    return;
  }
  const send = (status, body) => {
    response.writeHead(status, { "Content-Type": "application/json" });
    response.end(JSON.stringify(body));
  };
  if (!token?.uid) {
    send(401, { error: { status: "UNAUTHENTICATED" } });
    return;
  }
  if (request.method === "POST" && ["/demo-crux-p02/us-central1/getCruxUsage", "/demo-crux-p02/us-central1/cruxUsageV3"].includes(request.url)) {
    if (usageBlockedBy != null) {
      send(503, { error: { status: "UNAVAILABLE" } });
      return;
    }
    send(200, { data: { plan: premiumBy ? "premium" : "free", remaining: premiumBy ? 29 : emptyBy ? 0 : 10, limit: premiumBy ? 30 : 10, freeLimit: 10, premiumLimit: 30,
        summaries: 0, savedMinutes: 0 } });
    return;
  }
  if (request.method === "POST" && request.url === "/demo-crux-p02/us-central1/deleteCruxAccount") {
    try {
      let body = "";
      for await (const chunk of request) {
        body += chunk;
        if (body.length > 2048) throw new Error("Fixture size");
      }
      const data = await require("../account-deletion").deleteAccount({
        auth: { uid: token.uid, token }, data: JSON.parse(body).data,
      }, { db: require("firebase-admin/firestore").getFirestore(app), auth, bucket: require("firebase-admin/storage").getStorage(app).bucket() });
      send(200, { data });
    } catch { send(503, { error: { status: "UNAVAILABLE", message: "Local cleanup failed" } }); }
    return;
  }
  if (request.method !== "POST" || !["/demo-crux-p02/us-central1/processGemini", "/demo-crux-p02/us-central1/cruxChatV3"].includes(request.url)) {
    console.warn("Local fixture received an unexpected route");
    send(404, { error: { status: "NOT_FOUND", message: "Unknown local endpoint" } });
    return;
  }
  console.info("Local chat request received");
  try {
    let body = "";
    for await (const chunk of request) {
      body += chunk;
      if (body.length > 300_000) throw new Error("Fixture input is too large");
    }
    const { data } = JSON.parse(body);
    assert.match(data.requestId, /^[a-f0-9-]{36}$/);
    if (data.text === "Follow-up") {
      assert.deepEqual(data.history.map((item) => item.text), ["Earlier reply", "First message", "Local answer"]);
    }
    if (data.text === "Long history") {
      assert.equal(data.history.length, 64);
      assert.equal(data.history[0].text, "Older 8");
      assert.equal(data.history.at(-1).text, "Older 71");
      assert.match(data.memory, /Assistant: Older 7/);
    }
    if (data.text?.endsWith("Mixed sources")) {
      assert.match(data.text, /^There are 3 separate sources/);
      assert.equal(data.attachments.length, 3);
      assert.equal(data.attachments[0].mediaType, "DOC");
      assert.equal(data.attachments[1].text, "ALPHAMARKER");
      assert.equal(data.attachments[2].text, "BETAMARKER");
    }
    if (data.text === "Evet") {
      const excerpts = data.history.map(item => item.text).join("\n");
      assert.match(excerpts, /PDFMARKER[\s\S]*ALPHAMARKER[\s\S]*BETAMARKER/);
      assert.doesNotMatch(excerpts, /uploads\//);
      assert.equal(data.attachments, undefined);
      assert.equal(data.mediaUrl, undefined);
    }
    if (data.text?.endsWith("Three documents")) {
      assert.equal(data.attachments.length, 3);
      assert.equal(new Set(data.attachments.map(part => part.mediaUrl)).size, 3);
      assert.ok(data.attachments.every(part => part.mediaType === "DOC"));
      assert.equal(data.mediaUrl, undefined);
    }
    if (data.text === "Summarize file") {
      assert.equal(data.mediaType, "DOC");
      const url = new URL(data.mediaUrl);
      assert.equal(url.hostname, "127.0.0.1");
      assert.match(decodeURIComponent(url.pathname), /\/o\/uploads\/[^/]+\/chat_[a-f0-9-]{36}\/[a-f0-9-]{36}[.]txt$/);
    }
    if (typeof data.text === "string" && /^(Reconnect|Delayed reply) [0-9a-f-]{36}$/.test(data.text)) {
      const scenario = data.text.slice(-36);
      const previous = reconnect.get(scenario);
      if (previous) {
        previous.calls++;
        assert.fail("A save retry called Functions again");
      }
      await new Promise((resolve, reject) => {
        const timer = setTimeout(() => {
          reconnect.delete(scenario);
          reject(new Error("Reconnect fixture was not released."));
        }, 45_000);
        reconnect.set(scenario, { calls: 1, release: () => { clearTimeout(timer); resolve(); } });
      });
    }
    if (data.text === "Plan a day by the sea") {
      await new Promise(resolve => setTimeout(resolve, 1800));
      const response = "Start at the old ferry terminal around nine. Pick a table by the window and watch the fishing boats come in.\n\nTake the coastal path to the lighthouse, then stop for lunch in the harbour. The little beach below the harbour wall is quiet in the afternoon.\n\nOn the way back, pick up two pastries for the ferry. Sit outside if the wind drops. The last crossing leaves just before sunset.";
      send(200, { data: { response, modelVersion: "fixture-model" } });
      return;
    }
    if (data.text === "Empty reply") {
      send(500, { error: { status: "INTERNAL", message: "EMPTY_RESPONSE" } });
      return;
    }
    send(200, { data: { response: "Local answer", modelVersion: "fixture-model" } });
  } catch (error) {
    console.error("Local chat assertion failed:", error.message);
    send(400, { error: { status: "INVALID_ARGUMENT", message: "Fixture assertion failed" } });
  }
});

fixture.listen(5001, "127.0.0.1");
