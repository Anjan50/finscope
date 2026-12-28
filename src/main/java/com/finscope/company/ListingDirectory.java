package com.finscope.company;

import com.finscope.FinScopeProperties;
import com.finscope.sec.SecClient;
import com.finscope.sec.SecUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.domain.Limit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Finds companies by ticker or name. */
@Service
public class ListingDirectory implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(ListingDirectory.class);
    /** SEC lists about ten thousand tickers. Far fewer means the download was wrong, so keep the old list. */
    private static final int MIN_FULL_DIRECTORY = 1_000;

    private final ListingRepository listings;
    private final SecClient sec;
    private final FinScopeProperties properties;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;

    public ListingDirectory(ListingRepository listings, SecClient sec, FinScopeProperties properties,
                            JdbcTemplate jdbc, TransactionTemplate transaction) {
        this.listings = listings;
        this.sec = sec;
        this.properties = properties;
        this.jdbc = jdbc;
        this.transaction = transaction;
    }

    public record Status(long tickers, boolean complete) {}

    public Status status() {
        long count = listings.count();
        return new Status(count, count >= MIN_FULL_DIRECTORY);
    }

    public Listing require(String ticker) {
        // SEC writes share classes with a dash (BRK-B). People often type a dot.
        String normalized = ticker.strip().toUpperCase(Locale.ROOT).replace('.', '-');
        return listings.findById(normalized).orElseThrow(() -> new UnknownTickerException(normalized));
    }

    public List<Listing> search(String text, int limit) {
        String query = text.strip().toLowerCase(Locale.ROOT);
        if (query.isEmpty()) {
            return List.of();
        }
        String escaped = query.replace("!", "!!").replace("%", "!%").replace("_", "!_");
        return listings.search(query, escaped, Limit.of(limit));
    }

    @Override
    public void run(ApplicationArguments args) {
        if (listings.count() == 0) {
            replaceAll(bundledListings());
        }
    }

    @Scheduled(initialDelayString = "PT5S", fixedDelayString = "P1D")
    void syncWithSec() {
        if (!properties.sec().hasContact()) {
            log.info("SEC_CONTACT is not set, so search covers the {} built-in tickers", listings.count());
            return;
        }
        try {
            sec.tickerDirectory().map(ListingDirectory::parse).ifPresent(found -> {
                if (found.size() < MIN_FULL_DIRECTORY) {
                    log.warn("SEC's company list had only {} tickers, so the current list was kept", found.size());
                    return;
                }
                replaceAll(found);
                log.info("Search now covers {} tickers from SEC", found.size());
            });
        } catch (SecUnavailableException e) {
            log.warn("Could not update the company list: {}", e.getMessage());
        }
    }

    private void replaceAll(Collection<Listing> next) {
        transaction.executeWithoutResult(tx -> {
            jdbc.update("delete from listing");
            jdbc.batchUpdate("insert into listing (ticker, cik, name, exchange) values (?, ?, ?, ?)", next, 1_000,
                    (statement, listing) -> {
                        statement.setString(1, listing.getTicker());
                        statement.setLong(2, listing.getCik());
                        statement.setString(3, listing.getName());
                        statement.setString(4, listing.getExchange());
                    });
        });
    }

    /** SEC sends column names once in "fields" and each company as an array in "data". */
    static Collection<Listing> parse(JsonNode doc) {
        Map<String, Integer> column = new LinkedHashMap<>();
        for (JsonNode field : doc.path("fields")) {
            column.put(field.asString(), column.size());
        }
        Map<String, Listing> byTicker = new LinkedHashMap<>();
        if (!column.keySet().containsAll(List.of("cik", "name", "ticker", "exchange"))) {
            return byTicker.values();
        }
        for (JsonNode row : doc.path("data")) {
            String ticker = row.path(column.get("ticker")).asString("").toUpperCase(Locale.ROOT);
            if (!ticker.isBlank() && ticker.length() <= 16) {
                byTicker.putIfAbsent(ticker, new Listing(ticker, row.path(column.get("cik")).asLong(),
                        row.path(column.get("name")).asString(""), row.path(column.get("exchange")).asString("")));
            }
        }
        return byTicker.values();
    }

    private static List<Listing> bundledListings() {
        try {
            return new ClassPathResource("data/listings.csv").getContentAsString(StandardCharsets.UTF_8).lines()
                    .skip(1).filter(line -> !line.isBlank()).map(ListingDirectory::parseLine).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Only the name can contain commas, so read the fixed columns from both ends. */
    private static Listing parseLine(String line) {
        String[] start = line.split(",", 3);
        int lastComma = start[2].lastIndexOf(',');
        String name = start[2].substring(0, lastComma).replaceAll("^\"|\"$", "").replace("\"\"", "\"");
        return new Listing(start[0], Long.parseLong(start[1]), name, start[2].substring(lastComma + 1));
    }
}
