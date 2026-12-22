package com.joyn.bms.booking.catalog;

import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
class RestCatalogClient implements CatalogClient {

    private final RestClient client;

    RestCatalogClient(RestClient.Builder builder, @Value("${bms.catalog.url}") String baseUrl) {
        this.client = builder.baseUrl(baseUrl).build();
    }

    @Override
    public List<CatalogSeat> fetchSeats(long showId) {
        return client.get()
                .uri("/api/catalog/shows/{id}/seats", showId)
                .retrieve()
                .body(new ParameterizedTypeReference<>() {});
    }
}
