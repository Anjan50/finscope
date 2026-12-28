package com.finscope.watch;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import java.time.Instant;

@Entity
public class WatchlistItem {
    @Id
    private long cik;
    private String ticker;
    private Instant addedAt;

    protected WatchlistItem() {}

    public WatchlistItem(long cik, String ticker, Instant addedAt) {
        this.cik = cik;
        this.ticker = ticker;
        this.addedAt = addedAt;
    }

    public long getCik() { return cik; }
    public String getTicker() { return ticker; }
    public Instant getAddedAt() { return addedAt; }
}
