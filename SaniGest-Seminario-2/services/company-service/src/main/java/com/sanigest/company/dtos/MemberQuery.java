package com.sanigest.company.dtos;

import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.enums.MembershipStatus;

/** Filtros del listado de miembros. {@code status} nulo = ACTIVE y SUSPENDED; {@code role} nulo = todos. */
public record MemberQuery(PageQuery page, MembershipStatus status, CompanyRole role) {
}
