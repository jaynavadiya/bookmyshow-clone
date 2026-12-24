package com.joyn.bms.catalog.show;

import java.util.List;

public record ShowDetailDto(ShowDto show, List<SectionPriceDto> prices) {}
