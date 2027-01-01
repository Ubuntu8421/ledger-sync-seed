package in.simplifymoney.ledgersync.store;

import in.simplifymoney.ledgersync.model.NormalizedTxn;

import java.time.YearMonth;
import java.util.*;

public final class ConsistencyChecker {

    private final SqlLedgerStore sql;
    private final DocumentStore documents;

    public ConsistencyChecker(
            SqlLedgerStore sql,
            DocumentStore documents) {

        this.sql = sql;
        this.documents = documents;
    }

    public List<Divergence> check() {

        List<Divergence> differences = new ArrayList<>();

        Map<String, NormalizedTxn> expected =
                Backfill.canonicalize(sql.all());

        List<NormalizedTxn> remaining =
                new ArrayList<>(readDocuments(expected.values()));

        for (NormalizedTxn original : expected.values()) {

            NormalizedTxn actual = findMatch(
                    original,
                    remaining
            );

            String reference =
                    original.accountLast4()
                            + "/"
                            + original.sourceMessageIds();

            if (actual == null) {

                differences.add(new Divergence(
                        reference + ": missing transaction",
                        original.toString(),
                        "MISSING"
                ));

                continue;
            }

            remaining.remove(actual);

            compare(
                    differences,
                    reference + ".account",
                    original.accountLast4(),
                    actual.accountLast4()
            );

            compare(
                    differences,
                    reference + ".occurred_at",
                    original.occurredAt().toInstant(),
                    actual.occurredAt().toInstant()
            );

            compare(
                    differences,
                    reference + ".direction",
                    original.direction(),
                    actual.direction()
            );

            compare(
                    differences,
                    reference + ".amount",
                    original.amount(),
                    actual.amount()
            );

            compare(
                    differences,
                    reference + ".category",
                    original.category(),
                    actual.category()
            );

            compare(
                    differences,
                    reference + ".merchant",
                    original.merchant(),
                    actual.merchant()
            );

            compare(
                    differences,
                    reference + ".source_message_ids",
                    new TreeSet<>(original.sourceMessageIds()),
                    new TreeSet<>(actual.sourceMessageIds())
            );
        }

        for (NormalizedTxn extra : remaining) {

            differences.add(new Divergence(
                    "Unexpected document: "
                            + extra.sourceMessageIds(),
                    "MISSING",
                    extra.toString()
            ));
        }

        return differences;
    }

    private List<NormalizedTxn> readDocuments(
            Collection<NormalizedTxn> expected) {

        try {

            return documents.all();

        } catch (UnsupportedOperationException e) {

            Set<NormalizedTxn> result = new LinkedHashSet<>();

            for (NormalizedTxn t : expected) {

                result.addAll(
                        documents.forAccountMonth(
                                t.accountLast4(),
                                YearMonth.from(t.occurredAt())
                        )
                );

                for (String id : t.sourceMessageIds()) {

                    documents.byMessageId(id)
                            .ifPresent(result::add);
                }
            }

            return new ArrayList<>(result);
        }
    }

    private NormalizedTxn findMatch(
            NormalizedTxn expected,
            List<NormalizedTxn> candidates) {

        String expectedId =
                MongoDocumentStore.transactionId(expected);

        for (NormalizedTxn actual : candidates) {

            if (MongoDocumentStore.transactionId(actual)
                    .equals(expectedId)) {

                return actual;
            }
        }

        for (NormalizedTxn actual : candidates) {

            if (!Collections.disjoint(
                    expected.sourceMessageIds(),
                    actual.sourceMessageIds())) {

                return actual;
            }
        }

        return null;
    }

    private void compare(
            List<Divergence> differences,
            String field,
            Object expected,
            Object actual) {

        if (!Objects.equals(expected, actual)) {

            differences.add(new Divergence(
                    field,
                    String.valueOf(expected),
                    String.valueOf(actual)
            ));
        }
    }

    public record Divergence(
            String what,
            String inSql,
            String inDocuments
    ) {}
}