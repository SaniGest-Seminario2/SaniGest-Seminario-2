package com.sanigest.customer.dtos.command;

import java.util.UUID;

/**
 * Edit of a customer: it replaces all the editable fields.
 *
 * @param expectedVersion the one the user read; if it is not the current one, someone else modified
 * it first
 * @param values          same fields and rules as creation
 */
public record UpdateCustomerCommand(UUID customerId, long expectedVersion, CreateCustomerCommand values) {}
