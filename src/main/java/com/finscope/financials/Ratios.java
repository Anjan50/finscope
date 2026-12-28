package com.finscope.financials;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * Ratios for one fiscal year, as fractions (0.24 is 24%). A ratio is null when the company did not
 * report an input or when the result would mislead, such as return on negative equity.
 */
public record Ratios(int fiscalYear, BigDecimal netMargin, BigDecimal operatingMargin, BigDecimal returnOnAssets,
                     BigDecimal returnOnEquity, BigDecimal liabilitiesToAssets, BigDecimal currentRatio,
                     BigDecimal debtToEquity, BigDecimal revenueGrowth, BigDecimal netIncomeGrowth) {

    /** Expects statements newest first, and returns ratios in the same order. */
    public static List<Ratios> calculate(List<AnnualStatement> statements) {
        List<Ratios> result = new ArrayList<>();
        for (int i = 0; i < statements.size(); i++) {
            AnnualStatement year = statements.get(i);
            AnnualStatement next = i + 1 < statements.size() ? statements.get(i + 1) : null;
            boolean consecutive = next != null && next.fiscalYear() == year.fiscalYear() - 1;
            result.add(of(year, consecutive ? next : null));
        }
        return result;
    }

    static Ratios of(AnnualStatement year, AnnualStatement previous) {
        BigDecimal revenue = year.amount(Metric.REVENUE);
        BigDecimal netIncome = year.amount(Metric.NET_INCOME);
        BigDecimal assets = year.amount(Metric.TOTAL_ASSETS);
        BigDecimal equity = year.amount(Metric.EQUITY);
        return new Ratios(year.fiscalYear(),
                divide(netIncome, revenue),
                divide(year.amount(Metric.OPERATING_INCOME), revenue),
                divide(netIncome, assets),
                divide(netIncome, equity),
                divide(year.amount(Metric.TOTAL_LIABILITIES), assets),
                divide(year.amount(Metric.CURRENT_ASSETS), year.amount(Metric.CURRENT_LIABILITIES)),
                divide(year.amount(Metric.LONG_TERM_DEBT), equity),
                growth(revenue, previous, Metric.REVENUE),
                growth(netIncome, previous, Metric.NET_INCOME));
    }

    private static BigDecimal growth(BigDecimal current, AnnualStatement previous, Metric metric) {
        BigDecimal before = previous == null ? null : previous.amount(metric);
        return current == null || before == null ? null : divide(current.subtract(before), before);
    }

    /** Null unless the denominator is positive. */
    private static BigDecimal divide(BigDecimal numerator, BigDecimal denominator) {
        if (numerator == null || denominator == null || denominator.signum() <= 0) {
            return null;
        }
        return numerator.divide(denominator, MathContext.DECIMAL64).setScale(4, RoundingMode.HALF_UP);
    }
}
