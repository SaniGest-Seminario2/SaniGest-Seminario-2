package com.sanigest.company.dtos.view;

import com.sanigest.company.dtos.integration.MemberProfile;

/**
 * Row of the member list: the membership (Company Service) plus the profile (User Service). {@code profile} is
 * null if User Service did not respond or the user no longer exists; the list does not fail because of that.
 */
public record MemberView(MembershipView membership, MemberProfile profile) {
}
