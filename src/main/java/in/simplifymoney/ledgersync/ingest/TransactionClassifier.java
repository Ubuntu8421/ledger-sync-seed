package in.simplifymoney.ledgersync.ingest;

import in.simplifymoney.ledgersync.model.Category;
import in.simplifymoney.ledgersync.model.Direction;
import in.simplifymoney.ledgersync.model.NormalizedTxn;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class TransactionClassifier {

    private static final BigDecimal MICRO_LIMIT =
            new BigDecimal("100.00");

    private static final Duration TRANSFER_WINDOW =
            Duration.ofMinutes(5);

    private TransactionClassifier() {}

    public static List<NormalizedTxn> classify(
            List<NormalizedTxn> transactions) {

        Set<Integer> transfers = new HashSet<>();

        // Identify unambiguous pairs of internal transfers.
        for (int i = 0; i < transactions.size(); i++) {
            NormalizedTxn debit = transactions.get(i);

            if (debit.direction() != Direction.DEBIT
                    || transfers.contains(i)) {
                continue;
            }

            List<Integer> candidates = new ArrayList<>();

            for (int j = 0; j < transactions.size(); j++) {
                if (i == j || transfers.contains(j)) {
                    continue;
                }

                if (isTransferPair(debit, transactions.get(j))) {
                    candidates.add(j);
                }
            }

            if (candidates.size() == 1) {
                int creditIndex = candidates.get(0);
                NormalizedTxn credit = transactions.get(creditIndex);

                long matchingDebits = transactions.stream()
                        .filter(t -> isTransferPair(t, credit))
                        .count();

                if (matchingDebits == 1) {
                    transfers.add(i);
                    transfers.add(creditIndex);
                }
            }
        }

        List<NormalizedTxn> classified = new ArrayList<>();

        for (int i = 0; i < transactions.size(); i++) {
            NormalizedTxn txn = transactions.get(i);

            Category category;

            if (transfers.contains(i)) {
                category = Category.TRANSFER;

            } else if (txn.direction() == Direction.CREDIT) {
                category = Category.INCOME;

            } else if (isUpi(txn.merchant())
                    && txn.amount().compareTo(MICRO_LIMIT) <= 0) {
                category = Category.MICRO;

            } else {
                category = Category.SPEND;
            }

            classified.add(new NormalizedTxn(
                    txn.accountLast4(),
                    txn.occurredAt(),
                    txn.direction(),
                    txn.amount(),
                    category,
                    txn.merchant(),
                    txn.sourceMessageIds()
            ));
        }

        return classified;
    }

    private static boolean isTransferPair(
            NormalizedTxn debit, NormalizedTxn credit) {

        if (debit.direction() != Direction.DEBIT
                || credit.direction() != Direction.CREDIT) {
            return false;
        }

        if (debit.accountLast4().equals(credit.accountLast4())) {
            return false;
        }

        if (debit.amount().compareTo(credit.amount()) != 0) {
            return false;
        }

        String debitMerchant = normalize(debit.merchant());
        String creditMerchant = normalize(credit.merchant());

        if (!debitMerchant.equals(creditMerchant)
                || !isTransferReference(debitMerchant)) {
            return false;
        }

        Duration gap = Duration.between(
                debit.occurredAt(),
                credit.occurredAt()
        ).abs();

        return gap.compareTo(TRANSFER_WINDOW) <= 0;
    }

    private static boolean isTransferReference(String merchant) {
        return merchant.startsWith("IMPS/")
                || merchant.startsWith("NEFT")
                || merchant.startsWith("RTGS")
                || merchant.contains("SELF TRANSFER");
    }

    private static boolean isUpi(String merchant) {
        String value = normalize(merchant);

        return value.equals("UPI")
                || value.startsWith("UPI/")
                || value.startsWith("UPI ");
    }

    private static String normalize(String merchant) {
        return merchant.trim()
                .replaceAll("\\s+", " ")
                .toUpperCase(Locale.ROOT);
    }
}