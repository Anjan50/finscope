package com.finscope.financials;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Uses trimmed copies of real SEC responses, so the oddities are the ones companies really file. */
class StatementExtractorTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final StatementExtractor extractor = new StatementExtractor();

    @Test
    void readsApplesPublishedFigures() throws IOException {
        AnnualStatement fy2024 = year(real("AAPL"), 2024);

        assertThat(fy2024.periodEnd()).isEqualTo("2024-09-28");
        assertThat(fy2024.amount(Metric.REVENUE)).isEqualByComparingTo("391035000000");
        assertThat(fy2024.amount(Metric.NET_INCOME)).isEqualByComparingTo("93736000000");
        assertThat(fy2024.amount(Metric.TOTAL_ASSETS)).isEqualByComparingTo("364980000000");
        assertThat(fy2024.amount(Metric.TOTAL_LIABILITIES)).isEqualByComparingTo("308030000000");
        assertThat(fy2024.figures().get("revenue").sourceUrl())
                .startsWith("https://www.sec.gov/Archives/edgar/data/320193/").endsWith("-index.htm");
    }

    @Test
    void prefersTotalRevenueOverContractRevenue() throws IOException {
        // Walmart's contract revenue leaves out membership fees.
        AnnualStatement latest = year(real("WMT"), 2026);
        assertThat(latest.figures().get("revenue").concept()).isEqualTo("Revenues");
    }

    /** Amounts in millions, as filed. Expenses of -1 mean the company does not report a total. */
    @ParameterizedTest(name = "{0}")
    @CsvSource({
            "BlackRock 2024,     12790, 20410,  7570, 12830, 20410",
            "General Mills 2024,  2040, 19860,  3430,    -1, 19860",
            "Mastercard 2021,    18884, 29845, 10082,  8802, 18884"})
    void picksTheRevenueThatFitsTheRestOfTheStatement(String company, long total, long contracts, long income,
                                                      long expenses, long expected) {
        Map<String, Object> concepts = new HashMap<>(Map.of("Revenues", annual(total),
                "RevenueFromContractWithCustomerExcludingAssessedTax", annual(contracts),
                "OperatingIncomeLoss", annual(income)));
        if (expenses >= 0) {
            concepts.put("OperatingExpenses", annual(expenses));
        }
        JsonNode doc = JSON.valueToTree(Map.of("facts", Map.of("us-gaap", concepts)));
        assertThat(extractor.extract(doc)).filteredOn(f -> f.metric() == Metric.REVENUE).singleElement()
                .satisfies(f -> assertThat(f.amount()).isEqualByComparingTo(BigDecimal.valueOf(expected)));
    }

    private static Map<String, Object> annual(long amount) {
        return Map.of("units", Map.of("USD",
                List.of(row("2024-01-01", "2024-12-31", amount, "a", 2024, "2025-02-20"))));
    }

    @Test
    void derivesLiabilitiesWhenNotReported() throws IOException {
        AnnualStatement.Figure liabilities = year(real("WMT"), 2026).figures().get("totalLiabilities");
        assertThat(liabilities.derived()).isTrue();
        // Minority interests belong to equity, so the total that includes them is subtracted.
        assertThat(liabilities.concept())
                .isEqualTo("Assets - StockholdersEquityIncludingPortionAttributableToNoncontrollingInterest");
    }

    @Test
    void omitsFiguresABankDoesNotReport() throws IOException {
        AnnualStatement latest = year(real("JPM"), 2025);
        assertThat(latest.figures()).containsKey("revenue").doesNotContainKeys("currentAssets", "currentLiabilities");
    }

    @Test
    void labelsYearsTheWayTheCompanyDoes() throws IOException {
        assertThat(year(real("NVDA"), 2026).periodEnd()).isEqualTo("2026-01-25");
        // Same time of year, but this company calls it fiscal 2025.
        var facts = extractor.extract(facts(row("2025-02-02", "2026-01-31", 100, "a", 2025, "2026-03-10")));
        assertThat(facts.getFirst().fiscalYear()).isEqualTo(2025);
    }

    @Test
    void oneMislabelledFilingDoesNotShiftTheYears() {
        var facts = extractor.extract(facts(
                row("2023-01-01", "2023-12-31", 1, "a", 2023, "2024-02-01"),
                row("2024-01-01", "2024-12-31", 2, "b", 2024, "2025-02-01"),
                row("2025-01-01", "2025-12-31", 3, "c", 2024, "2026-02-01")));
        assertThat(facts).extracting(ExtractedFact::fiscalYear).containsExactly(2025, 2024, 2023);
    }

    @Test
    void fiftyThreeWeekYearEndingInJanuaryBelongsToThePreviousYear() {
        var facts = extractor.extract(facts(
                row("2024-12-29", "2026-01-03", 2, "b", 2025, "2026-02-20"),
                row("2024-01-01", "2024-12-28", 1, "a", 2024, "2025-02-20")));
        assertThat(facts).extracting(ExtractedFact::fiscalYear).containsExactly(2025, 2024);
    }

    @Test
    void latestRestatementWinsAndQuartersAreIgnored() {
        var facts = extractor.extract(facts(
                row("2024-01-01", "2024-12-31", 100, "a", 2024, "2025-02-01"),
                row("2024-01-01", "2024-12-31", 90, "b", 2025, "2026-02-01"),
                row("2024-10-01", "2024-12-31", 25, "b", 2025, "2026-02-02")));
        assertThat(facts).singleElement().satisfies(f -> {
            assertThat(f.amount()).isEqualByComparingTo(BigDecimal.valueOf(90));
            assertThat(f.accession()).isEqualTo("b");
        });
    }

    @Test
    void returnsNothingWithoutAnnualReports() {
        assertThat(extractor.extract(JSON.readTree("{\"facts\":{\"ifrs-full\":{}}}"))).isEmpty();
        assertThat(extractor.extract(JSON.readTree("{}"))).isEmpty();
    }

    private AnnualStatement year(JsonNode doc, int year) {
        List<AnnualStatement> all = AnnualStatement.from(doc.path("cik").asLong(), extractor.extract(doc));
        assertThat(all).isSortedAccordingTo((a, b) -> b.fiscalYear() - a.fiscalYear());
        return all.stream().filter(s -> s.fiscalYear() == year).findFirst().orElseThrow();
    }

    private static JsonNode real(String ticker) throws IOException {
        try (var in = new ClassPathResource("sec/facts-" + ticker + ".json").getInputStream()) {
            return JSON.readTree(in);
        }
    }

    private static Map<String, Object> row(String start, String end, long value, String accession, int year,
                                           String filed) {
        return Map.of("start", start, "end", LocalDate.parse(end).toString(), "val", value, "accn", accession,
                "fy", year, "form", "10-K", "filed", filed);
    }

    @SafeVarargs
    private static JsonNode facts(Map<String, Object>... rows) {
        return JSON.valueToTree(Map.of("facts", Map.of("us-gaap",
                Map.of("NetIncomeLoss", Map.of("units", Map.of("USD", List.of(rows)))))));
    }
}
