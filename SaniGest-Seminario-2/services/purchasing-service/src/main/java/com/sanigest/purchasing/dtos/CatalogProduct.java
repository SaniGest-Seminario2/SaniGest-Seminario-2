package com.sanigest.purchasing.dtos;

/** What a purchase line needs from a catalog item: name (it is stored) and whether it can be purchased. */
public record CatalogProduct(String name, boolean product, boolean active) {}
