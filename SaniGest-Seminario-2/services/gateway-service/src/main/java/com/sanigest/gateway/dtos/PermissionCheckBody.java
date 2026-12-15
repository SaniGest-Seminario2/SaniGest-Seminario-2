package com.sanigest.gateway.dtos;

import java.util.Map;

/**
 * Resultado de comprobar varios permisos. {@code allowed} es verdadero solo si se conceden todos; {@code role} es nulo
 * sin membresía activa (no se indica el motivo).
 */
public record PermissionCheckBody(boolean allowed, String role, Map<String, Boolean> decisions) {}
