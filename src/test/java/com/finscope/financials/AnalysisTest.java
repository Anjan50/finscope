package com.finscope.financials;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.finscope.financials.Metric.EQUITY;
import static com.finscope.financials.Metric.NET_INCOME;
import static com.finscope.financials.Metric.OPERATING_CASH_FLOW;
import static com.finscope.financials.Metric.REVENUE;
import static com.finscope.financials.Metric.TOTAL_ASSETS;
import static com.finscope.financials.Metric.TOTAL_LIABILITIES;
import static org.assertj.core.api.Assertions.assertThat;

class AnalysisTest {
    @Test
    void calculatesRatiosAndGrowth() {
        var ratios = Ratios.calculate(List.of(
                statement(2025, Map.of(REVENUE, 120, NET_INCOME, 30, TOTAL_ASSETS, 200, TOTAL_LIABILITIES, 150, EQUITY, 50)),
                statement(2024, Map.of(REVENUE, 100, NET_INCOME, 20)))).getFirst();

        assertThat(ratios.netMargin()).isEqualByComparingTo("0.25");
        assertThat(ratios.returnOnAssets()).isEqualByComparingTo("0.15");
        assertThat(ratios.returnOnEquity()).isEqualByComparingTo("0.6");
        assertThat(ratios.liabilitiesToAssets()).isEqualByComparingTo("0.75");
        assertThat(ratios.revenueGrowth()).isEqualByComparingTo("0.2");
        assertThat(ratios.netIncomeGrowth()).isEqualByComparingTo("0.5");
        assertThat(ratios.currentRatio()).isNull();
    }

    @Test
    void leavesOutRatiosThatWouldMislead() {
        var ratios = Ratios.calculate(List.of(
                statement(2025, Map.of(REVENUE, 0, NET_INCOME, 5, EQUITY, -10)),
                statement(2024, Map.of(NET_INCOME, -5)))).getFirst();
        assertThat(ratios.netMargin()).isNull();
        assertThat(ratios.returnOnEquity()).isNull();
        assertThat(ratios.netIncomeGrowth()).isNull();
    }

    @Test
    void doesNotCompareAcrossAMissingYear() {
        var years = List.of(statement(2025, Map.of(REVENUE, 500)), statement(2023, Map.of(REVENUE, 100)));
        assertThat(Ratios.calculate(years).getFirst().revenueGrowth()).isNull();
        assertThat(FinancialChange.detect(years)).isEmpty();
    }

    @Test
    void ratesCompaniesAndSkipsBankLiabilities() {
        var ratios = Ratios.of(statement(2025, Map.of(REVENUE, 100, NET_INCOME, 15, TOTAL_ASSETS, 100,
                TOTAL_LIABILITIES, 80)), statement(2024, Map.of(REVENUE, 104)));
        assertThat(Indicator.assess(ratios, false)).extracting(Indicator::rating)
                .containsExactly("Strong", "Shrinking", "Elevated");
        assertThat(Indicator.assess(ratios, true)).extracting(Indicator::rating).contains("Not rated");
    }

    @Test
    void flagsLargeMovesOnly() {
        assertThat(changes(Map.of(REVENUE, 114, NET_INCOME, 124), Map.of(REVENUE, 100, NET_INCOME, 100))).isEmpty();
        assertThat(changes(Map.of(REVENUE, 85), Map.of(REVENUE, 100))).singleElement().satisfies(c -> {
            assertThat(c.title()).isEqualTo("Revenue fell 15%");
            assertThat(c.tone()).isEqualTo(Indicator.Tone.WARNING);
        });
    }

    @Test
    void flagsSwingsBetweenProfitAndLoss() {
        assertThat(changes(Map.of(NET_INCOME, -1, OPERATING_CASH_FLOW, -2), Map.of(NET_INCOME, 1, OPERATING_CASH_FLOW, 2)))
                .extracting(FinancialChange::title)
                .containsExactly("Swung to a loss", "Operating cash flow turned negative");
        assertThat(changes(Map.of(NET_INCOME, 1), Map.of(NET_INCOME, -1)))
                .extracting(FinancialChange::title).containsExactly("Returned to profit");
    }

    @Test
    void everyChangeCodeIsAMetric() {
        // Alerts look up the source filing by this code.
        changes(Map.of(REVENUE, 200, NET_INCOME, 200, TOTAL_LIABILITIES, 200, Metric.LONG_TERM_DEBT, 200,
                OPERATING_CASH_FLOW, -1), Map.of(REVENUE, 100, NET_INCOME, 100, TOTAL_LIABILITIES, 100,
                Metric.LONG_TERM_DEBT, 100, OPERATING_CASH_FLOW, 1)).forEach(c -> Metric.valueOf(c.code()));
    }

    private static List<FinancialChange> changes(Map<Metric, Integer> now, Map<Metric, Integer> before) {
        return FinancialChange.detect(List.of(statement(2025, now), statement(2024, before)));
    }

    private static AnnualStatement statement(int year, Map<Metric, Integer> amounts) {
        var figures = new LinkedHashMap<String, AnnualStatement.Figure>();
        amounts.forEach((metric, amount) -> figures.put(metric.key(), new AnnualStatement.Figure(
                BigDecimal.valueOf(amount), false, "Concept", "10-K", LocalDate.of(year + 1, 2, 1), "url")));
        return new AnnualStatement(year, LocalDate.of(year, 12, 31), figures);
    }
}
