package com.sanigest.company.dtos;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

/**
 * Validated pagination: 0-based page and size between 1 and {@link #MAX_SIZE}; 0 means {@link #DEFAULT_SIZE}.
 * The upper limit protects the database from arbitrarily large pages.
 */
public record PageQuery(int page, int size) {

    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;
    /** Avoids huge OFFSETs (linear cost in PostgreSQL). */
    public static final int MAX_PAGE = 10_000;

    public static PageQuery of(int page, int size) {
        if (page < 0 || page > MAX_PAGE) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "page: Debe estar entre 0 y " + MAX_PAGE);
        }
        if (size < 0 || size > MAX_SIZE) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "size: Debe estar entre 1 y " + MAX_SIZE);
        }
        return new PageQuery(page, size == 0 ? DEFAULT_SIZE : size);
    }
}
