package com.sanigest.billing.dtos.query;

import java.util.UUID;

/** A page of one customer's collections. */
public record CustomerPaymentsQuery(long companyId, UUID customerId, int page, int size) {}
