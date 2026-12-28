package com.finscope.assistant;

import com.anthropic.models.beta.messages.BetaToolUseBlock;
import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.finscope.company.CompanyService;
import com.finscope.company.ListingDirectory;
import com.finscope.company.UnknownTickerException;
import com.finscope.financials.AnnualStatement;
import com.finscope.financials.FinancialChange;
import com.finscope.financials.Indicator;
import com.finscope.financials.Metric;
import com.finscope.financials.Ratios;
import com.finscope.sec.SecUnavailableException;
import com.finscope.watch.AlertService;
import com.finscope.watch.WatchlistItem;
import com.finscope.watch.WatchlistService;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

/** What Claude can look up. Every tool only reads, and only from what FinScope already serves. */
@Component
class AssistantTools {
    @JsonClassDescription("Find a company's ticker from its name. Use this when you are not sure of the ticker.")
    record FindCompany(@JsonPropertyDescription("Company name or part of it, such as Coca-Cola") String query) {}

    @JsonClassDescription("Get up to ten years of annual figures, ratios, indicators and large recent changes for one "
            + "company, taken from its SEC filings. Call it once for each company you need, together when comparing.")
    record GetFinancials(@JsonPropertyDescription("Ticker, such as AAPL") String ticker) {}

    @JsonClassDescription("List a company's most recent SEC filings, with dates and links but not their contents.")
    record GetFilings(@JsonPropertyDescription("Ticker, such as AAPL") String ticker,
                      @JsonPropertyDescription("Form type such as 10-K, 10-Q or 8-K, or an empty string for all")
                      String form) {}

    @JsonClassDescription("Get the companies the user watches and their latest alerts.")
    record GetWatchlist(@JsonPropertyDescription("True to leave out alerts already read") boolean unreadOnly) {}

    static final List<Class<?>> ALL =
            List.of(FindCompany.class, GetFinancials.class, GetFilings.class, GetWatchlist.class);

    record Result(String text, boolean failed) {}

    private static final int FILINGS = 15;
    private static final int ALERTS = 20;

    private final ListingDirectory directory;
    private final CompanyService companies;
    private final WatchlistService watchlist;
    private final AlertService alerts;

    AssistantTools(ListingDirectory directory, CompanyService companies, WatchlistService watchlist,
                   AlertService alerts) {
        this.directory = directory;
        this.companies = companies;
        this.watchlist = watchlist;
        this.alerts = alerts;
    }

    /** What to tell the user while this lookup runs. */
    static String describe(BetaToolUseBlock call) {
        return switch (call.name()) {
            case "find_company" -> "Looking up " + call.input(FindCompany.class).query();
            case "get_financials" -> "Reading " + call.input(GetFinancials.class).ticker() + " figures";
            case "get_filings" -> "Checking " + call.input(GetFilings.class).ticker() + " filings";
            default -> "Checking your watchlist";
        };
    }

    Result run(BetaToolUseBlock call, Sources sources) {
        try {
            return new Result(switch (call.name()) {
                case "find_company" -> find(call.input(FindCompany.class));
                case "get_financials" -> financials(call.input(GetFinancials.class), sources);
                case "get_filings" -> filings(call.input(GetFilings.class), sources);
                case "get_watchlist" -> watched(call.input(GetWatchlist.class), sources);
                default -> throw new IllegalArgumentException("Unknown tool " + call.name());
            }, false);
        } catch (UnknownTickerException e) {
            return new Result(e.getMessage() + " Try find_company.", true);
        } catch (SecUnavailableException e) {
            return new Result("SEC is not responding, and FinScope has no stored copy of this company.", true);
        }
    }

    private String find(FindCompany input) {
        var found = directory.search(input.query(), 8);
        return found.isEmpty() ? "No match among the companies FinScope knows."
                : found.stream().map(l -> l.getTicker() + ": " + l.getName()).collect(Collectors.joining("\n"));
    }

