package com.finscope.company;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

/** A ticker in the searchable directory. */
@Entity
public class Listing {
    @Id
    private String ticker;
    private long cik;
    private String name;
    private String exchange;

    protected Listing() {}

    public Listing(String ticker, long cik, String name, String exchange) {
        this.ticker = ticker;
        this.cik = cik;
        this.name = name;
        this.exchange = exchange;
    }

    public String getTicker() { return ticker; }
    public long getCik() { return cik; }
    public String getName() { return name; }
    public String getExchange() { return exchange; }
}
