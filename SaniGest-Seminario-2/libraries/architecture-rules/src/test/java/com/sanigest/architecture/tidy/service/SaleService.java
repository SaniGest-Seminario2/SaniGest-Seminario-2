package com.sanigest.architecture.tidy.service;

import com.sanigest.architecture.tidy.repository.SaleTotals;

import org.springframework.dao.DataIntegrityViolationException;

public class SaleService {
    private static final String READ = "SALES_READ";

    SaleTotals totals;

    void translate(DataIntegrityViolationException exception) {}
}
