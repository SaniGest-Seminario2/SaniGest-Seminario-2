package com.sanigest.gateway.dtos;

import java.time.Instant;

/** Empresa del usuario autenticado con su rol y el estado de su membresía (para el selector de empresa). */
public record MyCompanyBody(long companyId, String companyName, String membershipId, String role,
                            String membershipStatus, Instant joinedAt) {}
