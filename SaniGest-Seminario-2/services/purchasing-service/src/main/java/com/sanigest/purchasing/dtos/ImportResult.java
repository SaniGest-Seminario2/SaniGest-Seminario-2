package com.sanigest.purchasing.dtos;

import java.util.List;

/**
 * @param newCount filas registradas; si solo se comprobaba, las que se registrarían
 * @param existing posición (base 0) de las filas omitidas porque ya existían
 */
public record ImportResult(int newCount, List<Integer> existing) {}
