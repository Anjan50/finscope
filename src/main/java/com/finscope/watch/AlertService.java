package com.finscope.watch;

import com.finscope.company.Filing;
import com.finscope.financials.AnnualStatement;
import com.finscope.financials.FinancialChange;
import com.finscope.financials.Metric;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@Service
public class AlertService {
    private final AlertRepository alerts;
    private final WatchlistRepository watchlist;
    private final Clock clock;

    public AlertService(AlertRepository alerts, WatchlistRepository watchlist, Clock clock) {
        this.alerts = alerts;
        this.watchlist = watchlist;
        this.clock = clock;
    }

    /** Raises alerts for a watched company, never the same one twice. Returns how many were new. */
    @Transactional
    public int raise(long cik, List<Filing> newFilings, List<AnnualStatement> statements) {
        Optional<WatchlistItem> watched = watchlist.findById(cik);
        if (watched.isEmpty()) {
            return 0;
        }
        WatchlistItem item = watched.get();
        Instant now = clock.instant();
        List<Alert> candidates = new ArrayList<>();
        newFilings.forEach(filing -> candidates.add(Alert.newFiling(item, filing, now)));
        for (FinancialChange change : FinancialChange.detect(statements)) {
            AnnualStatement.Figure source = statements.getFirst().figures().get(Metric.valueOf(change.code()).key());
            candidates.add(Alert.change(item, change, source.sourceUrl(), now));
        }
        Set<String> seen = alerts.dedupeKeys(cik);
        List<Alert> fresh = candidates.stream().filter(a -> !seen.contains(a.dedupeKey())).toList();
        alerts.saveAll(fresh);
        return fresh.size();
    }

    @Transactional(readOnly = true)
    public List<Alert> newest(boolean unreadOnly, int limit) {
        return alerts.newest(unreadOnly, Limit.of(limit));
    }

    @Transactional
    public int markAllRead() {
        return alerts.markAllRead();
    }
}
