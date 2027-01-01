package in.simplifymoney.ledgersync.ingest;

import in.simplifymoney.ledgersync.json.Json;
import in.simplifymoney.ledgersync.model.Category;
import in.simplifymoney.ledgersync.model.Direction;
import in.simplifymoney.ledgersync.model.NormalizedTxn;
import in.simplifymoney.ledgersync.model.RawMessage;
import in.simplifymoney.ledgersync.parse.ParsedTxn;
import in.simplifymoney.ledgersync.parse.Parsers;
import in.simplifymoney.ledgersync.store.LedgerStore;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Reads raw bank messages, normalizes transactions and removes
 * duplicates while preserving their original source message IDs.
 */
public final class IngestService {

    private final Parsers parsers;
    private final LedgerStore store;

    public IngestService(Parsers parsers, LedgerStore store) {
        this.parsers = parsers;
        this.store = store;
    }

    public Stats ingestFile(Path corpus) throws IOException {
        List<RawMessage> messages = readCorpus(corpus);

        // Include previously imported transactions to support repeated imports.
        List<NormalizedTxn> transactions =
                new ArrayList<>(store.all());

        int skipped = 0;

        for (RawMessage message : messages) {
            Optional<ParsedTxn> parsed = parsers.parse(message);

            if (parsed.isEmpty()) {
                skipped++;
                continue;
            }

            transactions.add(toTransaction(parsed.get()));
        }

        List<NormalizedTxn> unique =
        TransactionClassifier.classify(
                deduplicate(transactions)
        );

        store.replaceAll(unique);

        return new Stats(messages.size(), unique.size(), skipped);
    }

    public static List<RawMessage> readCorpus(Path corpus)
            throws IOException {

        List<RawMessage> out = new ArrayList<>();

        try (Stream<String> lines = Files.lines(corpus)) {
            for (String line :
                    (Iterable<String>) lines.filter(s -> !s.isBlank())::iterator) {

                Map<String, Object> o = Json.parseObject(line);

                out.add(new RawMessage(
                        (String) o.get("message_id"),
                        (String) o.get("channel"),
                        (String) o.get("sender"),
                        OffsetDateTime.parse((String) o.get("received_at")),
                        (String) o.get("device_id"),
                        (String) o.get("body")
                ));
            }
        }

        return out;
    }

    private NormalizedTxn toTransaction(ParsedTxn p) {
        Category category = p.direction() == Direction.DEBIT
                ? Category.SPEND
                : Category.INCOME;

        return new NormalizedTxn(
                p.accountLast4(),
                p.occurredAt(),
                p.direction(),
                p.amount(),
                category,
                p.merchant(),
                List.of(p.sourceMessageId())
        );
    }

    /**
     * Groups messages representing the same transaction using
     * account, timestamp, direction, amount and merchant.
     */
    public static List<NormalizedTxn> deduplicate(
            List<NormalizedTxn> transactions) {

        Map<TransactionKey, NormalizedTxn> unique =
                new LinkedHashMap<>();

        for (NormalizedTxn txn : transactions) {

            TransactionKey key = new TransactionKey(
                    txn.accountLast4(),
                    txn.occurredAt().toInstant(),
                    txn.direction(),
                    txn.amount(),
                    txn.merchant().trim()
                            .replaceAll("\\s+", " ")
                            .toUpperCase(Locale.ROOT)
            );

            unique.merge(key, txn, IngestService::mergeTransactions);
        }

        return unique.values().stream()
                .sorted(Comparator
                        .comparing(NormalizedTxn::occurredAt)
                        .thenComparing(NormalizedTxn::accountLast4)
                        .thenComparing(NormalizedTxn::direction)
                        .thenComparing(NormalizedTxn::amount)
                        .thenComparing(NormalizedTxn::merchant))
                .toList();
    }

    /**
     * Combines the evidence from duplicate transaction records.
     */
    private static NormalizedTxn mergeTransactions(
            NormalizedTxn first, NormalizedTxn second) {

        TreeSet<String> sourceIds =
                new TreeSet<>(first.sourceMessageIds());

        sourceIds.addAll(second.sourceMessageIds());

        return new NormalizedTxn(
                first.accountLast4(),
                first.occurredAt(),
                first.direction(),
                first.amount(),
                first.category(),
                first.merchant(),
                new ArrayList<>(sourceIds)
        );
    }

    private record TransactionKey(
            String account,
            Instant occurredAt,
            Direction direction,
            BigDecimal amount,
            String merchant
    ) {}

    public record Stats(
            int messagesRead,
            int transactionsWritten,
            int messagesSkipped
    ) {}
}