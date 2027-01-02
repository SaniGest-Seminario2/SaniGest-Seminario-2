package com.sanigest.gateway.dtos.invitation;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.Set;

/**
 * REST body of {@code POST /invitations/{invitationId}/accept}: only the token, optional ({@code {}} when accepting
 * from "mis invitaciones"; empty is an error). The invitation comes from the route; Company Service determines the
 * user, the company, the role and the statuses.
 * <p>
 * The token is a secret:
 * <ul>
 *   <li>It is neither a record nor {@code Serializable}; {@link #toString()} hides it and there is no
 *   {@code equals}/{@code hashCode}
 *       to expose it in debugging structures.</li>
 *   <li>The validation messages are fixed: they never include the rejected value.</li>
 *   <li>It is kept exactly as it arrived: it is neither trimmed nor changed in case.</li>
 * </ul>
 * The format replicates that of {@code InvitationTokenGenerator} (32 bytes in URL-safe Base64 without padding: 43
 * characters {@code [A-Za-z0-9_-]}). It is a form validation; Company Service compares the token with its hash.
 */
public final class AcceptInvitationBody {

    public static final Set<String> ALLOWED_PROPERTIES = Set.of("token");
    public static final int TOKEN_LENGTH = 43;
    static final String TOKEN_PATTERN = "[A-Za-z0-9_-]{" + TOKEN_LENGTH + "}";

    @Size(min = 1, message = "required")
    @Pattern(regexp = TOKEN_PATTERN, message = "invalidFormat")
    private final String token;

    public AcceptInvitationBody(String token) {
        this.token = token;
    }

    /** The original token, or {@code null} if it was not sent. Only to build the gRPC request; never log it. */
    public String token() {
        return token;
    }

    @Override
    public String toString() {
        return "AcceptInvitationBody[token=REDACTED]";
    }
}
