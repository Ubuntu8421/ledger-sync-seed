package in.simplifymoney.ledgersync.parse;

import in.simplifymoney.ledgersync.model.Direction;
import in.simplifymoney.ledgersync.model.RawMessage;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class IciciSmsParser implements MessageParser {

    public static final String SENDER = "VM-ICICIB-T";

    private static final String AMOUNT =
            "(?:Rs\\.?|INR)\\s*"
            + "(?<amount>[0-9]+(?:,[0-9]+)*(?:\\.[0-9]{1,2})?)";

    private static final Pattern V1 = Pattern.compile(
            "^Dear Customer, Acct XX(?<acct>\\d{4}) is "
            + "(?<dir>debited|credited) with " + AMOUNT
            + " on (?<when>\\d{2}/\\d{2}/\\d{4} \\d{2}:\\d{2})\\. "
            + "Info: (?<merchant>[^.]+)\\."
    );

    private static final Pattern V2 = Pattern.compile(
            "^ICICI Bank Acct XX(?<acct>\\d{4}) "
            + "(?<dir>Dr|Cr) " + AMOUNT
            + " on (?<when>\\d{2}-\\w{3}-\\d{4} \\d{2}:\\d{2}); "
            + "(?<merchant>.+?) ref no \\d+\\."
    );

    @Override
    public boolean supports(RawMessage m) {
        return "sms".equals(m.channel())
                && SENDER.equals(m.sender());
    }

    @Override
    public Optional<ParsedTxn> parse(RawMessage m) {
        if (!supports(m)) {
            return Optional.empty();
        }

        Matcher matcher = V1.matcher(m.body());

        if (!matcher.find()) {
            matcher = V2.matcher(m.body());

            if (!matcher.find()) {
                return Optional.empty();
            }
        }

        OffsetDateTime occurredAt = Dates.ist(
                matcher.group("when")
        );

        if (occurredAt == null) {
            return Optional.empty();
        }

        BigDecimal amount = new BigDecimal(
                matcher.group("amount").replace(",", "")
        ).setScale(2);

        if (amount.signum() <= 0) {
            return Optional.empty();
        }

        String direction = matcher.group("dir");

        Direction d = direction.equals("debited")
                || direction.equals("Dr")
                ? Direction.DEBIT : Direction.CREDIT;

        return Optional.of(new ParsedTxn(
                matcher.group("acct"),
                occurredAt,
                d,
                amount,
                matcher.group("merchant").trim(),
                Amounts.statedBalance(m.body()),
                m.messageId()
        ));
    }
}