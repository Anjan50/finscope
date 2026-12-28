package com.finscope.api;

import com.finscope.company.CompanyService;
import com.finscope.company.CompanyService.RefreshResult;
import com.finscope.company.ListingDirectory;
import com.finscope.financials.FinancialChange;
import com.finscope.watch.WatchlistRepository;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class CompanyController {
    static final int MAX_COMPARED = 4;

    private final CompanyService companies;
    private final ListingDirectory directory;
    private final WatchlistRepository watchlist;

    public CompanyController(CompanyService companies, ListingDirectory directory, WatchlistRepository watchlist) {
        this.companies = companies;
        this.directory = directory;
        this.watchlist = watchlist;
    }

    @GetMapping("/directory")
    public ListingDirectory.Status directory() {
        return directory.status();
    }

    @GetMapping("/companies/search")
    public List<Views.CompanySummary> search(@RequestParam @Size(max = 100) String q,
                                             @RequestParam(defaultValue = "10") @Min(1) @Max(50) int limit) {
        return directory.search(q, limit).stream().map(Views.CompanySummary::of).toList();
    }

    @GetMapping("/companies/{ticker}")
    public Views.CompanyProfile company(@PathVariable String ticker) {
        var data = companies.load(ticker);
        return Views.CompanyProfile.of(data, watchlist.existsById(data.company().getCik()));
    }

    @GetMapping("/companies/{ticker}/financials")
    public Views.Financials financials(@PathVariable String ticker) {
        var data = companies.load(ticker);
        return new Views.Financials(data.listing().getTicker(), "USD", data.statements());
    }

    @GetMapping("/companies/{ticker}/ratios")
    public Views.RatioReport ratios(@PathVariable String ticker) {
        return Views.RatioReport.of(companies.load(ticker));
    }

    @GetMapping("/companies/{ticker}/changes")
    public List<FinancialChange> changes(@PathVariable String ticker) {
        return FinancialChange.detect(companies.load(ticker).statements());
    }

    @GetMapping("/companies/{ticker}/filings")
    public List<Views.FilingView> filings(@PathVariable String ticker,
                                          @RequestParam(required = false) @Size(max = 24) String form,
                                          @RequestParam(defaultValue = "20") @Min(1) @Max(200) int limit) {
        return companies.filings(ticker, form, limit).stream().map(Views.FilingView::of).toList();
    }

    @PostMapping("/companies/{ticker}/refresh")
    public RefreshResult refresh(@PathVariable String ticker) {
        return companies.refresh(ticker);
    }

    @GetMapping(value = "/companies/{ticker}/export.csv", produces = "text/csv")
    public ResponseEntity<String> export(@PathVariable String ticker) {
        var data = companies.load(ticker);
        return CsvReport.download(data.listing().getTicker() + "-financials.csv", CsvReport.company(data));
    }

    @GetMapping("/compare")
    public List<Views.ComparedCompany> compare(@RequestParam List<String> tickers) {
        return load(tickers).stream().map(Views.ComparedCompany::of).toList();
    }

    @GetMapping(value = "/compare/export.csv", produces = "text/csv")
    public ResponseEntity<String> exportComparison(@RequestParam List<String> tickers) {
        return CsvReport.download("comparison.csv", CsvReport.comparison(load(tickers)));
    }

    private List<CompanyService.CompanyData> load(List<String> tickers) {
        Map<Long, String> distinct = new LinkedHashMap<>();
        tickers.stream().flatMap(t -> Arrays.stream(t.split(","))).filter(t -> !t.isBlank())
                .limit(20).forEach(t -> distinct.putIfAbsent(companies.cikOf(t), t));
        if (distinct.size() < 2 || distinct.size() > MAX_COMPARED) {
            throw new BadRequestException("Choose 2 to " + MAX_COMPARED + " different companies to compare.");
        }
        return distinct.values().stream().map(companies::load).toList();
    }
}
