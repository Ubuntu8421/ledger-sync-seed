package in.simplifymoney.ledgersync.report;

import in.simplifymoney.ledgersync.model.Category;
import in.simplifymoney.ledgersync.model.Direction;
import in.simplifymoney.ledgersync.model.NormalizedTxn;
import in.simplifymoney.ledgersync.model.RawMessage;
import in.simplifymoney.ledgersync.parse.Parsers;

import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

/**
 * Generates the ledger, account summary and reconciliation reports.
 */
public final class Reports {

    private Reports() {}

    private static final BigDecimal ZERO =
            BigDecimal.ZERO.setScale(2);

    /**
     * Calculates account-level totals without counting
     * internal transfers as income or expenditure.
     */
    public static Map<String, Object> summary(
            List<NormalizedTxn> ledger) {

        Map<String, Object> accounts = new LinkedHashMap<>();

        TreeSet<String> accountNumbers = new TreeSet<>(
                ledger.stream()
                        .map(NormalizedTxn::accountLast4)
                        .toList()
        );

        for (String account : accountNumbers) {

            BigDecimal spend = ZERO;
            BigDecimal income = ZERO;
            BigDecimal microTotal = ZERO;
            BigDecimal transferredOut = ZERO;
            BigDecimal transferredIn = ZERO;

            int microCount = 0;

            for (NormalizedTxn txn : ledger) {

                if (!txn.accountLast4().equals(account)) {
                    continue;
                }

                switch (txn.category()) {

                    case SPEND ->
                        spend = spend.add(txn.amount());

                    case INCOME ->
                        income = income.add(txn.amount());

                    case MICRO -> {
                        microCount++;
                        microTotal = microTotal.add(txn.amount());
                    }

                    case TRANSFER -> {
                        if (txn.direction() == Direction.DEBIT) {
                            transferredOut =
                                    transferredOut.add(txn.amount());
                        } else {
                            transferredIn =
                                    transferredIn.add(txn.amount());
                        }
                    }
                }
            }

            Map<String, Object> accountSummary =
                    new LinkedHashMap<>();

            accountSummary.put("spend", spend.toPlainString());
            accountSummary.put("income", income.toPlainString());
            accountSummary.put("micro_count", microCount);
            accountSummary.put("micro_total", microTotal.toPlainString());
            accountSummary.put("transferred_out", transferredOut.toPlainString());
            accountSummary.put("transferred_in", transferredIn.toPlainString());

            accounts.put(account, accountSummary);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("accounts", accounts);

        return result;
    }

    /**
     * Produces one JSON entry for every unique transaction.
     */
    public static Map<String, Object> ledgerDocument(
            List<NormalizedTxn> ledger) {

        List<Object> rows = ledger.stream()
                .sorted(Comparator
                        .comparing(NormalizedTxn::occurredAt)
                        .thenComparing(NormalizedTxn::accountLast4)
                        .thenComparing(NormalizedTxn::direction)
                        .thenComparing(NormalizedTxn::amount)
                        .thenComparing(NormalizedTxn::merchant))
                .map(txn -> {

                    Map<String, Object> row = new LinkedHashMap<>();

                    row.put("account_last4", txn.accountLast4());

                    row.put("occurred_at",
                            txn.occurredAt().format(
                                    DateTimeFormatter.ISO_OFFSET_DATE_TIME
                            ));

                    row.put("direction",
                            txn.direction().name()
                                    .toLowerCase(Locale.ROOT));

                    row.put("amount", txn.amount().toPlainString());
                    row.put("category", txn.category().name());
                    row.put("merchant", txn.merchant());
                    row.put("source_message_ids",
                            txn.sourceMessageIds());

                    return (Object) row;

                }).toList();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("transactions", rows);

        return result;
    }

    /**
     * Reconciles normalized transactions against the actual
     * balances quoted in the original bank messages.
     */
    public static Map<String, Object> reconciliation(
            List<NormalizedTxn> ledger,
            List<RawMessage> messages) {

        Map<String, BigDecimal> bankBalances = new HashMap<>();

        Parsers parsers = new Parsers();

        for (RawMessage message : messages) {

            // Credit card available limits are not deposit balances.
            if (message.body().matches(
                    "(?is).*\\bAvl\\s*Limit\\b.*")) {
                continue;
            }

            parsers.parse(message).ifPresent(parsed -> {

                if (parsed.statedBalance() != null) {
                    bankBalances.put(
                            parsed.sourceMessageId(),
                            parsed.statedBalance()
                    );
                }
            });
        }

        List<Map<String, Object>> discrepancies =
                new ArrayList<>();

        Map<String, BigDecimal> runningBalances =
                new HashMap<>();

        List<NormalizedTxn> ordered = ledger.stream()
                .sorted(Comparator
                        .comparing(NormalizedTxn::occurredAt)
                        .thenComparing(NormalizedTxn::accountLast4))
                .toList();

        for (NormalizedTxn txn : ordered) {

            String account = txn.accountLast4();

            BigDecimal previousBalance =
                    runningBalances.get(account);

            BigDecimal expectedBalance = null;

            if (previousBalance != null) {

                expectedBalance =
                        txn.direction() == Direction.DEBIT
                                ? previousBalance.subtract(txn.amount())
                                : previousBalance.add(txn.amount());
            }

            TreeSet<BigDecimal> observations = new TreeSet<>();

            for (String sourceId : txn.sourceMessageIds()) {

                BigDecimal balance = bankBalances.get(sourceId);

                if (balance != null) {
                    observations.add(balance);
                }
            }

            if (observations.size() > 1) {

                discrepancies.add(createDiscrepancy(
                        txn,
                        observations.last()
                                .subtract(observations.first()),
                        "Conflicting bank balance observations."
                ));

                runningBalances.remove(account);
                continue;
            }

            BigDecimal statedBalance = observations.isEmpty()
                    ? null
                    : observations.first();

            if (statedBalance != null) {

                if (expectedBalance != null) {

                    BigDecimal difference =
                            statedBalance.subtract(expectedBalance);

                    if (difference.signum() != 0) {

                        String type = difference.signum() < 0
                                ? "Unexplained debit"
                                : "Unexplained credit";

                        String note = type
                                + ": expected balance "
                                + expectedBalance.toPlainString()
                                + ", bank stated balance "
                                + statedBalance.toPlainString();

                        discrepancies.add(createDiscrepancy(
                                txn,
                                difference.abs(),
                                note
                        ));
                    }
                }

                // Reset to the observed balance so a discrepancy
                // is not counted again for subsequent transactions.
                runningBalances.put(account, statedBalance);

            } else if (expectedBalance != null) {

                // Email-only transactions still affect the balance.
                runningBalances.put(account, expectedBalance);
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("discrepancies", discrepancies);

        return result;
    }

    private static Map<String, Object> createDiscrepancy(
            NormalizedTxn txn,
            BigDecimal amount,
            String note) {

        Map<String, Object> discrepancy =
                new LinkedHashMap<>();

        discrepancy.put("account_last4", txn.accountLast4());

        discrepancy.put("occurred_at",
                txn.occurredAt().format(
                        DateTimeFormatter.ISO_OFFSET_DATE_TIME
                ));

        discrepancy.put("amount",
                amount.setScale(2).toPlainString());

        discrepancy.put("note", note);

        return discrepancy;
    }

    /**
     * Compatibility method until App.java supplies
     * the original bank message evidence.
     */
    public static Map<String, Object> reconciliation(
            List<NormalizedTxn> ledger) {

        throw new IllegalStateException(
                "Original bank messages are required for reconciliation"
        );
    }

    public static Map<Category, BigDecimal> byCategory(
            List<NormalizedTxn> ledger) {

        Map<Category, BigDecimal> result =
                new LinkedHashMap<>();

        for (Category category : Category.values()) {
            result.put(category, ZERO);
        }

        for (NormalizedTxn txn : ledger) {
            result.put(
                    txn.category(),
                    result.get(txn.category()).add(txn.amount())
            );
        }

        return result;
    }
}