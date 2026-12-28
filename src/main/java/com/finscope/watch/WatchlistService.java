package com.finscope.watch;

import com.finscope.company.CompanyService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.List;

@Service
public class WatchlistService {
    private final WatchlistRepository watchlist;
    private final AlertRepository alertRepository;
    private final AlertService alerts;
    private final CompanyService companies;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public WatchlistService(WatchlistRepository watchlist, AlertRepository alertRepository, AlertService alerts,
                            CompanyService companies, TransactionTemplate transaction, Clock clock) {
        this.watchlist = watchlist;
        this.alertRepository = alertRepository;
        this.alerts = alerts;
        this.companies = companies;
        this.transaction = transaction;
        this.clock = clock;
    }

    public List<WatchlistItem> all() {
        return watchlist.findAllByOrderByTicker();
    }

    /** Adding a company twice changes nothing. Returns true if it was not watched before. */
    public boolean add(String ticker) {
        var data = companies.load(ticker);
        long cik = data.company().getCik();
        return Boolean.TRUE.equals(transaction.execute(tx -> {
            if (watchlist.existsById(cik)) {
                return false;
            }
            watchlist.save(new WatchlistItem(cik, data.listing().getTicker(), clock.instant()));
            alerts.raise(cik, List.of(), data.statements());
            return true;
        }));
    }

    /** Also clears the company's alerts. Removing a company that is not watched does nothing. */
    public void remove(String ticker) {
        long cik = companies.cikOf(ticker);
        transaction.executeWithoutResult(tx -> {
            alertRepository.deleteAllForCompany(cik);
            watchlist.deleteById(cik);
        });
    }
}
