package in.simplifymoney.ledgersync.store;

import in.simplifymoney.ledgersync.model.NormalizedTxn;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class InMemoryLedgerStore implements LedgerStore {

    private final List<NormalizedTxn> rows = new ArrayList<>();

    @Override
    public void save(NormalizedTxn txn) {
        rows.add(txn);
    }

    @Override
    public List<NormalizedTxn> all() {
        return Collections.unmodifiableList(rows);
    }

    @Override
    public long count() {
        return rows.size();
    }

    @Override
    public void replaceAll(List<NormalizedTxn> transactions) {
        List<NormalizedTxn> replacement =
                new ArrayList<>(transactions);

        rows.clear();
        rows.addAll(replacement);
    }
}