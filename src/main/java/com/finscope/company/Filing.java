package com.finscope.company;

import com.finscope.sec.SecLinks;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import java.time.LocalDate;

@Entity
public class Filing {
    @Id
    private String accession;
    private long cik;
    private String form;
    private LocalDate filedOn;
    private LocalDate reportDate;
    private String description;
    private String primaryDocument;

    protected Filing() {}

    public Filing(String accession, long cik, String form, LocalDate filedOn, LocalDate reportDate,
                  String description, String primaryDocument) {
        this.accession = accession;
        this.cik = cik;
        this.form = form;
        this.filedOn = filedOn;
        this.reportDate = reportDate;
        this.description = description;
        this.primaryDocument = primaryDocument;
    }

    public String url() {
        return SecLinks.document(cik, accession, primaryDocument);
    }

    /** What the form is, for people who do not know SEC form numbers. */
    public String title() {
        String title = switch (form.replace("/A", "")) {
            case "10-K", "20-F", "40-F" -> "Annual report";
            case "10-Q" -> "Quarterly report";
            case "8-K" -> "Company news";
            case "6-K" -> "Foreign company report";
            case "DEF 14A" -> "Proxy statement";
            default -> form;
        };
        return form.endsWith("/A") ? title + " (amended)" : title;
    }

    public String getAccession() { return accession; }
    public String getForm() { return form; }
    public LocalDate getFiledOn() { return filedOn; }
    public LocalDate getReportDate() { return reportDate; }
}
