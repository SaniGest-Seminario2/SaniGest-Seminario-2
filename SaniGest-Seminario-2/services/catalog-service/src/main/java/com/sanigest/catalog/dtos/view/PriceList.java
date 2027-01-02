package com.sanigest.catalog.dtos.view;

import com.sanigest.catalog.enums.category.CustomerCategory;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * @param validFrom     included, like {@code validTo}; {@code null}: no limit
 * @param itemCount     how many prices it has, even if {@code items} was not read
 * @param customerCount customers who have it assigned
 */
public record PriceList(UUID id, long companyId, String name, boolean active, LocalDate validFrom, LocalDate validTo, long version,
        List<CustomerCategory> customerCategories, List<PriceListItem> items, int itemCount, int customerCount) {

    public PriceList withItems(List<PriceListItem> read) {
        return new PriceList(id, companyId, name, active, validFrom, validTo, version, customerCategories, List.copyOf(read), itemCount,
            customerCount);
    }
}
