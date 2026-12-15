package com.sanigest.company.dtos;

import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.enums.MembershipStatus;

import java.time.Instant;
import java.util.UUID;

/** Empresa a la que pertenece el usuario autenticado, con su membresía en ella. */
public record MyCompanyView(Long companyId, String companyName, UUID membershipId, CompanyRole role,
                            MembershipStatus membershipStatus, Instant joinedAt) {
}
