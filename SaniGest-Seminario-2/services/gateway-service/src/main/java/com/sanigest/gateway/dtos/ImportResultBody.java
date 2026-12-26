package com.sanigest.gateway.dtos;

import java.util.List;

/**
 * Resultado de importar un lote de clientes, artículos o saldos iniciales.
 *
 * @param newCount     filas registradas; con {@code validateOnly}, las que se registrarían
 * @param existingRows posición (base 0) de las filas omitidas porque ya existían
 */
public record ImportResultBody(int newCount, List<Integer> existingRows) {}
