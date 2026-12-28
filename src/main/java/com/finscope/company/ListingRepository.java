package com.finscope.company;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface ListingRepository extends JpaRepository<Listing, String> {
    /** Exact ticker first, then ticker prefix, name prefix, and names containing the text. Pass lower case. */
    @Query("""
            select l from Listing l
            where lower(l.ticker) like concat(:prefix, '%') escape '!'
               or lower(l.name) like concat('%', :prefix, '%') escape '!'
            order by case when lower(l.ticker) = :exact then 0
                          when lower(l.ticker) like concat(:prefix, '%') escape '!' then 1
                          when lower(l.name) like concat(:prefix, '%') escape '!' then 2
                          else 3 end, l.ticker
            """)
    List<Listing> search(String exact, String prefix, Limit limit);
}
