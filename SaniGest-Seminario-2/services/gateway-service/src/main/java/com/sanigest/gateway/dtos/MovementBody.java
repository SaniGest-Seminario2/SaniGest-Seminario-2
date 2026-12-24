package com.sanigest.gateway.dtos;

/** Fila de ingresos y egresos. {@code category} y {@code method} son {@code null} en una transferencia interna. */
public record MovementBody(String id, String number, String date, String concept, String category, String type,
        String origin, String method, String amount) {}
