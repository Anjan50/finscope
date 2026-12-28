package com.finscope.financials;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/** A year-on-year move big enough to be worth a look. The code is the {@link Metric} that moved. */
public record FinancialChange(String code, Indicator.Tone tone, String title, String detail, int fiscalYear) {
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /** Compares the newest year with the one before. Expects statements newest first. */
    public static List<FinancialChange> detect(List<AnnualStatement> statements) {
        if (statements.size() < 2 || statements.get(1).fiscalYear() != statements.get(0).fiscalYear() - 1) {
            return List.of();
        }
        AnnualStatement now = statements.get(0);
        AnnualStatement before = statements.get(1);
        List<FinancialChange> changes = new ArrayList<>();
        growth(changes, "REVENUE", Metric.REVENUE, "0.15", true, now, before);
        profit(changes, now, before);
        growth(changes, "TOTAL_LIABILITIES", Metric.TOTAL_LIABILITIES, "0.20", false, now, before);
        growth(changes, "LONG_TERM_DEBT", Metric.LONG_TERM_DEBT, "0.30", false, now, before);
        cashFlow(changes, now, before);
        return changes;
    }

    private static void profit(List<FinancialChange> out, AnnualStatement now, AnnualStatement before) {
        BigDecimal current = now.amount(Metric.NET_INCOME);
        BigDecimal previous = before.amount(Metric.NET_INCOME);
        if (current == null || previous == null) {
            return;
        }
        if (previous.signum() >= 0 && current.signum() < 0) {
            out.add(change("NET_INCOME", Indicator.Tone.BAD, "Swung to a loss", current, previous, now));
        } else if (previous.signum() < 0 && current.signum() >= 0) {
            out.add(change("NET_INCOME", Indicator.Tone.GOOD, "Returned to profit", current, previous, now));
        } else if (previous.signum() > 0) {
            growth(out, "NET_INCOME", Metric.NET_INCOME, "0.25", true, now, before);
        }
    }

    private static void cashFlow(List<FinancialChange> out, AnnualStatement now, AnnualStatement before) {
        BigDecimal current = now.amount(Metric.OPERATING_CASH_FLOW);
        BigDecimal previous = before.amount(Metric.OPERATING_CASH_FLOW);
        if (current != null && previous != null && previous.signum() >= 0 && current.signum() < 0) {
            out.add(change("OPERATING_CASH_FLOW", Indicator.Tone.BAD, "Operating cash flow turned negative",
                    current, previous, now));
        }
    }

    private static void growth(List<FinancialChange> out, String code, Metric metric, String threshold,
                               boolean risingIsGood, AnnualStatement now, AnnualStatement before) {
        BigDecimal current = now.amount(metric);
        BigDecimal previous = before.amount(metric);
        if (current == null || previous == null || previous.signum() <= 0) {
            return;
        }
        BigDecimal rate = current.subtract(previous).divide(previous, 4, RoundingMode.HALF_UP);
        if (rate.abs().compareTo(new BigDecimal(threshold)) < 0) {
            return;
        }
        boolean rose = rate.signum() > 0;
        String title = "%s %s %s%%".formatted(metric.label(), rose ? "rose" : "fell",
                rate.abs().multiply(HUNDRED).setScale(0, RoundingMode.HALF_UP));
        out.add(change(code, rose == risingIsGood ? Indicator.Tone.GOOD : Indicator.Tone.WARNING, title,
                current, previous, now));
    }

    private static FinancialChange change(String code, Indicator.Tone tone, String title, BigDecimal current,
                                          BigDecimal previous, AnnualStatement now) {
        return new FinancialChange(code, tone, title, "From %s to %s in fiscal %d.".formatted(money(previous),
                money(current), now.fiscalYear()), now.fiscalYear());
    }

    static String money(BigDecimal amount) {
        BigDecimal size = amount.abs();
        String sign = amount.signum() < 0 ? "-$" : "$";
        if (size.compareTo(new BigDecimal("1e12")) >= 0) return sign + scaled(size, 12) + "T";
        if (size.compareTo(new BigDecimal("1e9")) >= 0) return sign + scaled(size, 9) + "B";
        return sign + scaled(size, 6) + "M";
    }

    private static String scaled(BigDecimal amount, int digits) {
        return amount.movePointLeft(digits).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
