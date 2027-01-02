package com.sanigest.catalog.dtos.command;

import com.sanigest.catalog.dtos.view.PriceListItem;
import com.sanigest.catalog.enums.category.CustomerCategory;

import java.time.LocalDate;
import java.util.List;

/** All the editable fields of a price list, already interpreted. */
public record SavePriceListCommand(long companyId, String name, boolean active, LocalDate validFrom, LocalDate validTo,
        List<CustomerCategory> customerCategories, List<PriceListItem> items) {

    public static final int MAX_NAME = 100;
    public static final int MAX_ITEMS = 1000;
}
