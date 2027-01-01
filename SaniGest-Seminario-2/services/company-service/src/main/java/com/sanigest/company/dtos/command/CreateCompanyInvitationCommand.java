package com.sanigest.company.dtos.command;

import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.utils.text.EmailNormalizer;
import com.sanigest.validation.constraint.ValidEmail;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * Internal request to create an invitation. It only contains what the actor chooses: the service determines
 * the inviter, the token, the status and the dates.
 * <p>
 * The annotations are for a future transport layer; {@code CompanyInvitationService} validates everything
 * again because it can be invoked from other internal components.
 */
public record CreateCompanyInvitationCommand(
    @NotNull @Positive Long companyId,
    @NotBlank @Size(max = EmailNormalizer.MAX_LENGTH) @ValidEmail String email,
    @NotNull CompanyRole role
) {
    /** Without the email, so that an accidental log does not record personal data. */
    @Override
    public String toString() {
        return "CreateCompanyInvitationCommand[companyId=" + companyId + ", role=" + role + "]";
    }
}
