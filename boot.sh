#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")"

docker compose up -d

for i in {1..60}; do
    if docker exec ledger-mongodb mongosh --quiet \
        --eval 'db.adminCommand({ping:1})' >/dev/null 2>&1; then

        bash ./gradlew run --args="migrate"
        echo "Ledger Sync environment is ready."
        exit 0
    fi

    sleep 2
done

echo "MongoDB failed to start."
exit 1