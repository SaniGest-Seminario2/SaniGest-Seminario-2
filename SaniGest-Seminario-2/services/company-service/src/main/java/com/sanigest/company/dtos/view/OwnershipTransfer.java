package com.sanigest.company.dtos.view;

/** Result of an ownership transfer: the outgoing OWNER (now ADMIN) and the incoming one. */
public record OwnershipTransfer(Long companyId, MembershipView previousOwner, MembershipView newOwner) {
}
