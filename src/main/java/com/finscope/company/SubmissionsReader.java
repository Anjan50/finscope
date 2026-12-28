package com.finscope.company;

import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Reads SEC's submissions document, which stores filings as parallel arrays. */
final class SubmissionsReader {
    /** Skips insider trades and other forms that say little about a company's finances. */
    private static final Set<String> FORMS = Set.of("10-K", "10-K/A", "10-Q", "10-Q/A", "8-K", "8-K/A",
            "20-F", "20-F/A", "40-F", "40-F/A", "6-K", "6-K/A", "DEF 14A");

    private SubmissionsReader() {}

    static Company company(long cik, JsonNode doc, Instant now) {
        return new Company(cik, text(doc, "name", 255), text(doc, "sic", 8), text(doc, "sicDescription", 255),
                text(doc, "fiscalYearEnd", 4), now);
    }

    static List<Filing> filings(long cik, JsonNode doc) {
        JsonNode recent = doc.path("filings").path("recent");
        JsonNode accessions = recent.path("accessionNumber");
        List<Filing> filings = new ArrayList<>();
        for (int i = 0; i < accessions.size(); i++) {
            String form = recent.path("form").path(i).asString("");
            if (FORMS.contains(form)) {
                filings.add(new Filing(accessions.path(i).asString(), cik, form,
                        LocalDate.parse(recent.path("filingDate").path(i).asString()),
                        date(recent.path("reportDate").path(i).asString("")),
                        clip(recent.path("primaryDocDescription").path(i).asString(""), 255),
                        clip(recent.path("primaryDocument").path(i).asString(""), 255)));
            }
        }
        return filings;
    }

    private static LocalDate date(String value) {
        return value.isBlank() ? null : LocalDate.parse(value);
    }

    private static String text(JsonNode node, String field, int max) {
        return clip(node.path(field).asString(""), max);
    }

    private static String clip(String value, int max) {
        return value.length() > max ? value.substring(0, max) : value;
    }
}
