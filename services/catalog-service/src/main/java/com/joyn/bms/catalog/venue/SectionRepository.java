package com.joyn.bms.catalog.venue;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SectionRepository extends JpaRepository<Section, Long> {
    List<Section> findByVenueIdOrderByDisplayOrder(Long venueId);
}
