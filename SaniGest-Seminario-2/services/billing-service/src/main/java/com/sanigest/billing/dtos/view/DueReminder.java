package com.sanigest.billing.dtos.view;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

/**
 * A customer's receivables due for an automatic reminder.
 *
 * @param accounts receivable → the day it was due. If it was already reminded on that day or later,
 * it is not repeated
 */
public record DueReminder(UUID customerId, Map<UUID, LocalDate> accounts) {}
