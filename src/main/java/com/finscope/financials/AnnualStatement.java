package com.finscope.financials;

import com.finscope.sec.SecLinks;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** One fiscal year of figures, keyed by {@link Metric#key()}. Figures a company did not report are absent. */
public record AnnualStatement(int fiscalYear, LocalDate periodEnd, Map<String, Figure> figures) {

    /** A value with enough detail to check it against the original filing. */
    public record Figure(BigDecimal amount, boolean derived, String concept, String form, LocalDate filedOn,
                         String sourceUrl) {}

    public BigDecimal amount(Metric metric) {
        Figure figure = figures.get(metric.key());
        return figure == null ? null : figure.amount();
    }

    /** Groups facts into statements, newest year first. */
    public static List<AnnualStatement> from(long cik, Collection<ExtractedFact> facts) {
        Map<Integer, AnnualStatement> byYear = new TreeMap<>(Comparator.reverseOrder());
        facts.stream().sorted(Comparator.comparing(ExtractedFact::metric)).forEach(f -> byYear
                .computeIfAbsent(f.fiscalYear(), y -> new AnnualStatement(y, f.periodEnd(), new LinkedHashMap<>()))
                .figures().put(f.metric().key(), new Figure(f.amount(), f.derived(), f.concept(), f.form(),
                        f.filedOn(), SecLinks.filingIndex(cik, f.accession()))));
        return new ArrayList<>(byYear.values());
    }
}
