package com.sanigest.gateway.dtos;

/**
 * Fila de ingresos y egresos. {@code category} y {@code method} son {@code null} en una transferencia interna;
 * {@code method}, además, en las ventas y compras de contado que no lo registraron. Lo {@code voided} no cuenta en ningún total.
 */
public record MovementBody(String id, String number, String date, String concept, String category, String type,
        String origin, String method, String amount, boolean voided) {}
