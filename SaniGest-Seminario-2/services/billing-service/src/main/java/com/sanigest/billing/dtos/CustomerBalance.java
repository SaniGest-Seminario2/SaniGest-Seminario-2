package com.sanigest.billing.dtos;

import java.math.BigDecimal;
import java.util.UUID;

/** Saldo pendiente de un cliente: la suma de sus cuentas por cobrar. */
public record CustomerBalance(UUID customerId, BigDecimal outstanding) {}
