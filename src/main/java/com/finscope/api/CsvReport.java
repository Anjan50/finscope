package com.finscope.api;

import com.finscope.company.CompanyService.CompanyData;
import com.finscope.financials.AnnualStatement;
import com.finscope.financials.Metric;
import com.finscope.financials.Ratios;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Spreadsheet-ready reports: one row per measure, one column per fiscal year or company. */
final class CsvReport {
    private static final Map<String, Function<Ratios, BigDecimal>> RATIOS = new LinkedHashMap<>();

    static {
        RATIOS.put("Net margin", Ratios::netMargin);
        RATIOS.put("Operating margin", Ratios::operatingMargin);
        RATIOS.put("Return on assets", Ratios::returnOnAssets);
        RATIOS.put("Return on equity", Ratios::returnOnEquity);
        RATIOS.put("Liabilities to assets", Ratios::liabilitiesToAssets);
        RATIOS.put("Current ratio", Ratios::currentRatio);
        RATIOS.put("Long-term debt to equity", Ratios::debtToEquity);
        RATIOS.put("Revenue growth", Ratios::revenueGrowth);
        RATIOS.put("Net income growth", Ratios::netIncomeGrowth);
    }

    private CsvReport() {}

    static ResponseEntity<String> download(String filename, String csv) {
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .body(csv);
    }

    static String company(CompanyData data) {
        List<String> headings = data.statements().stream().map(s -> "FY " + s.fiscalYear()).toList();
        return report(data.company().getName() + " (USD)", headings, data.statements(),
                Ratios.calculate(data.statements()));
    }

    /** Each company's latest fiscal year, side by side. */
    static String comparison(List<CompanyData> companies) {
        List<String> headings = new ArrayList<>();
        List<AnnualStatement> latest = new ArrayList<>();
        List<Ratios> ratios = new ArrayList<>();
        for (CompanyData data : companies) {
            boolean empty = data.statements().isEmpty();
            headings.add(data.listing().getTicker() + (empty ? "" : " FY " + data.statements().getFirst().fiscalYear()));
            latest.add(empty ? null : data.statements().getFirst());
            ratios.add(empty ? null : Ratios.calculate(data.statements()).getFirst());
        }
        return report("Latest fiscal year (USD)", headings, latest, ratios);
    }

    private static String report(String title, List<String> headings, List<AnnualStatement> statements,
                                 List<Ratios> ratios) {
        StringBuilder csv = new StringBuilder();
        row(csv, title, headings);
        row(csv, "Period end", cells(statements, s -> s.periodEnd().toString()));
        for (Metric metric : Metric.values()) {
            row(csv, metric.label(), cells(statements, s -> plain(s.amount(metric))));
        }
        RATIOS.forEach((label, ratio) -> row(csv, label, cells(ratios, r -> plain(ratio.apply(r)))));
        row(csv, "Source filing", cells(statements, s -> s.figures().values().stream()
                .map(AnnualStatement.Figure::sourceUrl).findFirst().orElse("")));
        return csv.toString();
    }

    private static <T> List<String> cells(List<T> columns, Function<T, String> cell) {
        return columns.stream().map(c -> c == null ? "" : cell.apply(c))
                .collect(Collectors.collectingAndThen(Collectors.toList(), Collections::unmodifiableList));
    }

    private static String plain(BigDecimal value) {
        if (value == null) {
            return "";
        }
        return value.signum() == 0 ? "0" : value.stripTrailingZeros().toPlainString();
    }

    private static void row(StringBuilder csv, String label, List<String> cells) {
        csv.append(quote(label));
        cells.forEach(cell -> csv.append(',').append(quote(cell)));
        csv.append("\r\n");
    }

    private static String quote(String value) {
        // Spreadsheets run cells that start with these as formulas, unless the cell is just a number.
        boolean formula = !value.isEmpty() && "=+-@".indexOf(value.charAt(0)) >= 0 && !value.matches("-?[\\d.]+");
        String safe = formula ? "'" + value : value;
        return safe.matches("(?s).*[\",\r\n].*") ? '"' + safe.replace("\"", "\"\"") + '"' : safe;
    }
}
