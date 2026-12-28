package com.finscope.financials;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** A plain-language reading of a ratio. These are fixed demonstration rules, not credit ratings. */
public record Indicator(String name, String rating, Tone tone, String rule) {
    public enum Tone { GOOD, NEUTRAL, WARNING, BAD }

    public static List<Indicator> assess(Ratios latest, boolean bankOrInsurer) {
        List<Indicator> result = new ArrayList<>();
        if (latest.netMargin() != null) {
            result.add(profitability(latest.netMargin()));
        }
        if (latest.revenueGrowth() != null) {
            result.add(revenueTrend(latest.revenueGrowth()));
        }
        if (bankOrInsurer) {
            result.add(new Indicator("Liability exposure", "Not rated", Tone.NEUTRAL,
                    "Deposits and policies count as liabilities, so banks, brokers and insurers are not rated here."));
        } else if (latest.liabilitiesToAssets() != null) {
            result.add(liabilityExposure(latest.liabilitiesToAssets()));
        }
        return result;
    }

    private static Indicator profitability(BigDecimal margin) {
        String rule = "Net margin: strong from 15%, moderate from 5%, thin from 0%.";
        String name = "Profitability";
        if (atLeast(margin, "0.15")) return new Indicator(name, "Strong", Tone.GOOD, rule);
        if (atLeast(margin, "0.05")) return new Indicator(name, "Moderate", Tone.NEUTRAL, rule);
        if (atLeast(margin, "0")) return new Indicator(name, "Thin", Tone.WARNING, rule);
        return new Indicator(name, "Loss-making", Tone.BAD, rule);
    }

    private static Indicator revenueTrend(BigDecimal growth) {
        String rule = "Revenue against the year before: growing from +3%, shrinking from -3%.";
        String name = "Revenue trend";
        if (atLeast(growth, "0.03")) return new Indicator(name, "Growing", Tone.GOOD, rule);
        if (growth.compareTo(new BigDecimal("-0.03")) > 0) return new Indicator(name, "Flat", Tone.NEUTRAL, rule);
        return new Indicator(name, "Shrinking", Tone.BAD, rule);
    }

    private static Indicator liabilityExposure(BigDecimal ratio) {
        String rule = "Liabilities to assets: elevated from 80%, moderate from 60%, very high above 100%.";
        String name = "Liability exposure";
        if (ratio.compareTo(BigDecimal.ONE) > 0) return new Indicator(name, "Very high", Tone.BAD, rule);
        if (atLeast(ratio, "0.8")) return new Indicator(name, "Elevated", Tone.WARNING, rule);
        if (atLeast(ratio, "0.6")) return new Indicator(name, "Moderate", Tone.NEUTRAL, rule);
        return new Indicator(name, "Low", Tone.GOOD, rule);
    }

    private static boolean atLeast(BigDecimal value, String threshold) {
        return value.compareTo(new BigDecimal(threshold)) >= 0;
    }
}
