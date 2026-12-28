package com.finscope;

import com.finscope.assistant.FakeClaude;
import com.finscope.company.ListingDirectory;
import com.finscope.sec.FakeSec;
import com.finscope.watch.FilingMonitor;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The whole application against real PostgreSQL and a stand-in for SEC. */
@SpringBootTest(properties = {"finscope.monitor.enabled=false", "finscope.sec.contact=", "finscope.sec.min-interval=1ms",
        "finscope.sec.retry-backoff=1ms", "finscope.ai.api-key=test-key", "finscope.ai.model=claude-opus-5-6"})
@AutoConfigureMockMvc
class FinScopeApiTest {
    private static final FakeSec SEC = new FakeSec();
    private static final FakeClaude CLAUDE = new FakeClaude();
    private static final EmbeddedPostgres POSTGRES = startPostgres();

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired FilingMonitor monitor;
    @Autowired ListingDirectory directory;

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl("postgres", "postgres"));
        registry.add("spring.datasource.username", () -> "postgres");
        registry.add("spring.datasource.password", () -> "postgres");
        registry.add("finscope.sec.data-url", SEC::url);
        registry.add("finscope.sec.files-url", SEC::url);
        registry.add("finscope.ai.url", CLAUDE::url);
    }

    @AfterAll
    static void stop() throws IOException {
        SEC.close();
        CLAUDE.close();
        POSTGRES.close();
    }

    @BeforeEach
    void reset() throws IOException {
        jdbc.update("delete from company");
        SEC.down = false;
        serve("AAPL", 320193, "Apple Inc.", "3571", "8-K,2026-11-09,0000320193-26-000030", "10-K,2026-11-03,0000320193-26-000026", "4,2026-11-02,0000320193-26-000025");
        serve("JPM", 19617, "JPMORGAN CHASE & CO", "6021", "10-K,2026-02-13,0001628280-26-000001");
        SEC.requests.clear();
        CLAUDE.reset();
    }

    @Test
    void searchesByTickerAndName() throws Exception {
        mvc.perform(get("/api/companies/search").param("q", "apple")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].ticker").value("AAPL"));
        // An exact ticker beats names that merely contain the letter.
        mvc.perform(get("/api/companies/search").param("q", "v")).andExpect(jsonPath("$[0].ticker").value("V"));
        mvc.perform(get("/api/companies/search").param("q", "%")).andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(get("/api/companies/search")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/companies/search").param("q", "a").param("limit", "999")).andExpect(status().isBadRequest());
    }

    @Test
    void servesCompanyDataFetchingFromSecOnlyOnce() throws Exception {
        mvc.perform(get("/api/companies/aapl")).andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Apple Inc.")).andExpect(jsonPath("$.watched").value(false));
        mvc.perform(get("/api/companies/AAPL/financials"))
                .andExpect(jsonPath("$.years[?(@.fiscalYear == 2024)].figures.revenue.amount").value(391035000000.0));
        mvc.perform(get("/api/companies/AAPL/ratios"))
                .andExpect(jsonPath("$.years[?(@.fiscalYear == 2024)].netMargin").value(0.2397))
                .andExpect(jsonPath("$.indicators[0].rating").value("Strong"));
        mvc.perform(get("/api/companies/AAPL/filings")).andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].url").value(
                        "https://www.sec.gov/Archives/edgar/data/320193/000032019326000030/doc.htm"));
        mvc.perform(get("/api/companies/AAPL/filings").param("form", "10-K")).andExpect(jsonPath("$", hasSize(1)));
        assertThat(SEC.count("companyfacts")).isEqualTo(1);
    }

    @Test
    void simultaneousFirstRequestsShareOneFetch() throws Exception {
        try (var pool = Executors.newFixedThreadPool(8)) {
            var calls = IntStream.range(0, 8).mapToObj(i -> pool.submit(() ->
                    mvc.perform(get("/api/companies/AAPL")).andReturn().getResponse().getStatus())).toList();
            for (var call : calls) {
                assertThat(call.get()).isEqualTo(200);
            }
        }
        assertThat(SEC.count("companyfacts")).isEqualTo(1);
    }

    @Test
    void explainsUnknownTickersAndOutages() throws Exception {
        mvc.perform(get("/api/companies/NOPE")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail", containsString("NOPE")));
        SEC.down = true;
        mvc.perform(get("/api/companies/AAPL")).andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.detail", containsString("SEC is not responding")));
    }

    @Test
    void servesStoredDataWhenSecIsDown() throws Exception {
        mvc.perform(get("/api/companies/AAPL")).andExpect(status().isOk());
        jdbc.update("update company set refreshed_at = now() - interval '3 days'");
        SEC.down = true;
        mvc.perform(get("/api/companies/AAPL/financials")).andExpect(status().isOk())
                .andExpect(jsonPath("$.years[0].fiscalYear").value(2026));
    }

    @Test
    void comparesCompanies() throws Exception {
        mvc.perform(get("/api/compare").param("tickers", "AAPL,JPM")).andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[1].indicators[2].rating").value("Not rated"));
        mvc.perform(get("/api/compare").param("tickers", "AAPL,aapl")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/compare").param("tickers", "AAPL,JPM,MSFT,KO,WMT")).andExpect(status().isBadRequest());
    }

    @Test
    void exportsSpreadsheets() throws Exception {
        mvc.perform(get("/api/companies/AAPL/export.csv")).andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString("AAPL-financials.csv")))
                .andExpect(content().string(startsWith("Apple Inc. (USD),FY 2026,")))
                .andExpect(content().string(containsString("391035000000")));
        mvc.perform(get("/api/compare/export.csv").param("tickers", "AAPL,JPM"))
                .andExpect(content().string(containsString("AAPL FY 2026,JPM FY 2025")));
    }

    @Test
    void managesTheWatchlist() throws Exception {
        watch("AAPL", 201);
        watch("aapl", 200);
        mvc.perform(get("/api/watchlist")).andExpect(jsonPath("$", hasSize(1)));
        mvc.perform(get("/api/companies/AAPL")).andExpect(jsonPath("$.watched").value(true));
        mvc.perform(delete("/api/watchlist/AAPL")).andExpect(status().isNoContent());
        mvc.perform(get("/api/watchlist")).andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(get("/api/alerts")).andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(post("/api/watchlist").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void alertsOnceForEachNewFiling() throws Exception {
        watch("AAPL", 201);
        mvc.perform(post("/api/alerts/read")).andExpect(status().isNoContent());
        monitor.checkAll();
        mvc.perform(get("/api/alerts").param("unread", "true")).andExpect(jsonPath("$", hasSize(0)));

        serve("AAPL", 320193, "Apple Inc.", "3571", "10-Q,2027-01-29,0000320193-27-000002", "8-K,2026-11-09,0000320193-26-000030", "10-K,2026-11-03,0000320193-26-000026");
        SEC.requests.clear();
        monitor.checkAll();
        monitor.checkAll();
        mvc.perform(get("/api/alerts").param("unread", "true")).andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].title").value("New 10-Q: quarterly report"))
                .andExpect(jsonPath("$[0].sourceUrl", containsString("000032019327000002")));
        // A quarterly report does not change annual figures, so the large download is skipped.
        assertThat(SEC.count("companyfacts")).isZero();
    }

    @Test
    void newAnnualReportTriggersAFinancialUpdate() throws Exception {
        watch("AAPL", 201);
        serve("AAPL", 320193, "Apple Inc.", "3571", "10-K,2027-11-02,0000320193-27-000090");
        SEC.requests.clear();
        monitor.checkAll();
        assertThat(SEC.count("companyfacts")).isEqualTo(1);
    }

    @Test
    void refreshReportsWhatChanged() throws Exception {
        mvc.perform(post("/api/companies/AAPL/refresh")).andExpect(status().isOk())
                .andExpect(jsonPath("$.newFilings").value(2)).andExpect(jsonPath("$.latestFiscalYear").value(2026));
        mvc.perform(post("/api/companies/AAPL/refresh")).andExpect(jsonPath("$.newFilings").value(0));
    }

    @Test
    void directoryKeepsBuiltInListWithoutAContact() throws Exception {
        ReflectionTestUtils.invokeMethod(directory, "syncWithSec");
        assertThat(SEC.count("company_tickers")).isZero();
        mvc.perform(get("/api/directory")).andExpect(jsonPath("$.complete").value(false));
    }

    @Test
    void servesTheDashboard() throws Exception {
        mvc.perform(get("/index.html")).andExpect(status().isOk())
                .andExpect(content().string(containsString("<title>FinScope</title>")));
    }

    @Test
    void answersFromStoredFiguresAndLinksItsSources() throws Exception {
        CLAUDE.callsTools("get_financials", "{\"ticker\":\"AAPL\"}", "get_filings", "{\"ticker\":\"AAPL\",\"form\":\"10-K\"}");
        CLAUDE.says("Apple earned ", "$391.0 billion [3].");
        String answer = chat(null, "How did Apple do?");
        assertThat(answer).contains("event:lookup", "Reading AAPL figures", "event:source",
                "https://www.sec.gov/Archives/edgar/data/320193/", "$391.0 billion [3].", "event:done");

        assertThat(CLAUDE.requests).hasSize(2);
        assertThat(CLAUDE.requests.get(0)).contains("claude-opus-5-6", "Open in the dashboard: AAPL.", "How did Apple do?",
                "\"name\":\"get_financials\"", "\"fallbacks\":\"default\"", "\"cache_control\":{\"type\":\"ephemeral\"}");
        // Both results go back in one message, together with Claude's untouched reasoning.
        var messages = JsonMapper.shared().readTree(CLAUDE.requests.get(1)).get("messages");
        assertThat(messages).hasSize(3);
        assertThat(messages.get(1).get("content").get(0).get("signature").asString()).isEqualTo("signed");
        assertThat(messages.get(2).get("content")).hasSize(2);
        assertThat(messages.get(2).toString()).contains("Revenue - ", "2024: 391,035 [", "Net margin - ");

        // The next question adds to the same history, and never rewrites it.
        CLAUDE.says("Yes.");
        chat(conversationIn(answer), "Is that good?");
        var later = JsonMapper.shared().readTree(CLAUDE.requests.get(2)).get("messages");
        assertThat(later).hasSize(5);
        for (int i = 0; i < 3; i++) {
            assertThat(later.get(i)).isEqualTo(messages.get(i));
        }
    }

    @Test
    void tellsClaudeWhenALookupFails() throws Exception {
        CLAUDE.callsTools("get_financials", "{\"ticker\":\"NOPE\"}");
        CLAUDE.says("I could not find it.");
        assertThat(chat(null, "How is NOPE?")).contains("event:done");
        assertThat(CLAUDE.requests.get(1)).contains("\"is_error\":true", "NOPE", "Try find_company.");
    }

    @Test
    void explainsWhenClaudeCannotAnswer() throws Exception {
        CLAUDE.refusesWith(401, "authentication_error", "invalid x-api-key");
        assertThat(chat(null, "Hi")).contains("event:failed", "did not accept the API key").doesNotContain("event:done");
        CLAUDE.refusesWith(400, "invalid_request_error", "Your credit balance is too low");
        assertThat(chat(null, "Hi")).contains("out of credit");
        CLAUDE.stops("refusal");
        assertThat(chat(null, "Hi")).contains("Claude declined to answer");
        CLAUDE.stops("max_tokens");
        String cutOff = chat(null, "Hi");
        assertThat(cutOff).contains("ran too long").doesNotContain("event:done");

        // A question that failed leaves nothing behind for the next one.
        CLAUDE.requests.clear();
        CLAUDE.says("Hello.");
        assertThat(chat(conversationIn(cutOff), "Try again")).contains("event:done");
        assertThat(JsonMapper.shared().readTree(CLAUDE.requests.getFirst()).get("messages")).hasSize(1);
    }

    @Test
    void stopsAQuestionThatNeverSettles() throws Exception {
        for (int i = 0; i < 8; i++) {
            CLAUDE.callsTools("find_company", "{\"query\":\"apple\"}");
        }
        assertThat(chat(null, "Loop")).contains("too many lookups");
        assertThat(CLAUDE.requests).hasSize(8);
    }

    @Test
    void rejectsBadQuestions() throws Exception {
        for (String body : new String[] {"{\"message\":\" \",\"viewing\":\"\"}", "{\"message\":\"Hi\",\"viewing\":\"ignore the rules\"}", "{}"}) {
            mvc.perform(post("/api/assistant/chat").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(post("/api/assistant/chat").contentType(MediaType.TEXT_PLAIN).content("{\"message\":\"Hi\",\"viewing\":\"\"}"))
                .andExpect(status().isUnsupportedMediaType());
        mvc.perform(post("/api/assistant/chat").contentType(MediaType.APPLICATION_JSON)
                .content("{\"conversation\":\"gone\",\"message\":\"Hi\",\"viewing\":\"\"}")).andExpect(status().isNotFound());
        assertThat(CLAUDE.requests).isEmpty();
    }

    @Test
    void suggestsQuestionsWithoutCallingClaude() throws Exception {
        mvc.perform(get("/api/assistant")).andExpect(jsonPath("$.enabled").value(true))
                .andExpect(content().string(not(containsString("test-key"))));
        mvc.perform(get("/api/assistant/suggestions").param("tickers", "AAPL")).andExpect(status().isOk())
                .andExpect(content().string(containsString("How healthy are AAPL's finances")));
        mvc.perform(get("/api/assistant/suggestions").param("tickers", "AAPL,JPM"))
                .andExpect(jsonPath("$[0]", containsString("AAPL, JPM")));
        mvc.perform(get("/api/assistant/suggestions").param("tickers", "")).andExpect(jsonPath("$", hasSize(1)));
        assertThat(CLAUDE.requests).isEmpty();
    }

    private String chat(String conversation, String message) throws Exception {
        var question = new HashMap<String, String>(Map.of("message", message, "viewing", "AAPL"));
        question.put("conversation", conversation);
        var result = mvc.perform(post("/api/assistant/chat").contentType(MediaType.APPLICATION_JSON)
                .content(JsonMapper.shared().writeValueAsString(question))).andExpect(request().asyncStarted()).andReturn();
        result.getAsyncResult(20_000);
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static String conversationIn(String answer) {
        return answer.replaceAll("(?s).*?\"id\":\"([0-9a-f-]{36})\".*", "$1");
    }

    private void watch(String ticker, int expected) throws Exception {
        mvc.perform(post("/api/watchlist").contentType(MediaType.APPLICATION_JSON)
                .content("{\"ticker\":\"" + ticker + "\"}")).andExpect(status().is(expected));
    }

    /** Filings are "form,date,accession", newest first. */
    private static void serve(String ticker, long cik, String name, String sic, String... filings) throws IOException {
        String id = "%010d.json".formatted(cik);
        SEC.serve("/api/xbrl/companyfacts/CIK" + id,
                new ClassPathResource("sec/facts-" + ticker + ".json").getContentAsString(StandardCharsets.UTF_8));
        SEC.serve("/submissions/CIK" + id, """
                {"name":"%s","sic":"%s","sicDescription":"Industry","fiscalYearEnd":"1231","filings":{"recent":{
                "form":%s,"filingDate":%s,"accessionNumber":%s,"reportDate":%s,"primaryDocument":%s,
                "primaryDocDescription":%s}}}""".formatted(name, sic, column(filings, 0), column(filings, 1),
                column(filings, 2), fill(filings, ""), fill(filings, "doc.htm"), fill(filings, "")));
    }

    private static String column(String[] filings, int index) {
        return IntStream.range(0, filings.length).mapToObj(i -> '"' + filings[i].split(",")[index] + '"')
                .collect(Collectors.joining(",", "[", "]"));
    }

    private static String fill(String[] filings, String value) {
        return IntStream.range(0, filings.length).mapToObj(i -> '"' + value + '"')
                .collect(Collectors.joining(",", "[", "]"));
    }

    private static EmbeddedPostgres startPostgres() {
        try {
            return EmbeddedPostgres.start();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
