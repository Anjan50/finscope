package com.finscope.financials;

import java.math.BigDecimal;
import java.time.LocalDate;

public record ExtractedFact(int fiscalYear, LocalDate periodEnd, Metric metric, BigDecimal amount, String concept,
                            String accession, String form, LocalDate filedOn, boolean derived) {}
