package com.sanigest.gateway.dtos;

import java.util.Map;

/**
 * Result of checking several permissions. {@code allowed} is true only if all of them are granted; {@code role} is
 * null without an active membership (the reason is not given).
 */
public record PermissionCheckBody(boolean allowed, String role, Map<String, Boolean> decisions) {}
