package com.finscope.assistant;

import com.finscope.company.CompanyService;
import com.finscope.company.CompanyService.CompanyData;
import com.finscope.financials.FinancialChange;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/** Opening questions drawn from what actually happened at the companies on screen. They cost nothing to make. */
@Component
public class Suggestions {
    private static final int LIMIT = 4;

    private final CompanyService companies;

    Suggestions(CompanyService companies) {
        this.companies = companies;
    }

    public List<String> forCompanies(List<String> tickers) {
        List<CompanyData> open = tickers.stream().map(companies::load).toList();
        List<String> questions = new ArrayList<>();
        if (open.size() == 1) {
            String name = open.getFirst().listing().getTicker();
            for (FinancialChange change : FinancialChange.detect(open.getFirst().statements())) {
                questions.add("%s in fiscal %d at %s. What do the other figures show?".formatted(change.title(),
                        change.fiscalYear(), name));
            }
            questions = new ArrayList<>(questions.stream().limit(LIMIT - 2).toList());
            questions.add("How healthy are " + name + "'s finances, in plain words?");
            questions.add("How has " + name + "'s profitability changed over ten years?");
        } else if (open.size() > 1) {
            String names = String.join(", ", open.stream().map(d -> d.listing().getTicker()).toList());
            questions.add("Which of " + names + " is the most profitable, and why?");
            questions.add("Which of " + names + " carries the most debt for its size?");
            questions.add("Which of " + names + " has grown most steadily?");
        }
        questions.add("What is new on my watchlist?");
        return questions.stream().limit(LIMIT).toList();
    }
}
