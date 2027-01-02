package com.sanigest.billing.dtos.command;

import java.util.UUID;

/** Hours added to a shift's expiry. The version prevents adding them twice. */
public record ExtendSessionCommand(long companyId, UUID sessionId, int hours, long version) {}
