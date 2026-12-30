package com.sanigest.gateway.dtos;

import java.time.Instant;

/** The authenticated user's company with their role and the status of their membership (for the company selector). */
public record MyCompanyBody(long companyId, String companyName, String membershipId, String role,
                            String membershipStatus, Instant joinedAt) {}
