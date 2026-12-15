package com.sanigest.company.dtos;

/** Resultado de una transferencia de propiedad: el OWNER saliente (ahora ADMIN) y el entrante. */
public record OwnershipTransfer(Long companyId, MembershipView previousOwner, MembershipView newOwner) {
}
