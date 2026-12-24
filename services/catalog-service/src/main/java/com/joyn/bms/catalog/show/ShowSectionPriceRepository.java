package com.joyn.bms.catalog.show;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ShowSectionPriceRepository extends JpaRepository<ShowSectionPrice, ShowSectionPriceId> {

    @Query("""
            select new com.joyn.bms.catalog.show.SectionPriceDto(sec.id, sec.name, p.price)
            from ShowSectionPrice p join Section sec on sec.id = p.id.sectionId
            where p.id.showId = :showId
            order by sec.displayOrder
            """)
    List<SectionPriceDto> findPricesByShow(long showId);

    /**
     * The whole seat map of a show in ONE query (5k-50k rows), already shaped as DTOs.
     * Entity joins (no mapped associations) avoid N+1 lazy loading and entity hydration.
     */
    @Query("""
            select new com.joyn.bms.catalog.show.SeatView(se.id, sec.name, se.rowLabel, se.seatNumber, p.price)
            from ShowSectionPrice p
              join Section sec on sec.id = p.id.sectionId
              join Seat se on se.sectionId = sec.id
            where p.id.showId = :showId
            order by sec.displayOrder, se.rowLabel, se.seatNumber
            """)
    List<SeatView> findSeatsByShow(long showId);
}
