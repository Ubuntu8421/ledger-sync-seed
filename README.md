# Ledger Sync

Simplify Money — Backend Engineering Internship Assignment

**Candidate:** Mandar More

A Java-based financial transaction processing service that converts bank
SMS and email alerts into a deduplicated, categorized and traceable ledger,
with SQL persistence, reconciliation and migration to MongoDB.

## Technology Stack

- Java 17+
- Gradle 8.10
- H2 and JDBC
- MongoDB 7
- MongoDB Java Sync Driver
- Docker Compose
- JUnit 5

## Getting Started

Prerequisites: JDK 17 or newer, Docker Desktop or Docker Engine with
Docker Compose, and Bash for shell scripts.

Start the environment:

```bash
bash boot.sh
```

For Windows PowerShell:

```powershell
docker compose up -d
.\gradlew.bat run --args="migrate"
```

## Run the Application

```bash
./gradlew run --args="ingest fixtures/corpus-a.jsonl"
./gradlew run --args="report submission"
```

Windows PowerShell:

```powershell
.\gradlew.bat run --args="ingest fixtures/corpus-a.jsonl"
.\gradlew.bat run --args="report submission"
```

Generated files:

- submission/ledger.json
- submission/summary.json
- submission/reconciliation.json

## Architecture

Raw SMS / Email
    -> Format-specific parsers
    -> Transaction normalization
    -> Deduplication
    -> Classification
    -> SQL ledger
    -> Summary and reconciliation reports

Legacy SQL ledger
    -> Backfill
    -> MongoDB
    -> Consistency checker

## Corpus A Results

| Metric | Result |
|---|---:|
| Raw messages | 522 |
| Parsed messages before deduplication | 479 |
| Skipped messages | 43 |
| Duplicate records merged | 223 |
| Unique transactions | 256 |
| Expected transactions | 257 |

### Category Totals

| Category | Amount (INR) |
|---|---:|
| SPEND | 142567.64 |
| INCOME | 142791.16 |
| MICRO | 4443.85 |
| TRANSFER | 62000.00 |

TRANSFER includes both debit and credit legs, rather than net spending.

### Reconciliation

Account 9075 reconciles exactly to the bank closing balance.

Account 4821 contains an unexplained debit of INR 7500.00.

The discrepancy becomes visible on 29 July 2026 at 17:06 IST:

- Expected balance: 35979.05
- Bank-stated balance: 28479.05
- Difference: 7500.00

The corpus checkpoint expects 257 transactions, but only 256 are supported
by the available transaction evidence. I have not inserted a fabricated
transaction to force the totals to match.

## Incident INC-2026-09-11

The original amount parser required two decimal places. Consequently,
a whole-rupee transaction such as Rs.5 was missed, and the subsequent
available balance of Rs.92,213.10 was incorrectly treated as the
transaction amount.

The regular expression was corrected to accept whole-rupee amounts.

A regression test was added in AmountsTest.java. It failed before the
correction and passed afterwards.

The affected pattern was identified in 28 parsed SMS records representing
19 distinct transactions in the supplied corpus.

The historical corrupted legacy row is preserved during backfill because
migration is not equivalent to correcting historical data without evidence.

## MongoDB Document Model

Each transaction document contains:

- _id: deterministic SHA-256 transaction identity
- account_last4
- occurred_at
- occurred_epoch
- direction
- amount: BSON Decimal128
- category
- merchant
- source_message_ids: array of message identifiers

Indexes:

1. Compound index on account_last4 and occurred_epoch descending.
2. Compound index on account_last4 and category.
3. Unique multikey index on source_message_ids.

MongoDB was selected because its document model naturally supports
multiple source messages per transaction, compound indexes and native
query execution statistics. No cloud infrastructure is required.

## SQL-to-MongoDB Backfill

```bash
./gradlew task4
```

Windows:

```powershell
.\gradlew.bat task4
```

Backfill combines duplicate SQL rows and preserves their source evidence.

Deterministic document IDs and upserts make repeated migration safe.

The migration verification runs the backfill twice, exercises the three
document-store access patterns, deliberately modifies a transaction amount,
checks that the discrepancy is detected and restores the original amount.

The final consistency check returned zero discrepancies.

## Performance Benchmark

Tested locally against MongoDB 7 using 100,000 synthetic transactions,
distributed across 100 accounts.

The measurements were obtained using MongoDB explain("executionStats"),
not estimated.

| Access pattern | Documents examined | Documents returned |
|---|---:|---:|
| Account transactions for one month | 83 | 83 |
| Running category totals for an account | 1000 | 4 |
| Transaction lookup by source message ID | 1 | 1 |

The category aggregation processes the selected account's complete
transaction history and returns four grouped category totals.

Reproduce:

```bash
docker cp benchmark.js ledger-mongodb:/tmp/benchmark.js
docker exec ledger-mongodb mongosh --quiet --file /tmp/benchmark.js
```

Benchmark data is stored separately from the migrated legacy ledger.

## Decision Log

| # | Decision | Alternative considered and reason |
|---|---|---|
| 1 | Plain Java | Avoided Spring Boot because the assignment is a focused batch-processing service. |
| 2 | BigDecimal and Decimal128 | Floating-point arithmetic risks rounding errors in monetary amounts. |
| 3 | Format-specific parsers | A single generic regex can confuse amounts, balances and unrelated messages. |
| 4 | Normalize timestamps to IST | Using arrival timestamps or discarding timezone offsets can prevent correct deduplication. |
| 5 | Merge source evidence | Deduplicating only by message ID misses transactions reported through different channels. |
| 6 | Match transfer legs conservatively | Classifying every IMPS or NEFT transaction as an internal transfer would be unsafe. |
| 7 | Report the INR 7500 discrepancy | Rejected inserting an unsupported debit merely to satisfy the fixture totals. |
| 8 | MongoDB instead of DynamoDB | Chose straightforward local document queries and measurable execution plans. |
| 9 | Deterministic IDs and upserts | Plain inserts would create duplicates when backfill is retried. |
| 10 | Field-level consistency checks | Matching row counts alone cannot detect corrupted amounts or categories. |

## AI Disclosure

ChatGPT assisted with code generation, debugging, test design,
architecture decisions and documentation.

I applied the changes incrementally, ran the commands locally,
examined the generated reports and checked the results against the
fixture checkpoints.

One incorrect AI-assisted modification omitted the filename variable
inside the SQL migration loop:

```java
for (Path f : files) {
    if (!includeSeed && name.equals("V2__seed.sql")) {
        continue;
    }
}
```

This produced four Java compilation errors because name was undefined.
After inspecting the compiler output with AI assistance, I corrected it:

```java
for (Path f : files) {
    String name = f.getFileName().toString();
    if (!includeSeed && name.equals("V2__seed.sql")) {
        continue;
    }
}
```

The subsequent build and database migration succeeded.

## Testing

```bash
./verify.sh
./gradlew test
./gradlew selfCheck
./gradlew task4
```

Task 4 requires MongoDB to be running.

## Known Limitations and Unfinished Work

- Corpus A contains an unresolved INR 7500 balance discrepancy.
- Transaction identity is heuristic; identical legitimate transactions
  with matching timestamps, merchants and amounts could be merged.
- Parser coverage is based on the observed bank alert formats.
- Backfill retry safety is implemented, but explicit interruption and
  recovery testing has not been completed.
- Concurrent ingestion and multi-process ledger updates require
  additional transaction coordination.
- MongoDB is configured for local development, not production security.
- The complete ingestion pipeline still writes to SQL; MongoDB currently
  supports legacy backfill and the three required document queries.

## Author

Mandar More