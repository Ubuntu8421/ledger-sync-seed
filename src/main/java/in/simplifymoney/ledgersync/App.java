package in.simplifymoney.ledgersync;

import in.simplifymoney.ledgersync.ingest.IngestService;
import in.simplifymoney.ledgersync.json.Json;
import in.simplifymoney.ledgersync.parse.Parsers;
import in.simplifymoney.ledgersync.report.Reports;
import in.simplifymoney.ledgersync.store.SqlLedgerStore;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;

public final class App {

    private static final Path LEGACY_DB =
            Path.of("data", "ledger");

    private static final Path CURRENT_DB =
            Path.of("data", "current-ledger");

    private static final Path MIGRATIONS =
            Path.of("db", "migration");

    private static final Path RAW_MESSAGES =
            Path.of("data", "raw-messages.jsonl");

    public static void main(String[] args) throws Exception {

        if (args.length == 0) {
            System.err.println(
                    "Usage: migrate | ingest <corpus.jsonl> | report <out-dir>"
            );

            System.exit(2);
        }

        Files.createDirectories(LEGACY_DB.getParent());

        switch (args[0]) {

            case "migrate" -> {

                try (SqlLedgerStore legacy =
                             new SqlLedgerStore(LEGACY_DB)) {

                    legacy.migrate(MIGRATIONS);

                    System.out.println(
                            "Legacy ledger rows: " + legacy.count()
                    );
                }

                try (SqlLedgerStore current =
                             new SqlLedgerStore(CURRENT_DB)) {

                    current.migrate(MIGRATIONS, false);

                    System.out.println(
                            "Current ledger rows: " + current.count()
                    );
                }
            }

            case "ingest" -> {

                if (args.length < 2) {
                    throw new IllegalArgumentException(
                            "Ingest requires a corpus file"
                    );
                }

                Path corpus = Path.of(args[1]);

                mergeRawMessages(corpus);

                try (SqlLedgerStore store =
                             new SqlLedgerStore(CURRENT_DB)) {

                    store.migrate(MIGRATIONS, false);

                    IngestService service =
                            new IngestService(new Parsers(), store);

                    var stats = service.ingestFile(RAW_MESSAGES);

                    System.out.println(stats);

                    System.out.println(
                            "Unique ledger rows: " + store.count()
                    );
                }
            }

            case "report" -> {

                if (args.length < 2) {
                    throw new IllegalArgumentException(
                            "Report requires an output directory"
                    );
                }

                if (!Files.exists(RAW_MESSAGES)) {
                    throw new IllegalStateException(
                            "No message evidence found. Run ingest first."
                    );
                }

                Path output = Path.of(args[1]);
                Files.createDirectories(output);

                try (SqlLedgerStore store =
                             new SqlLedgerStore(CURRENT_DB)) {

                    store.migrate(MIGRATIONS, false);

                    IngestService service =
                            new IngestService(new Parsers(), store);

                    service.ingestFile(RAW_MESSAGES);

                    var ledger = store.all();

                    var messages =
                            IngestService.readCorpus(RAW_MESSAGES);

                    Files.writeString(
                            output.resolve("ledger.json"),
                            Json.writePretty(
                                    Reports.ledgerDocument(ledger)
                            )
                    );

                    Files.writeString(
                            output.resolve("summary.json"),
                            Json.writePretty(
                                    Reports.summary(ledger)
                            )
                    );

                    Files.writeString(
                            output.resolve("reconciliation.json"),
                            Json.writePretty(
                                    Reports.reconciliation(
                                            ledger, messages
                                    )
                            )
                    );

                    System.out.println(
                            "Generated three reports in "
                                    + output.toAbsolutePath()
                    );
                }
            }

            default -> {

                System.err.println(
                        "Unknown command: " + args[0]
                );

                System.exit(2);
            }
        }
    }

    /**
     * Retains original message evidence across repeated
     * and overlapping imports.
     */
    private static void mergeRawMessages(Path corpus)
            throws IOException {

        Map<String, String> messages = new LinkedHashMap<>();

        if (Files.exists(RAW_MESSAGES)) {
            readMessages(RAW_MESSAGES, messages);
        }

        readMessages(corpus, messages);

        Path temporary =
                RAW_MESSAGES.resolveSibling("raw-messages.tmp");

        Files.write(temporary, messages.values());

        try {

            Files.move(
                    temporary,
                    RAW_MESSAGES,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
            );

        } catch (AtomicMoveNotSupportedException e) {

            Files.move(
                    temporary,
                    RAW_MESSAGES,
                    StandardCopyOption.REPLACE_EXISTING
            );
        }
    }

    private static void readMessages(
            Path input,
            Map<String, String> messages) throws IOException {

        try (var lines = Files.lines(input)) {

            for (String line :
                    (Iterable<String>) lines::iterator) {

                if (line.isBlank()) {
                    continue;
                }

                Map<String, Object> message =
                        Json.parseObject(line);

                String id =
                        (String) message.get("message_id");

                if (id == null || id.isBlank()) {
                    throw new IllegalArgumentException(
                            "Missing message ID"
                    );
                }

                String existing =
                        messages.putIfAbsent(id, line);

                if (existing != null &&
                        !Json.parseObject(existing).equals(message)) {

                    throw new IllegalArgumentException(
                            "Conflicting message ID: " + id
                    );
                }
            }
        }
    }
}