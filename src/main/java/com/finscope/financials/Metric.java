package com.finscope.financials;

import java.util.List;

/**
 * The figures FinScope reads, each with the US GAAP concepts companies report it under, best first.
 *
 * <p>Order matters. Walmart, for example, reports both {@code Revenues} (the total) and
 * {@code RevenueFromContractWithCustomerExcludingAssessedTax} (only part of it), while Apple reports
 * only the second. Banks headline revenue net of interest expense.
 */
public enum Metric {
    REVENUE("revenue", "Revenue", true,
            "RevenuesNetOfInterestExpense", "Revenues", "RevenueFromContractWithCustomerExcludingAssessedTax",
            "RevenueFromContractWithCustomerIncludingAssessedTax", "SalesRevenueNet", "SalesRevenueGoodsNet",
            "RegulatedAndUnregulatedOperatingRevenue"),
    NET_INCOME("netIncome", "Net income", true,
            "NetIncomeLoss", "ProfitLoss", "NetIncomeLossAvailableToCommonStockholdersBasic"),
    OPERATING_INCOME("operatingIncome", "Operating income", true, "OperatingIncomeLoss"),
    OPERATING_CASH_FLOW("operatingCashFlow", "Operating cash flow", true,
            "NetCashProvidedByUsedInOperatingActivities",
            "NetCashProvidedByUsedInOperatingActivitiesContinuingOperations"),
    TOTAL_ASSETS("totalAssets", "Total assets", false, "Assets"),
    TOTAL_LIABILITIES("totalLiabilities", "Total liabilities", false, "Liabilities"),
    EQUITY("equity", "Shareholders' equity", false,
            "StockholdersEquity", "StockholdersEquityIncludingPortionAttributableToNoncontrollingInterest"),
    CURRENT_ASSETS("currentAssets", "Current assets", false, "AssetsCurrent"),
    CURRENT_LIABILITIES("currentLiabilities", "Current liabilities", false, "LiabilitiesCurrent"),
    LONG_TERM_DEBT("longTermDebt", "Long-term debt", false, "LongTermDebt", "LongTermDebtNoncurrent");

    private final String key;
    private final String label;
    private final boolean flow;
    private final List<String> concepts;

    Metric(String key, String label, boolean flow, String... concepts) {
        this.key = key;
        this.label = label;
        this.flow = flow;
        this.concepts = List.of(concepts);
    }

    public String key() {
        return key;
    }

    public String label() {
        return label;
    }

    /** True for amounts earned over a year, false for balances on the last day of it. */
    boolean isFlow() {
        return flow;
    }

    List<String> concepts() {
        return concepts;
    }
}
