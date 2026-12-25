package com.sanigest.billing.dtos;

import java.util.UUID;

/** Horas que se suman al vencimiento de un turno. La versión evita sumarlas dos veces. */
public record ExtendSessionCommand(long companyId, UUID sessionId, int hours, long version) {}
