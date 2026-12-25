package com.sanigest.billing.dtos;

import java.util.UUID;

/** Saldo pendiente de un cliente por antigüedad. {@code customerName}: como figura en sus documentos. */
public record CustomerAging(UUID customerId, String customerName, AgingBalances balances) {}
