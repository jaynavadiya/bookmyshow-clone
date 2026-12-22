package com.joyn.bms.catalog.show;

import java.math.BigDecimal;

public record SectionPriceDto(long sectionId, String section, BigDecimal price) {}
