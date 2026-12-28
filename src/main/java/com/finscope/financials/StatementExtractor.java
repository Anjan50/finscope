package com.finscope.financials;

import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Optional;
import java.util.TreeSet;
import java.util.stream.Stream;

/** Turns SEC's raw company facts into one clean set of annual figures per fiscal year. */
@Component
public class StatementExtractor {
    private static final int MAX_YEARS = 10;
    private static final String TOTAL_EQUITY =
            "StockholdersEquityIncludingPortionAttributableToNoncontrollingInterest";

    private static final String CONTRACT_REVENUE = "RevenueFromContractWithCustomerExcludingAssessedTax";

    private record Row(LocalDate start, LocalDate end, BigDecimal amount, String concept, String accession,
                       String form, LocalDate filedOn, int filingFiscalYear) {
        /** Annual reports also contain quarterly figures. Fiscal years run 52 or 53 weeks. */
        boolean coversFullYear() {
            if (start == null) {
                return false;
            }
            long days = ChronoUnit.DAYS.between(start, end);
            return days >= 340 && days <= 385;
        }
    }

    public List<ExtractedFact> extract(JsonNode companyFacts) {
        JsonNode gaap = companyFacts.path("facts").path("us-gaap");
        List<Row> yearly = Stream.of(Metric.NET_INCOME, Metric.REVENUE)
                .flatMap(m -> m.concepts().stream())
                .flatMap(c -> rows(gaap, c).stream())
                .filter(Row::coversFullYear)
                .toList();
        if (yearly.isEmpty()) {
            return List.of();
        }

        int offset = fiscalYearOffset(yearly);
        NavigableSet<LocalDate> periods = new TreeSet<>(Comparator.reverseOrder());
        yearly.forEach(row -> periods.add(row.end()));

        // If a company moved its year end, two periods can share a fiscal year. The later one wins.
        Map<Integer, LocalDate> periodByYear = new HashMap<>();
        periods.forEach(end -> periodByYear.putIfAbsent(calendarYear(end) + offset, end));

        List<ExtractedFact> result = new ArrayList<>();
        periodByYear.entrySet().stream()
                .sorted(Map.Entry.<Integer, LocalDate>comparingByKey().reversed())
                .limit(MAX_YEARS)
                .forEach(e -> result.addAll(factsFor(gaap, e.getKey(), e.getValue())));
        return result;
    }

    private List<ExtractedFact> factsFor(JsonNode gaap, int fiscalYear, LocalDate end) {
        List<ExtractedFact> facts = new ArrayList<>();
        for (Metric metric : Metric.values()) {
            reported(gaap, metric, end)
                    .map(row -> fact(fiscalYear, metric, row, row.amount(), row.concept(), false))
                    .or(() -> metric == Metric.TOTAL_LIABILITIES ? derivedLiabilities(gaap, fiscalYear, end)
                            : Optional.empty())
                    .ifPresent(facts::add);
        }
        return facts;
    }

    private static Optional<Row> reported(JsonNode gaap, Metric metric, LocalDate end) {
        Optional<Row> best = metric.concepts().stream()
                .flatMap(concept -> latest(rows(gaap, concept), end, metric.isFlow()).stream())
                .findFirst();
        if (best.isPresent() && best.get().concept().equals("Revenues")) {
            Optional<Row> contracts = latest(rows(gaap, CONTRACT_REVENUE), end, true);
            if (contracts.isPresent() && contractRevenueIsTheTotal(gaap, best.get(), contracts.get(), end)) {
                return contracts;
            }
        }
        return best;
    }

