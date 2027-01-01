package com.sanigest.billing.dtos.command;

import java.util.UUID;

public record VoidMovementCommand(long companyId, UUID movementId, String reason) {}
