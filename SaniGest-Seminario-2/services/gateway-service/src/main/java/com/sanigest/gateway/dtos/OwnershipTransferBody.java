package com.sanigest.gateway.dtos;

/** Resultado de transferir la propiedad: el propietario anterior queda como ADMIN y el nuevo como OWNER. */
public record OwnershipTransferBody(long companyId, MembershipBody previousOwner, MembershipBody newOwner) {}
