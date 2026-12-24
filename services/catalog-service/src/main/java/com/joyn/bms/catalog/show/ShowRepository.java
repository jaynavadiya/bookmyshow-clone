package com.joyn.bms.catalog.show;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ShowRepository extends JpaRepository<Show, Long> {
    List<Show> findByEventIdOrderByStartsAt(Long eventId);
}
