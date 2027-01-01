#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")"

echo "==> Compiling ledger pipeline"

rm -rf build/selfcheck
mkdir -p build/selfcheck

javac --release 17 -d build/selfcheck \
    $(find src/main/java -name '*.java' \
    ! -name 'MongoDocumentStore.java' \
    ! -name 'Backfill.java' \
    ! -name 'ConsistencyChecker.java' \
    ! -name 'Task4Main.java')

echo "==> Running ledger verification"

java -cp build/selfcheck \
    in.simplifymoney.ledgersync.SelfCheck "$@"