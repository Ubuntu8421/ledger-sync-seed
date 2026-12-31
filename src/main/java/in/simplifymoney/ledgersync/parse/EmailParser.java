package in.simplifymoney.ledgersync.parse;

import in.simplifymoney.ledgersync.model.Direction;
import in.simplifymoney.ledgersync.model.RawMessage;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class EmailParser implements MessageParser {

    private static final Pattern TRANSACTION = Pattern.compile(
            "^Date: (?<date>[^\\n]+)\\n"
            + "Subject: Transaction alert on your account\\n\\n"
            + "Dear Customer,\\n\\n"
            + "Your account ending (?<account>\\d{4}) has been "
            + "(?<direction>debited|credited) with "
            + "(?:Rs\\.?|INR)\\s*"
            + "(?<amount>[0-9]+(?:,[0-9]+)*(?:\\.[0-9]{1,2})?)\\.\\n"
            + "Merchant / Remarks: (?<merchant>[^\\n]+)\\n"
            + "Transaction reference: \\d+\\n\\n"
            + "This is a system generated email\\.\\s*$"
    );

    @Override
    public boolean supports(RawMessage m) {
        return "email".equals(m.channel())
                && ("alerts@hdfcbank.net".equals(m.sender())
                || "alerts@icicibank.com".equals(m.sender()));
    }

    @Override
    public Optional<ParsedTxn> parse(RawMessage m) {
        if (!supports(m)) {
            return Optional.empty();
        }

        String body = m.body().replace("\r\n", "\n");
        Matcher matcher = TRANSACTION.matcher(body);

        if (!matcher.matches()) {
            return Optional.empty();
        }

        try {
            OffsetDateTime occurredAt = OffsetDateTime.parse(
                    matcher.group("date"),
                    DateTimeFormatter.RFC_1123_DATE_TIME
            ).withOffsetSameInstant(Dates.IST);

            BigDecimal amount = new BigDecimal(
                    matcher.group("amount").replace(",", "")
            ).setScale(2);

            if (amount.signum() <= 0) {
                return Optional.empty();
            }

            Direction direction =
                    "debited".equals(matcher.group("direction"))
                    ? Direction.DEBIT : Direction.CREDIT;

            return Optional.of(new ParsedTxn(
                    matcher.group("account"),
                    occurredAt,
                    direction,
                    amount,
                    matcher.group("merchant").trim(),
                    null,
                    m.messageId()
            ));

        } catch (DateTimeParseException | NumberFormatException e) {
            return Optional.empty();
        }
    }
}