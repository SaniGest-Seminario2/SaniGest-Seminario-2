package com.sanigest.purchasing.dtos.view;

import com.sanigest.purchasing.entity.Supplier;

import java.math.BigDecimal;

/** Supplier with what is owed to them. @param outstanding {@code null} if the user cannot see accounts payable */
public record SupplierDetail(Supplier supplier, BigDecimal outstanding) {}
