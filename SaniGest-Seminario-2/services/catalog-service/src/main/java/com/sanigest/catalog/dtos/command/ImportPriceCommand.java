package com.sanigest.catalog.dtos.command;

import com.sanigest.catalog.dtos.view.PriceListItem;

/**
 * A price of a file.
 *
 * @param sku   of the product it is for; {@code null} in one of a category
 * @param price without its product
 */
public record ImportPriceCommand(String sku, PriceListItem price) {}
