package com.sanigest.company.client;

import com.sanigest.company.dtos.integration.MemberProfile;
import com.sanigest.contract.user.v1.GetUserProfilesRequest;
import com.sanigest.contract.user.v1.UserProfile;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.grpc.user.UserServiceClient;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.StatusRuntimeException;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

/**
 * Reads members' name and email from User Service ({@code GetUserProfiles}), propagating the user's JWT.
 * <p>
 * It is only invoked with IDs from a company for which the actor already passed {@code MEMBERS_READ}: User Service
 * does not know the companies and trusts that prior authorization. It is a blocking remote call with a deadline:
 * call it outside transactions. It splits the IDs into batches of the maximum User Service accepts. Read: it is
 * not cached, because the name and the email may change and the list must show the current value.
 */
@Component
public class MemberProfileClient {

    private static final Logger log = LoggerFactory.getLogger(MemberProfileClient.class);

    /** Same as User Service's {@code UserProfileService.MAX_IDS}. */
    static final int BATCH_SIZE = 500;

    private final UserServiceClient client;
    private final Supplier<Jwt> authenticatedJwt;

    @Autowired
    public MemberProfileClient(UserServiceClient client) {
        this(client, GrpcSecurityContext::getJwt);
    }

    MemberProfileClient(UserServiceClient client, Supplier<Jwt> authenticatedJwt) {
        this.client = Objects.requireNonNull(client, "client");
        this.authenticatedJwt = Objects.requireNonNull(authenticatedJwt, "authenticatedJwt");
    }

    /**
     * Profiles of the given IDs that exist and, if {@code text} is not null, match it.
     *
     * @return map by ID; users that do not exist or do not match do not appear
     * @throws ServiceException UNAVAILABLE / DEADLINE_EXCEEDED if User Service does not respond; INTERNAL
     * otherwise
     */
    public Map<UUID, MemberProfile> find(Collection<UUID> userIds, String text) {
        var result = new HashMap<UUID, MemberProfile>();
        if (userIds.isEmpty()) return result;
        String authorization = "Bearer " + tokenValue();
        List<UUID> ids = List.copyOf(userIds);
        for (int from = 0; from < ids.size(); from += BATCH_SIZE) {
            var request = GetUserProfilesRequest.newBuilder()
                .addAllUserIds(ids.subList(from, Math.min(from + BATCH_SIZE, ids.size())).stream()
                    .map(UUID::toString).toList());
            if (text != null) request.setQuery(text);
            for (UserProfile userProfile : call(request.build(), authorization)) {
                UUID id = UUID.fromString(userProfile.getId());
                result.put(id, new MemberProfile(id, userProfile.getFirstName(), userProfile.getLastName(),
                    userProfile.getEmail()));
            }
        }
        return result;
    }

    private List<UserProfile> call(GetUserProfilesRequest request, String authorization) {
        try {
            return client.getUserProfiles(request, authorization).getProfilesList();
        } catch (StatusRuntimeException exception) {
            throw switch (exception.getStatus().getCode()) {
                case UNAVAILABLE -> new ServiceException(ErrorCode.UNAVAILABLE,
                    "The users service is not available");
                case DEADLINE_EXCEEDED -> new ServiceException(ErrorCode.DEADLINE_EXCEEDED,
                    "The users service did not answer in time");
                case UNAUTHENTICATED -> CommonErrors.authenticationRequired();
                default -> {
                    log.warn("Unexpected error from User Service in GetUserProfiles: {}",
                        exception.getStatus().getCode());
                    yield CommonErrors.internal();
                }
            };
        }
    }

    private String tokenValue() {
        Jwt jwt;
        try {
            jwt = authenticatedJwt.get();
        } catch (StatusRuntimeException exception) {
            throw CommonErrors.authenticationRequired();
        }
        if (jwt == null || jwt.getTokenValue() == null || jwt.getTokenValue().isBlank()) {
            throw CommonErrors.authenticationRequired();
        }
        return jwt.getTokenValue();
    }
}