    /**
     * Contract revenue is normally part of "Revenues", yet it is sometimes the larger of the two.
     * BlackRock and General Mills tag only part of their sales as "Revenues", so contract revenue is
     * right. Mastercard reports contract revenue before customer rebates, so "Revenues" is right.
     * The true total is the one that equals operating income plus operating expenses.
     */
    private static boolean contractRevenueIsTheTotal(JsonNode gaap, Row total, Row contracts, LocalDate end) {
        if (contracts.amount().compareTo(total.amount()) <= 0) {
            return false;
        }
        Optional<Row> income = latest(rows(gaap, "OperatingIncomeLoss"), end, true);
        if (income.isEmpty()) {
            return false;
        }
        Optional<Row> expenses = latest(rows(gaap, "OperatingExpenses"), end, true)
                .or(() -> latest(rows(gaap, "CostsAndExpenses"), end, true));
        if (expenses.isEmpty()) {
            // Without expenses to check against, only reject a total smaller than the profit made from it.
            return total.amount().compareTo(income.get().amount()) < 0;
        }
        BigDecimal expected = income.get().amount().add(expenses.get().amount());
        return expected.subtract(contracts.amount()).abs().compareTo(expected.subtract(total.amount()).abs()) < 0;
    }

    /** Some companies never report total liabilities, so work it out from the balance sheet identity. */
    private Optional<ExtractedFact> derivedLiabilities(JsonNode gaap, int fiscalYear, LocalDate end) {
        Optional<Row> assets = latest(rows(gaap, "Assets"), end, false);
        // Total equity must include minority interests, or they would be counted as liabilities.
        Optional<Row> equity = latest(rows(gaap, TOTAL_EQUITY), end, false)
                .or(() -> latest(rows(gaap, "StockholdersEquity"), end, false));
        if (assets.isEmpty() || equity.isEmpty()) {
            return Optional.empty();
        }
        BigDecimal amount = assets.get().amount().subtract(equity.get().amount());
        return Optional.of(fact(fiscalYear, Metric.TOTAL_LIABILITIES, assets.get(), amount,
                "Assets - " + equity.get().concept(), true));
    }

    private static ExtractedFact fact(int year, Metric metric, Row row, BigDecimal amount, String concept,
                                      boolean derived) {
        return new ExtractedFact(year, row.end(), metric, amount, concept, row.accession(), row.form(),
                row.filedOn(), derived);
    }

    /** Later filings restate earlier years, so the most recently filed figure wins. */
    private static Optional<Row> latest(Collection<Row> rows, LocalDate end, boolean flow) {
        return rows.stream()
                .filter(row -> row.end().equals(end) && (!flow || row.coversFullYear()))
                .max(Comparator.comparing(Row::filedOn).thenComparing(Row::accession));
    }

    /**
     * Companies name fiscal years differently: a year ending in January 2026 is fiscal 2026 at Nvidia
     * but fiscal 2025 at Target. Each filing states its own fiscal year, so learn the company's habit
     * from what most of its filings say; a single mislabelled filing then does no harm.
     */
    private static int fiscalYearOffset(List<Row> yearly) {
        Map<String, Row> newestPeriodByFiling = new HashMap<>();
        for (Row row : yearly) {
            if (row.filingFiscalYear() > 0) {
                newestPeriodByFiling.merge(row.accession(), row, (a, b) -> a.end().isAfter(b.end()) ? a : b);
            }
        }
        Map<Integer, Integer> votes = new HashMap<>();
        newestPeriodByFiling.values()
                .forEach(row -> votes.merge(row.filingFiscalYear() - calendarYear(row.end()), 1, Integer::sum));
        return votes.entrySet().stream()
                .max(Map.Entry.<Integer, Integer>comparingByValue()
                        .thenComparing(e -> -Math.abs(e.getKey())))
                .map(Map.Entry::getKey)
                .orElse(0);
    }

    /** A 52/53-week year can end a few days into January and still belong to the year before. */
    private static int calendarYear(LocalDate end) {
        return end.minusDays(10).getYear();
    }

    private static List<Row> rows(JsonNode gaap, String concept) {
        List<Row> rows = new ArrayList<>();
        for (JsonNode n : gaap.path(concept).path("units").path("USD")) {
            String form = n.path("form").asString("");
            if (!form.startsWith("10-K") && !form.startsWith("20-F") && !form.startsWith("40-F")) {
                continue;
            }
            String start = n.path("start").asString("");
            rows.add(new Row(start.isEmpty() ? null : LocalDate.parse(start), LocalDate.parse(n.path("end").asString()),
                    n.path("val").decimalValue(), concept, n.path("accn").asString(), form,
                    LocalDate.parse(n.path("filed").asString()), n.path("fy").asInt(0)));
        }
        return rows;
    }
}
