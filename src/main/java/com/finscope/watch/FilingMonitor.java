package com.finscope.watch;

import com.finscope.FinScopeProperties;
import com.finscope.company.CompanyService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Regularly checks SEC for new filings from watched companies. */
@Component
public class FilingMonitor {
    private static final Logger log = LoggerFactory.getLogger(FilingMonitor.class);

    private final WatchlistRepository watchlist;
    private final CompanyService companies;
    private final boolean enabled;

    public FilingMonitor(WatchlistRepository watchlist, CompanyService companies, FinScopeProperties properties) {
        this.watchlist = watchlist;
        this.companies = companies;
        this.enabled = properties.monitor().enabled();
    }

    @Scheduled(initialDelayString = "PT30S", fixedDelayString = "${finscope.monitor.interval}")
    void scheduledCheck() {
        if (enabled) {
            checkAll();
        }
    }

    public void checkAll() {
        for (WatchlistItem item : watchlist.findAllByOrderByTicker()) {
            try {
                var result = companies.checkForFilings(item.getTicker());
                if (result.newAlerts() > 0) {
                    log.info("{}: {} new alerts", item.getTicker(), result.newAlerts());
                }
            } catch (RuntimeException e) {
                // One company failing must not stop the others from being checked.
                log.warn("Could not check {} for filings: {}", item.getTicker(), e.getMessage());
            }
        }
    }
}
