package com.finscope.watch;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Set;

public interface AlertRepository extends JpaRepository<Alert, Long> {
    @Query("select a from Alert a where (:unreadOnly = false or a.read = false) order by a.createdAt desc, a.id desc")
    List<Alert> newest(boolean unreadOnly, Limit limit);

    @Query("select a.dedupeKey from Alert a where a.cik = :cik")
    Set<String> dedupeKeys(long cik);

    @Modifying
    @Query("delete from Alert a where a.cik = :cik")
    void deleteAllForCompany(long cik);

    @Modifying
    @Query("update Alert a set a.read = true where a.read = false")
    int markAllRead();
}
