package com.sanigest.company.dtos;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

/**
 * Paginación validada: página base 0 y tamaño entre 1 y {@link #MAX_SIZE}; 0 significa {@link #DEFAULT_SIZE}. El
 * límite superior protege a la base de datos de páginas arbitrariamente grandes.
 */
public record PageQuery(int page, int size) {

    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;
    /** Evita OFFSET enormes (coste lineal en PostgreSQL). */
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
