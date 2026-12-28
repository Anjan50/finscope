package com.finscope.company;

import com.finscope.FinScopeProperties;
import com.finscope.financials.AnnualStatement;
import com.finscope.financials.ExtractedFact;
import com.finscope.financials.FinancialFact;
import com.finscope.financials.FinancialFactRepository;
import com.finscope.financials.StatementExtractor;
import com.finscope.sec.SecClient;
import com.finscope.sec.SecUnavailableException;
import com.finscope.watch.AlertService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/** Keeps a local copy of each company's SEC data, fetching it the first time someone asks. */
@Service
public class CompanyService {
    private static final Logger log = LoggerFactory.getLogger(CompanyService.class);

    private final ListingDirectory directory;
    private final CompanyRepository companies;
    private final FilingRepository filings;
    private final FinancialFactRepository facts;
    private final StatementExtractor extractor;
    private final SecClient sec;
    private final AlertService alerts;
    private final TransactionTemplate transaction;
    private final FinScopeProperties properties;
    private final Clock clock;
    private final ConcurrentHashMap<Long, ReentrantLock> locks = new ConcurrentHashMap<>();

    public CompanyService(ListingDirectory directory, CompanyRepository companies, FilingRepository filings,
                          FinancialFactRepository facts, StatementExtractor extractor, SecClient sec,
                          AlertService alerts, TransactionTemplate transaction, FinScopeProperties properties,
                          Clock clock) {
        this.directory = directory;
        this.companies = companies;
        this.filings = filings;
        this.facts = facts;
        this.extractor = extractor;
        this.sec = sec;
        this.alerts = alerts;
        this.transaction = transaction;
        this.properties = properties;
        this.clock = clock;
    }

    public record CompanyData(Listing listing, Company company, List<AnnualStatement> statements) {}

    public record RefreshResult(String ticker, int newFilings, int newAlerts, Integer latestFiscalYear,
                                Instant refreshedAt) {}

    /** Returns stored data, fetching from SEC if there is none or it is out of date. */
    public CompanyData load(String ticker) {
        Listing listing = directory.require(ticker);
        if (!isFresh(listing.getCik())) {
            try {
                withLock(listing.getCik(), () -> {
                    // Another request may have fetched it while this one waited.
                    if (!isFresh(listing.getCik())) {
                        fetch(listing, true);
                    }
                });
            } catch (SecUnavailableException e) {
                if (!companies.existsById(listing.getCik())) {
                    throw e;
                }
                log.warn("Serving stored data for {}: {}", listing.getTicker(), e.getMessage());
            }
        }
        Company company = companies.findById(listing.getCik()).orElseThrow();
        return new CompanyData(listing, company, statements(listing.getCik()));
    }

    public long cikOf(String ticker) {
        return directory.require(ticker).getCik();
    }

    /** Fetches everything again, whatever its age. */
    public RefreshResult refresh(String ticker) {
        return update(directory.require(ticker), true);
    }

    /** Looks for new filings, downloading the much larger financial data only when it has changed. */
    public RefreshResult checkForFilings(String ticker) {
        return update(directory.require(ticker), false);
    }

    public List<Filing> filings(String ticker, String form, int limit) {
        long cik = load(ticker).company().getCik();
        return form == null || form.isBlank()
                ? filings.findByCikOrderByFiledOnDescAccessionDesc(cik, Limit.of(limit))
                : filings.findByCikAndFormOrderByFiledOnDescAccessionDesc(cik, form, Limit.of(limit));
    }

    private RefreshResult update(Listing listing, boolean everything) {
        RefreshResult[] result = new RefreshResult[1];
        withLock(listing.getCik(), () -> result[0] = fetch(listing, everything));
        return result[0];
    }

    private RefreshResult fetch(Listing listing, boolean everything) {
        long cik = listing.getCik();
        // Network calls stay outside the transaction so a slow response never holds a database connection.
        JsonNode submissions = sec.submissions(cik).orElseThrow(() ->
                new SecUnavailableException("SEC has no filings for " + listing.getTicker() + "."));
        List<Filing> received = SubmissionsReader.filings(cik, submissions);
        Optional<List<ExtractedFact>> newFacts = everything || hasUnreadAnnualReport(cik, received)
                ? Optional.of(sec.companyFacts(cik).map(extractor::extract).orElse(List.of()))
                : Optional.empty();
        Instant now = clock.instant();

        return transaction.execute(tx -> {
            boolean firstFetch = !companies.existsById(cik);
            companies.saveAndFlush(SubmissionsReader.company(cik, submissions,
                    // A filings-only check leaves the financial data as old as it was.
                    newFacts.isPresent() || firstFetch ? now : companies.findById(cik).orElseThrow().getRefreshedAt()));

            Set<String> known = filings.accessions(cik);
            List<Filing> added = received.stream().filter(f -> !known.contains(f.getAccession())).toList();
            filings.saveAll(added);
            newFacts.ifPresent(found -> {
                facts.deleteAllForCompany(cik);
                facts.saveAll(found.stream().map(fact -> new FinancialFact(cik, fact)).toList());
            });

            List<AnnualStatement> statements = statements(cik);
            // On the first fetch every filing is new to FinScope but not to anyone else.
            int newAlerts = alerts.raise(cik, firstFetch ? List.of() : added, statements);
            return new RefreshResult(listing.getTicker(), added.size(), newAlerts,
                    statements.isEmpty() ? null : statements.getFirst().fiscalYear(), now);
        });
    }

    /** SEC publishes a filing before its figures, so keep checking until the figures catch up. */
    private boolean hasUnreadAnnualReport(long cik, List<Filing> received) {
        LocalDate read = facts.latestFiledOn(cik);
        return read != null && received.stream()
                .anyMatch(f -> f.getForm().equals("10-K") && f.getFiledOn().isAfter(read));
    }

    private List<AnnualStatement> statements(long cik) {
        return AnnualStatement.from(cik,
                facts.findByCikOrderByPeriodEndDesc(cik).stream().map(FinancialFact::toFact).toList());
    }

    private boolean isFresh(long cik) {
        Instant oldest = clock.instant().minus(properties.cacheTtl());
        return companies.findById(cik).map(c -> c.getRefreshedAt().isAfter(oldest)).orElse(false);
    }

    private void withLock(long cik, Runnable action) {
        ReentrantLock lock = locks.computeIfAbsent(cik, k -> new ReentrantLock());
        lock.lock();
        try {
            action.run();
        } finally {
            lock.unlock();
        }
    }
}
