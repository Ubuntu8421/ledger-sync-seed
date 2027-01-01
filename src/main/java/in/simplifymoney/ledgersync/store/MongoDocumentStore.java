package in.simplifymoney.ledgersync.store;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.*;

import in.simplifymoney.ledgersync.model.Category;
import in.simplifymoney.ledgersync.model.Direction;
import in.simplifymoney.ledgersync.model.NormalizedTxn;

import org.bson.Document;
import org.bson.types.Decimal128;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.*;

import static com.mongodb.client.model.Filters.*;

public final class MongoDocumentStore
        implements DocumentStore, AutoCloseable {

    private static final ZoneOffset IST =
            ZoneOffset.ofHoursMinutes(5, 30);

    private final MongoClient client;
    private final MongoCollection<Document> collection;

    public MongoDocumentStore() {
        this("mongodb://127.0.0.1:27017", "ledger_sync");
    }

    public MongoDocumentStore(String uri, String database) {

        client = MongoClients.create(uri);

        collection = client
                .getDatabase(database)
                .getCollection("transactions");

        createIndexes();
    }

    private void createIndexes() {

        collection.createIndex(
                Indexes.compoundIndex(
                        Indexes.ascending("account_last4"),
                        Indexes.descending("occurred_epoch")
                )
        );

        collection.createIndex(
                Indexes.compoundIndex(
                        Indexes.ascending("account_last4"),
                        Indexes.ascending("category")
                )
        );

        collection.createIndex(
                Indexes.ascending("source_message_ids"),
                new IndexOptions().unique(true)
        );
    }

    static String transactionId(NormalizedTxn t) {

        String merchant = t.merchant()
                .trim()
                .replaceAll("\\s+", " ")
                .toUpperCase(Locale.ROOT);

        String key = t.accountLast4() + "|"
                + t.occurredAt().toInstant() + "|"
                + t.direction() + "|"
                + t.amount().toPlainString() + "|"
                + merchant;

        try {
            byte[] hash = MessageDigest
                    .getInstance("SHA-256")
                    .digest(key.getBytes(StandardCharsets.UTF_8));

            return HexFormat.of().formatHex(hash);

        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void save(NormalizedTxn t) {

        collection.updateOne(
                eq("_id", transactionId(t)),

                Updates.combine(
                        Updates.set(
                                "account_last4", t.accountLast4()),

                        Updates.set(
                                "occurred_at",
                                t.occurredAt()
                                        .withOffsetSameInstant(IST)
                                        .toString()),

                        Updates.set(
                                "occurred_epoch",
                                Date.from(t.occurredAt().toInstant())),

                        Updates.set(
                                "direction", t.direction().name()),

                        Updates.set(
                                "amount", new Decimal128(t.amount())),

                        Updates.set(
                                "category", t.category().name()),

                        Updates.set(
                                "merchant", t.merchant()),

                        Updates.addEachToSet(
                                "source_message_ids",
                                t.sourceMessageIds())
                ),

                new UpdateOptions().upsert(true)
        );
    }

    @Override
    public List<NormalizedTxn> forAccountMonth(
            String accountLast4, YearMonth month) {

        Date start = Date.from(
                month.atDay(1)
                        .atStartOfDay()
                        .toInstant(IST));

        Date end = Date.from(
                month.plusMonths(1)
                        .atDay(1)
                        .atStartOfDay()
                        .toInstant(IST));

        List<NormalizedTxn> result = new ArrayList<>();

        for (Document d : collection.find(
                and(
                        eq("account_last4", accountLast4),
                        gte("occurred_epoch", start),
                        lt("occurred_epoch", end)
                ))
                .sort(Sorts.descending("occurred_epoch"))) {

            result.add(fromDocument(d));
        }

        return result;
    }

    @Override
    public Map<Category, BigDecimal> categoryTotals(
            String accountLast4) {

        Map<Category, BigDecimal> totals =
                new EnumMap<>(Category.class);

        for (Category c : Category.values()) {
            totals.put(c, BigDecimal.ZERO.setScale(2));
        }

        List<Document> pipeline = List.of(

                new Document("$match",
                        new Document(
                                "account_last4", accountLast4)),

                new Document("$group",
                        new Document("_id", "$category")
                                .append("total",
                                        new Document(
                                                "$sum", "$amount")))
        );

        for (Document d : collection.aggregate(pipeline)) {

            Category category =
                    Category.valueOf(d.getString("_id"));

            BigDecimal total = d
                    .get("total", Decimal128.class)
                    .bigDecimalValue()
                    .setScale(2);

            totals.put(category, total);
        }

        return totals;
    }

    @Override
    public Optional<NormalizedTxn> byMessageId(
            String messageId) {

        Document d = collection.find(
                eq("source_message_ids", messageId))
                .first();

        return d == null
                ? Optional.empty()
                : Optional.of(fromDocument(d));
    }

    public List<NormalizedTxn> all() {

        List<NormalizedTxn> result = new ArrayList<>();

        for (Document d : collection.find()) {
            result.add(fromDocument(d));
        }

        return result;
    }

    public long count() {
        return collection.countDocuments();
    }

    private NormalizedTxn fromDocument(Document d) {

        return new NormalizedTxn(

                d.getString("account_last4"),

                OffsetDateTime.parse(
                        d.getString("occurred_at")),

                Direction.valueOf(
                        d.getString("direction")),

                d.get("amount", Decimal128.class)
                        .bigDecimalValue()
                        .setScale(2),

                Category.valueOf(
                        d.getString("category")),

                d.getString("merchant"),

                new ArrayList<>(
                        new TreeSet<>(
                                d.getList(
                                        "source_message_ids",
                                        String.class)))
        );
    }

    @Override
    public void close() {
        client.close();
    }
}