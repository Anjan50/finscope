package com.finscope.financials;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDate;
import java.util.List;

public interface FinancialFactRepository extends JpaRepository<FinancialFact, Long> {
    List<FinancialFact> findByCikOrderByPeriodEndDesc(long cik);

    @Query("select max(f.filedOn) from FinancialFact f where f.cik = :cik")
    LocalDate latestFiledOn(long cik);

    @Modifying
    @Query("delete from FinancialFact f where f.cik = :cik")
    void deleteAllForCompany(long cik);
}
