package com.sanigest.customer.dtos;

import java.util.UUID;

/**
 * Edición de un cliente: reemplaza todos los campos editables.
 *
 * @param expectedVersion la que leyó el usuario; si no es la vigente, otro lo modificó antes
 * @param values          mismos campos y reglas que el alta
 */
public record UpdateCustomerCommand(UUID customerId, long expectedVersion, CreateCustomerCommand values) {}
