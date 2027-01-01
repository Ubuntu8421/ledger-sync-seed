package in.simplifymoney.ledgersync.store;

import in.simplifymoney.ledgersync.model.NormalizedTxn;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

public final class Backfill {

    private final SqlLedgerStore source;
    private final DocumentStore target;

    public Backfill(SqlLedgerStore source, DocumentStore target) {
        this.source = source;
        this.target = target;
    }

    public Result run() {

        List<NormalizedTxn> rows = source.all();

        Map<String, NormalizedTxn> unique = canonicalize(rows);

        long written = 0;

        for (NormalizedTxn transaction : unique.values()) {

            target.save(transaction);

            written++;
        }

        return new Result(
                rows.size(),
                written,
                rows.size() - unique.size()
        );
    }

    static Map<String, NormalizedTxn> canonicalize(
            List<NormalizedTxn> transactions) {

        Map<String, NormalizedTxn> unique =
                new LinkedHashMap<>();

        for (NormalizedTxn t : transactions) {

            String id = MongoDocumentStore.transactionId(t);

            unique.merge(id, t, Backfill::merge);
        }

        return unique;
    }

    private static NormalizedTxn merge(
            NormalizedTxn first,
            NormalizedTxn second) {

        if (first.category() != second.category()) {

            throw new IllegalStateException(
                    "Conflicting categories for transaction "
                            + MongoDocumentStore.transactionId(first)
            );
        }

        TreeSet<String> evidence = new TreeSet<>();

        evidence.addAll(first.sourceMessageIds());
        evidence.addAll(second.sourceMessageIds());

        return new NormalizedTxn(
                first.accountLast4(),
                first.occurredAt(),
                first.direction(),
                first.amount(),
                first.category(),
                first.merchant(),
                new ArrayList<>(evidence)
        );
    }

    public record Result(
            long read,
            long written,
            long skipped
    ) {}
}