    private String financials(GetFinancials input, Sources sources) {
        var data = companies.load(input.ticker());
        String ticker = data.listing().getTicker();
        List<AnnualStatement> years = data.statements();
        var out = new StringBuilder("%s (%s), %s\n".formatted(data.company().getName(), ticker,
                data.company().getIndustry()));
        if (years.isEmpty()) {
            return out + "FinScope has no annual figures for this company. It may report under international rules.";
        }
        out.append("Latest fiscal year: %d, ended %s. Newest year first.\n\nUS dollars in millions, with [source]:\n"
                .formatted(years.getFirst().fiscalYear(), years.getFirst().periodEnd()));
        for (Metric metric : Metric.values()) {
            line(out, metric.label(), years, year -> {
                var figure = year.figures().get(metric.key());
                return figure == null ? null : "%d: %s%s [%d]".formatted(year.fiscalYear(), millions(figure.amount()),
                        figure.derived() ? " (worked out by FinScope)" : "", sources.add(
                                "%s %s, filed %s".formatted(ticker, figure.form(), figure.filedOn()), figure.sourceUrl()));
            });
        }
        List<Ratios> ratios = Ratios.calculate(years);
        out.append("\nRatios, calculated by FinScope from the figures above:\n");
        line(out, "Net margin", ratios, r -> percent(r, r.netMargin()));
        line(out, "Operating margin", ratios, r -> percent(r, r.operatingMargin()));
        line(out, "Return on assets", ratios, r -> percent(r, r.returnOnAssets()));
        line(out, "Return on equity", ratios, r -> percent(r, r.returnOnEquity()));
        line(out, "Liabilities to assets", ratios, r -> percent(r, r.liabilitiesToAssets()));
        line(out, "Current ratio", ratios, r -> times(r, r.currentRatio()));
        line(out, "Long-term debt to equity", ratios, r -> times(r, r.debtToEquity()));
        line(out, "Revenue growth", ratios, r -> percent(r, r.revenueGrowth()));
        line(out, "Net income growth", ratios, r -> percent(r, r.netIncomeGrowth()));

        out.append("\nIndicators, which are fixed rules and not credit ratings:\n");
        Indicator.assess(ratios.getFirst(), data.company().isBankOrInsurer())
                .forEach(i -> out.append("%s: %s. %s\n".formatted(i.name(), i.rating(), i.rule())));
        var changes = FinancialChange.detect(years);
        out.append("\nLarge changes in the latest year:\n").append(changes.isEmpty() ? "None"
                : changes.stream().map(c -> c.title() + ". " + c.detail()).collect(Collectors.joining("\n")));
        return out.toString();
    }

    private String filings(GetFilings input, Sources sources) {
        var filings = companies.filings(input.ticker(), input.form(), FILINGS);
        return filings.isEmpty() ? "No filings of that type."
                : filings.stream().map(f -> "%s filed %s: %s [%d]".formatted(f.getForm(), f.getFiledOn(), f.title(),
                        sources.add("%s %s, filed %s".formatted(input.ticker().toUpperCase(), f.getForm(),
                                f.getFiledOn()), f.url()))).collect(Collectors.joining("\n"));
    }

    private String watched(GetWatchlist input, Sources sources) {
        String tickers = watchlist.all().stream().map(WatchlistItem::getTicker).collect(Collectors.joining(", "));
        if (tickers.isEmpty()) {
            return "The watchlist is empty.";
        }
        var latest = alerts.newest(input.unreadOnly(), ALERTS);
        return "Watching: " + tickers + "\n\nAlerts, newest first:\n" + (latest.isEmpty() ? "None"
                : latest.stream().map(a -> "%s: %s. %s [%d]".formatted(a.getTicker(), a.getTitle(), a.getDetail(),
                        sources.add(a.getTicker() + " " + a.getTitle(), a.getSourceUrl())))
                        .collect(Collectors.joining("\n")));
    }

    private static <T> void line(StringBuilder out, String label, List<T> years, Function<T, String> cell) {
        String cells = years.stream().map(cell).filter(c -> c != null).collect(Collectors.joining("; "));
        if (!cells.isEmpty()) {
            out.append(label).append(" - ").append(cells).append('\n');
        }
    }

    private static String millions(BigDecimal amount) {
        return "%,d".formatted(amount.movePointLeft(6).setScale(0, RoundingMode.HALF_UP).longValueExact());
    }

    private static String percent(Ratios year, BigDecimal value) {
        return value == null ? null : year.fiscalYear() + ": "
                + value.movePointRight(2).setScale(1, RoundingMode.HALF_UP).toPlainString() + "%";
    }

    private static String times(Ratios year, BigDecimal value) {
        return value == null ? null : year.fiscalYear() + ": "
                + value.setScale(2, RoundingMode.HALF_UP).toPlainString() + "x";
    }
}
