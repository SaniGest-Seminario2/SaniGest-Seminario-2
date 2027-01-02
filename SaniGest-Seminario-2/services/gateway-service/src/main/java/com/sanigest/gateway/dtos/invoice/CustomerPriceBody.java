package com.sanigest.gateway.dtos.invoice;

/** Price, without ITBIS, that one of the customer's price lists gives to an item. */
public record CustomerPriceBody(String productId, String unitPrice, String priceListId, String priceListName) {}
