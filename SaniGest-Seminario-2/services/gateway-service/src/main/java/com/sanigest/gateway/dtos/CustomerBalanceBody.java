package com.sanigest.gateway.dtos;

/** Saldo pendiente de un cliente en cuentas por cobrar (cadena con 2 decimales). */
public record CustomerBalanceBody(String customerId, String outstandingBalance) {}
