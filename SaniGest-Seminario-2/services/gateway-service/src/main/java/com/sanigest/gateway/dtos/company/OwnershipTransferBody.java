package com.sanigest.gateway.dtos.company;

/** Result of transferring ownership: the previous owner becomes ADMIN and the new one OWNER. */
public record OwnershipTransferBody(long companyId, MembershipBody previousOwner, MembershipBody newOwner) {}
