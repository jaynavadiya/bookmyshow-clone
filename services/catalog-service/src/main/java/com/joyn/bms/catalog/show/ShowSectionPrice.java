package com.joyn.bms.catalog.show;

import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import java.math.BigDecimal;

@Entity
public class ShowSectionPrice {
    @EmbeddedId
    private ShowSectionPriceId id;

    private BigDecimal price;

    protected ShowSectionPrice() {}

    public ShowSectionPrice(long showId, long sectionId, BigDecimal price) {
        this.id = new ShowSectionPriceId(showId, sectionId);
        this.price = price;
    }

    public ShowSectionPriceId getId() { return id; }
    public BigDecimal getPrice() { return price; }
}
