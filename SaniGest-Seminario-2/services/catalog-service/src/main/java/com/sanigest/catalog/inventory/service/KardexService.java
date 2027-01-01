package com.sanigest.catalog.inventory.service;

import com.sanigest.catalog.exceptions.ProductErrors;
import com.sanigest.catalog.inventory.dtos.query.KardexQuery;
import com.sanigest.catalog.inventory.dtos.view.Kardex;
import com.sanigest.catalog.inventory.repository.KardexRepository;
import com.sanigest.catalog.repository.ProductRepository;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;

import java.util.Locale;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Reads the Kardex. The rows and the balances come from the same snapshot: a sale in between does not mix them. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class KardexService {

    static final int MAX_EXPORT = 5000;

    private final KardexRepository kardex;
    private final ProductRepository products;

    public KardexService(KardexRepository kardex, ProductRepository products) {
        this.kardex = kardex;
        this.products = products;
    }

    /** NOT_FOUND if the product does not exist in the company. */
    public Kardex getPage(KardexQuery query) {
        return read(query, query.page(), query.size());
    }

    /** The whole filter, up to {@link #MAX_EXPORT} rows. */
    public Kardex getAllEntries(KardexQuery query) {
        var all = read(query, 0, MAX_EXPORT);
        long total = all.page().totalElements();
        if (total > MAX_EXPORT) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, String.format(Locale.US,
                "exportTooLarge(total=%,d|max=%,d)", total, MAX_EXPORT));
        }
        return all;
    }

    private Kardex read(KardexQuery query, int page, int size) {
        if (products.findByCompanyIdAndId(query.companyId(), query.productId()).isEmpty()) {
            throw new ServiceException(ErrorCode.NOT_FOUND, ProductErrors.NOT_FOUND);
        }
        var totals = kardex.calculateTotals(query);
        var entries = kardex.findEntries(query, size, (long) page * size);
        return new Kardex(new PageResult<>(entries, page, size, totals.listed(), (int) ((totals.listed() + size - 1) / size)),
            totals.opening(), totals.closing(), true);
    }
}
