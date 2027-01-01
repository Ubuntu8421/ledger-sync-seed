const benchmarkDb = db.getSiblingDB("ledger_sync_benchmark");

const collection = benchmarkDb.getCollection(
    "transactions_" + Date.now()
);

const TOTAL = 100000;
const BATCH_SIZE = 1000;

const categories = [
    "SPEND",
    "INCOME",
    "MICRO",
    "TRANSFER"
];

print("=== GENERATING 100,000 TRANSACTIONS ===");

let batch = [];

for (let i = 0; i < TOTAL; i++) {

    const account = String(1000 + (i % 100));
    const month = Math.floor(i / 100) % 12;
    const day = 1 + Math.floor(i / 1200) % 28;

    const category =
        categories[Math.floor(i / 100) % 4];

    const localTime = new Date(
        Date.UTC(2026, month, day, 12, i % 60)
    );

    const instant = new Date(
        localTime.getTime() - 19800000
    );

    batch.push({

        _id: i.toString(16).padStart(64, "0"),

        account_last4: account,

        occurred_at:
            localTime.toISOString().slice(0, 19)
            + "+05:30",

        occurred_epoch: instant,

        direction:
            category === "INCOME" ? "CREDIT" : "DEBIT",

        amount: NumberDecimal(
            ((i % 10000 + 1) / 100).toFixed(2)
        ),

        category: category,

        merchant: "BENCHMARK MERCHANT",

        source_message_ids: ["bench-" + i]
    });

    if (batch.length === BATCH_SIZE) {

        collection.insertMany(batch, { ordered: false });

        batch = [];
    }
}

if (batch.length > 0) {
    collection.insertMany(batch);
}

print("Transactions inserted: " + collection.countDocuments({}));

print("=== CREATING INDEXES ===");

collection.createIndex({
    account_last4: 1,
    occurred_epoch: -1
});

collection.createIndex({
    account_last4: 1,
    category: 1
});

collection.createIndex(
    { source_message_ids: 1 },
    { unique: true }
);

function report(label, explanation) {

    let examined;
    let returned;

    if (explanation.executionStats) {

        examined =
            explanation.executionStats.totalDocsExamined;

        returned =
            explanation.executionStats.nReturned;

    } else if (explanation.stages) {

        const cursor = explanation.stages.find(
            stage => stage.$cursor
        );

        examined =
            cursor.$cursor.executionStats.totalDocsExamined;

        returned =
            explanation.stages[
                explanation.stages.length - 1
            ].nReturned;

    } else {

        throw new Error("Execution statistics unavailable");
    }

    print(label);

    print("Documents examined: " + examined);
    print("Documents returned: " + returned);
    print("");
}

print("=== BENCHMARK RESULTS ===");

report(
    "Q1: Account transactions for one month",
    collection.find({
        account_last4: "1000",

        occurred_epoch: {

            $gte: ISODate("2026-06-30T18:30:00Z"),

            $lt: ISODate("2026-07-31T18:30:00Z")
        }

    })
    .sort({ occurred_epoch: -1 })
    .explain("executionStats")
);

report(
    "Q2: Category totals for an account",

    collection.explain("executionStats").aggregate([
        {
            $match: {
                account_last4: "1000"
            }
        },
        {
            $group: {
                _id: "$category",
                total: { $sum: "$amount" }
            }
        }
    ])
);

report(
    "Q3: Transaction lookup by message ID",

    collection.find({
        source_message_ids: "bench-12345"
    })
    .limit(1)
    .explain("executionStats")
);

print("=== BENCHMARK COMPLETED ===");