package com.sanigest.gateway.dtos;

import java.util.List;

/** Permisos efectivos de la membresía activa. Orientativos para la UI: el backend sigue siendo la autoridad. {@code readOnly}: suscripción vencida. */
public record EffectivePermissionsBody(long companyId, String membershipId, String role, List<String> permissions,
                                       boolean readOnly) {}
