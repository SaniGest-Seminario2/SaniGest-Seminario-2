package com.sanigest.catalog.inventory.dtos.view;

import java.math.BigDecimal;

/** Units of a lot. The lot {@link #NONE} is that of the units that entered without one. */
public record LotQuantity(String lot, BigDecimal quantity) {

    public static final String NONE = "";
    public static final int MAX_LOT = 60;
}
