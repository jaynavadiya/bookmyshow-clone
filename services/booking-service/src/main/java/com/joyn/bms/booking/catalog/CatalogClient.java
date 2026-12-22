package com.joyn.bms.booking.catalog;

import java.util.List;

/** Port to catalog-service, so the inventory logic can be tested without HTTP. */
public interface CatalogClient {
    List<CatalogSeat> fetchSeats(long showId);
}
