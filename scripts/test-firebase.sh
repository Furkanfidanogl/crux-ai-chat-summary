#!/bin/sh
set -eu
umask 077
cd "$(dirname "$0")/.."

# The Storage emulator clears its blob directory at shutdown. Keep it separate
# from the temporary files of every other emulator on the same machine.
scratch=$(mktemp -d "${TMPDIR:-/tmp}/crux-emulators.XXXXXXXX")
trap 'rm -rf -- "$scratch"' EXIT
export TMPDIR="$scratch"
firebase emulators:exec --config firebase.local.json --project demo-crux-p02 \
  --only auth,firestore,storage \
  'cd functions && STORAGE_EMULATOR_HOST=http://127.0.0.1:9199 node --test test/*.test.cjs'
