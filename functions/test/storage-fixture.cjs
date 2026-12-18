// Checks synthetic Storage entries against their corresponding Firestore message IDs.
// Run only against the demo Emulator Suite. No real bucket can be selected.
const assert = require("node:assert/strict");
const { initializeApp, deleteApp } = require("firebase-admin/app");
const { getFirestore } = require("firebase-admin/firestore");
const { getStorage } = require("firebase-admin/storage");

const projectId = "demo-crux-p02";
const storageBucket = projectId + ".appspot.com";
const local = /^127\.0\.0\.1:\d+$/;

async function findUnreferenced(db, bucket) {
  const [objects] = await bucket.getFiles({ prefix: "uploads/" });
  const unreferenced = [];
  for (const object of objects) {
    const match = /^uploads\/([^/]+)\/([^/]+)\/([a-f0-9-]{36})\.[a-z0-9]+$/.exec(object.name);
    if (match == null) continue;
    const [, uid, chat, id] = match;
    const message = await db.doc("users/" + uid + "/chats/" + chat + "/messages/" + id).get();
    if (!message.exists) unreferenced.push(object.name);
  }
  return unreferenced;
}

async function check() {
  assert.match(process.env.FIRESTORE_EMULATOR_HOST ?? "", local);
  assert.match(process.env.STORAGE_EMULATOR_HOST ?? "", /^http:\/\/127\.0\.0\.1:\d+$/);
  const app = initializeApp({ projectId, storageBucket });
  const db = getFirestore(app);
  const bucket = getStorage(app).bucket();
  const owner = "local-storage-fixture";
  const chat = "chat-example";
  const linked = "11111111-1111-4111-8111-111111111111";
  const orphan = "22222222-2222-4222-8222-222222222222";
  const prefix = "uploads/" + owner + "/" + chat + "/";
  const message = db.doc("users/" + owner + "/chats/" + chat + "/messages/" + linked);
  try {
    await bucket.file(prefix + linked + ".txt").save("linked", { resumable: false });
    await bucket.file(prefix + orphan + ".txt").save("staged", { resumable: false });
    await message.set({ content: "Synthetic fixture" });
    const found = await findUnreferenced(db, bucket);
    assert.deepEqual(found.filter((path) => path.startsWith(prefix)), [prefix + orphan + ".txt"]);
    console.info("Storage fixture found one unreferenced attachment");
  } finally {
    await Promise.all([
      bucket.file(prefix + orphan + ".txt").delete({ ignoreNotFound: true }),
      bucket.file(prefix + linked + ".txt").delete({ ignoreNotFound: true }),
      message.delete(),
    ]);
    await deleteApp(app);
  }
}

if (require.main === module) check().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
