package com.finscope.financials;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "financial_fact")
public class FinancialFact {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private long cik;
    private int fiscalYear;
    private LocalDate periodEnd;
    @Enumerated(EnumType.STRING)
    private Metric metric;
    private BigDecimal amount;
    private String concept;
    private String accession;
    private String form;
    private LocalDate filedOn;
    private boolean derived;

    protected FinancialFact() {}

    public FinancialFact(long cik, ExtractedFact fact) {
        this.cik = cik;
        this.fiscalYear = fact.fiscalYear();
        this.periodEnd = fact.periodEnd();
        this.metric = fact.metric();
        this.amount = fact.amount();
        this.concept = fact.concept();
        this.accession = fact.accession();
        this.form = fact.form();
        this.filedOn = fact.filedOn();
        this.derived = fact.derived();
    }

    public ExtractedFact toFact() {
        return new ExtractedFact(fiscalYear, periodEnd, metric, amount, concept, accession, form, filedOn, derived);
    }
}
