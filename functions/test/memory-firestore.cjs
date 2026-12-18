function memoryFirestore() {
  const docs = new Map();
  let pending = Promise.resolve();
  const snapshot = (ref) => ({ data: () => docs.get(ref.path) });
  const getAll = async (...refs) => refs.map(snapshot);
  const collection = (prefix) => ({
    doc(id) {
      const path = prefix + "/" + id;
      return {
        path,
        collection: (child) => collection(path + "/" + child),
        get: async () => snapshot({ path }),
      };
    },
  });
  return {
    docs, getAll, collection,
    runTransaction(work) {
      const result = pending.then(async () => {
        const writes = [];
        const value = await work({
          getAll,
          get: async (ref) => snapshot(ref),
          set: (ref, data) => writes.push(() => docs.set(ref.path, data)),
          update: (ref, data) => writes.push(() => docs.set(ref.path, { ...docs.get(ref.path), ...data })),
        });
        for (const commit of writes) commit();
        return value;
      });
      pending = result.catch(() => {});
      return result;
    },
  };
}

module.exports = { memoryFirestore };
