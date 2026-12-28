package com.finscope.company;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import java.time.Instant;

@Entity
public class Company {
    @Id
    private long cik;
    private String name;
    private String industryCode;
    private String industry;
    private String fiscalYearEnd;
    private Instant refreshedAt;

    protected Company() {}

    public Company(long cik, String name, String industryCode, String industry, String fiscalYearEnd,
                   Instant refreshedAt) {
        this.cik = cik;
        this.name = name;
        this.industryCode = industryCode;
        this.industry = industry;
        this.fiscalYearEnd = fiscalYearEnd;
        this.refreshedAt = refreshedAt;
    }

    /** Banks, brokers and insurers (SIC 6000-6499) have balance sheets that ordinary ratios misread. */
    public boolean isBankOrInsurer() {
        return industryCode != null && industryCode.matches("6[0-4]\\d\\d");
    }

    public long getCik() { return cik; }
    public String getName() { return name; }
    public String getIndustry() { return industry; }
    public String getFiscalYearEnd() { return fiscalYearEnd; }
    public Instant getRefreshedAt() { return refreshedAt; }
}
