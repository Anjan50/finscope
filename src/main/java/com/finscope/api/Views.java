package com.finscope.api;

import com.finscope.company.CompanyService.CompanyData;
import com.finscope.company.Filing;
import com.finscope.company.Listing;
import com.finscope.financials.AnnualStatement;
import com.finscope.financials.Indicator;
import com.finscope.financials.Ratios;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** The JSON shapes the API returns. */
final class Views {
    private Views() {}

    record CompanySummary(String ticker, String name, String exchange) {
        static CompanySummary of(Listing listing) {
            return new CompanySummary(listing.getTicker(), listing.getName(), listing.getExchange());
        }
    }

    record CompanyProfile(String ticker, String name, String exchange, String industry, String fiscalYearEnd,
                          Integer latestFiscalYear, boolean watched, Instant refreshedAt, String secUrl) {
        static CompanyProfile of(CompanyData data, boolean watched) {
            var company = data.company();
            return new CompanyProfile(data.listing().getTicker(), company.getName(), data.listing().getExchange(),
                    company.getIndustry(), company.getFiscalYearEnd(),
                    data.statements().isEmpty() ? null : data.statements().getFirst().fiscalYear(), watched,
                    company.getRefreshedAt(), "https://www.sec.gov/edgar/browse/?CIK=" + company.getCik());
        }
    }

    record Financials(String ticker, String currency, List<AnnualStatement> years) {}

    record RatioReport(String ticker, List<Ratios> years, List<Indicator> indicators) {
        static RatioReport of(CompanyData data) {
            List<Ratios> years = Ratios.calculate(data.statements());
            return new RatioReport(data.listing().getTicker(), years, years.isEmpty() ? List.of()
                    : Indicator.assess(years.getFirst(), data.company().isBankOrInsurer()));
        }
    }

    record FilingView(String form, String title, LocalDate filedOn, LocalDate reportDate, String accession,
                      String url) {
        static FilingView of(Filing filing) {
            return new FilingView(filing.getForm(), filing.title(), filing.getFiledOn(), filing.getReportDate(),
                    filing.getAccession(), filing.url());
        }
    }

    record ComparedCompany(String ticker, String name, String industry, List<AnnualStatement> years,
                           List<Ratios> ratios, List<Indicator> indicators) {
        static ComparedCompany of(CompanyData data) {
            RatioReport report = RatioReport.of(data);
            return new ComparedCompany(data.listing().getTicker(), data.company().getName(),
                    data.company().getIndustry(), data.statements(), report.years(), report.indicators());
        }
    }
}
