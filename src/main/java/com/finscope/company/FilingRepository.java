package com.finscope.company;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Set;

public interface FilingRepository extends JpaRepository<Filing, String> {
    List<Filing> findByCikOrderByFiledOnDescAccessionDesc(long cik, Limit limit);

    List<Filing> findByCikAndFormOrderByFiledOnDescAccessionDesc(long cik, String form, Limit limit);

    @Query("select f.accession from Filing f where f.cik = :cik")
    Set<String> accessions(long cik);
}
