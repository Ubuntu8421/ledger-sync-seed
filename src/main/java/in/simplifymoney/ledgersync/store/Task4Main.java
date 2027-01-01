package in.simplifymoney.ledgersync.store;

import com.mongodb.client.MongoClients;
import com.mongodb.client.model.Updates;

import org.bson.Document;
import org.bson.types.Decimal128;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.YearMonth;

import static com.mongodb.client.model.Filters.eq;

public final class Task4Main {

    public static void main(String[] args) {

        try (
                SqlLedgerStore sql =
                        new SqlLedgerStore(
                                Path.of("data", "ledger"));

                MongoDocumentStore mongo =
                        new MongoDocumentStore()
        ) {

            sql.migrate(Path.of("db", "migration"));

            Backfill backfill = new Backfill(sql, mongo);

            ConsistencyChecker checker =
                    new ConsistencyChecker(sql, mongo);

            System.out.println("\n=== FIRST BACKFILL ===");

            System.out.println(backfill.run());

            long firstCount = mongo.count();

            System.out.println(
                    "MongoDB transactions: " + firstCount);

            System.out.println("\n=== SECOND BACKFILL ===");

            System.out.println(backfill.run());

            long secondCount = mongo.count();

            System.out.println(
                    "MongoDB transactions: " + secondCount);

            if (firstCount != secondCount) {

                throw new IllegalStateException(
                        "Idempotency check failed");
            }

            System.out.println(
                    "Idempotency check: PASS");

            System.out.println("\n=== CONSISTENCY CHECK ===");

            var differences = checker.check();

            System.out.println(
                    "Differences: " + differences.size());

            differences.forEach(System.out::println);

            if (!differences.isEmpty()) {

                throw new IllegalStateException(
                        "Initial consistency check failed");
            }

            System.out.println("\n=== ACCESS PATTERNS ===");

            System.out.println(
                    "Q1: Account 4821, June 2026");

            mongo.forAccountMonth(
                    "4821",
                    YearMonth.of(2026, 6)
            ).forEach(System.out::println);

            System.out.println(
                    "Q2: Category totals for 4821");

            System.out.println(
                    mongo.categoryTotals("4821"));

            System.out.println(
                    "Q3: Lookup m-legacy-0001");

            System.out.println(
                    mongo.byMessageId("m-legacy-0001"));

            System.out.println(
                    "\n=== TAMPER DETECTION TEST ===");

            testTamper(checker);

            System.out.println(
                    "\n=== FINAL CONSISTENCY CHECK ===");

            var finalDifferences = checker.check();

            System.out.println(
                    "Differences: "
                            + finalDifferences.size());

            if (!finalDifferences.isEmpty()) {

                throw new IllegalStateException(
                        "Final consistency check failed");
            }

            System.out.println(
                    "\nTASK 4 MIGRATION CHECKS PASSED");
        }
    }

    private static void testTamper(
            ConsistencyChecker checker) {

        try (var client = MongoClients.create(
                "mongodb://127.0.0.1:27017")) {

            var collection = client
                    .getDatabase("ledger_sync")
                    .getCollection("transactions");

            Document original = collection.find(
                    eq("source_message_ids",
                            "m-legacy-0001"))
                    .first();

            if (original == null) {

                throw new IllegalStateException(
                        "Test transaction not found");
            }

            Object id = original.get("_id");

            Decimal128 oldAmount = original.get(
                    "amount", Decimal128.class);

            try {

                collection.updateOne(
                        eq("_id", id),
                        Updates.set(
                                "amount",
                                new Decimal128(
                                        new BigDecimal("9999.99"))
                        )
                );

                var differences = checker.check();

                differences.forEach(System.out::println);

                boolean detected = differences.stream()
                        .anyMatch(d ->
                                d.what().endsWith(".amount"));

                if (!detected) {

                    throw new IllegalStateException(
                            "Tampering was not detected");
                }

                System.out.println(
                        "Tamper detection: PASS");

            } finally {

                collection.updateOne(
                        eq("_id", id),
                        Updates.set("amount", oldAmount)
                );

                System.out.println(
                        "Original amount restored");
            }
        }
    }
}