package com.sanigest.company.dtos.command;

import java.util.Objects;
import java.util.UUID;

/**
 * Internal request to accept an invitation. It only contains what the recipient presents: the invitation's id and, if
 * they come from the email's link, its token. The user comes from the authenticated identity; the company and the
 * role, from the stored invitation.
 * <p>
 * {@code token} is a secret: this is not a record (no automatic accessors or {@code equals}/{@code hashCode} to expose
 * it), it is not {@code Serializable} and {@link #toString()} hides it. It is kept exactly as it arrived.
 */
public final class AcceptCompanyInvitationCommand {

    private final UUID invitationId;
    private final String token;

    /** @param token the link's, or {@code null} if they accept from "mis invitaciones" */
    public AcceptCompanyInvitationCommand(UUID invitationId, String token) {
        this.invitationId = Objects.requireNonNull(invitationId, "invitationId");
        this.token = token;
    }

    public UUID invitationId() {
        return invitationId;
    }

    /** The original token or {@code null} if it was not presented. For {@code AcceptInvitationService} only; never log it. */
    public String token() {
        return token;
    }

    @Override
    public String toString() {
        return "AcceptCompanyInvitationCommand[invitationId=" + invitationId + ", token=REDACTED]";
    }
}
