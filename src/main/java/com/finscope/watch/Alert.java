package com.finscope.watch;

import com.finscope.company.Filing;
import com.finscope.financials.FinancialChange;
import com.finscope.financials.Indicator;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

import java.time.Instant;

@Entity
public class Alert {
    public enum Type { NEW_FILING, FINANCIAL_CHANGE }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private long cik;
    private String ticker;
    @Enumerated(EnumType.STRING)
    private Type type;
    @Enumerated(EnumType.STRING)
    private Indicator.Tone severity;
    private String title;
    private String detail;
    private String sourceUrl;
    private String dedupeKey;
    private Instant createdAt;
    @Column(name = "is_read")
    private boolean read;

    protected Alert() {}

    static Alert newFiling(WatchlistItem item, Filing filing, Instant now) {
        return new Alert(item, Type.NEW_FILING, Indicator.Tone.NEUTRAL,
                "New %s: %s".formatted(filing.getForm(), filing.title().toLowerCase()),
                "Filed on " + filing.getFiledOn() + ".", filing.url(), "filing:" + filing.getAccession(), now);
    }

    static Alert change(WatchlistItem item, FinancialChange change, String sourceUrl, Instant now) {
        return new Alert(item, Type.FINANCIAL_CHANGE, change.tone(), change.title(), change.detail(), sourceUrl,
                "change:%d:%d:%s".formatted(item.getCik(), change.fiscalYear(), change.code()), now);
    }

    private Alert(WatchlistItem item, Type type, Indicator.Tone severity, String title, String detail,
                  String sourceUrl, String dedupeKey, Instant now) {
        this.cik = item.getCik();
        this.ticker = item.getTicker();
        this.type = type;
        this.severity = severity;
        this.title = title;
        this.detail = detail;
        this.sourceUrl = sourceUrl;
        this.dedupeKey = dedupeKey;
        this.createdAt = now;
    }

    public Long getId() { return id; }
    public String getTicker() { return ticker; }
    public Type getType() { return type; }
    public Indicator.Tone getSeverity() { return severity; }
    public String getTitle() { return title; }
    public String getDetail() { return detail; }
    public String getSourceUrl() { return sourceUrl; }
    public Instant getCreatedAt() { return createdAt; }
    public boolean isRead() { return read; }
    String dedupeKey() { return dedupeKey; }
}
