package com.sanigest.company.client;

import com.sanigest.cache.service.CacheService;
import com.sanigest.cache.service.NoOpCacheService;
import com.sanigest.cache.utils.CacheKeys;
import com.sanigest.company.config.properties.CurrentUserCacheProperties;
import com.sanigest.company.dtos.integration.CurrentUserIdentity;
import com.sanigest.company.utils.text.EmailNormalizer;
import com.sanigest.contract.user.v1.UserResponse;
import com.sanigest.contract.user.v1.UserStatus;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.grpc.user.UserServiceClient;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Resolves the internal identity (User Service UUID) of the user authenticated in the current gRPC call.
 * <p>
 * It propagates the original JWT, already validated by Company Service, to {@code GetCurrentUser}; User Service
 * validates it again. It never uses Keycloak's {@code sub} as an internal identifier or provisions users.
 * <p>
 * It is a blocking remote call bounded by a deadline: call it before opening a database transaction.
 * <p>
 * {@link #resolve()} caches the already validated identity (active and with a verified email) by
 * {@code (issuer, sub)} for {@code company.current-user-cache.ttl}: the mapping to the UUID does not change, and a
 * suspension takes at most that TTL to have effect here. Errors are never cached. {@link #resolveWithTokenEmail()}
 * does not use the cache: it compares emails to authorize and must see the current profile.
 */
@Component
public class CurrentUserResolver {

    private static final Logger log = LoggerFactory.getLogger(CurrentUserResolver.class);

    static final String EMAIL_MISMATCH =
        "The email of the session does not match the profile";

    private final UserServiceClient client;
    private final Supplier<Jwt> authenticatedJwt;
    private final CacheService cache;
    private final Duration cacheTtl;

    @Autowired
    public CurrentUserResolver(UserServiceClient client, CacheService cache, CurrentUserCacheProperties cacheProperties) {
        this(client, GrpcSecurityContext::getJwt, cache, cacheProperties.ttl());
    }

    /** No cache (tests). */
    public CurrentUserResolver(UserServiceClient client) {
        this(client, GrpcSecurityContext::getJwt);
    }

    CurrentUserResolver(UserServiceClient client, Supplier<Jwt> authenticatedJwt) {
        this(client, authenticatedJwt, new NoOpCacheService(), Duration.ofMinutes(1));
    }

    CurrentUserResolver(UserServiceClient client, Supplier<Jwt> authenticatedJwt, CacheService cache, Duration cacheTtl) {
        this.client = Objects.requireNonNull(client, "client");
        this.authenticatedJwt = Objects.requireNonNull(authenticatedJwt, "authenticatedJwt");
        this.cache = Objects.requireNonNull(cache, "cache");
        this.cacheTtl = Objects.requireNonNull(cacheTtl, "cacheTtl");
    }

    public CurrentUserIdentity resolve() {
        Jwt jwt = authenticatedJwt();
        Optional<String> key = cacheKey(jwt);
        if (key.isPresent()) {
            Optional<CurrentUserIdentity> cached = cache.get(key.get(), CurrentUserIdentity.class);
            if (cached.isPresent()) return cached.get();
        }
        CurrentUserIdentity identity = resolve(jwt);
        key.ifPresent(cacheKey -> cache.put(cacheKey, identity, cacheTtl));
        return identity;
    }

    /** Hash of (issuer, sub): the key does not expose Keycloak's subject. Without both claims it is not cached. */
    private static Optional<String> cacheKey(Jwt jwt) {
        if (jwt.getIssuer() == null || jwt.getSubject() == null || jwt.getSubject().isBlank()) return Optional.empty();
        return Optional.of("current-user:" + CacheKeys.hash(jwt.getIssuer().toString(), jwt.getSubject()));
    }

    /**
     * Like {@link #resolve()}, but it also requires the validated JWT's email ({@code email} and
     * {@code email_verified} claims) to match, normalized, the email of User Service's projection. It is for
     * operations whose authorization depends on the email (accepting an invitation): if the projection is out of date
     * with respect to the authenticated identity, it is rejected instead of trusting it.
     * <p>
     * It does not update User Service. A JWT without an {@code email} claim is rejected.
     *
     * @throws ServiceException PERMISSION_DENIED if the emails do not match or the JWT does not declare a verified
     * email
     */
    public CurrentUserIdentity resolveWithTokenEmail() {
        Jwt jwt = authenticatedJwt();
        CurrentUserIdentity identity = resolve(jwt);
        String tokenEmail = jwt.getClaimAsString("email");
        boolean tokenEmailVerified = Boolean.TRUE.equals(jwt.getClaimAsBoolean("email_verified"));
        if (tokenEmail == null || tokenEmail.isBlank() || !tokenEmailVerified
            || !EmailNormalizer.toCanonical(tokenEmail).equals(EmailNormalizer.toCanonical(identity.email()))) {
            // Without the emails in the log: only the fact.
            log.warn("The JWT email does not match the User Service profile: userId={}", identity.userId());
            throw new ServiceException(ErrorCode.PERMISSION_DENIED, EMAIL_MISMATCH);
        }
        return identity;
    }

    private CurrentUserIdentity resolve(Jwt jwt) {
        UserResponse user;
        try {
            user = client.getCurrentUser("Bearer " + jwt.getTokenValue());
        } catch (StatusRuntimeException exception) {
            throw translate(exception.getStatus());
        }
        return toIdentity(user);
    }

    private Jwt authenticatedJwt() {
        Jwt jwt;
        try {
            jwt = authenticatedJwt.get();
        } catch (StatusRuntimeException exception) {
            throw unauthenticatedError();
        }
        if (jwt == null || jwt.getTokenValue() == null || jwt.getTokenValue().isBlank()) {
            throw unauthenticatedError();
        }
        return jwt;
    }

    private static CurrentUserIdentity toIdentity(UserResponse user) {
        UUID userId = parseUserId(user.getId());

        if (user.getEmail().isBlank()
            || user.getStatus() == UserStatus.USER_STATUS_UNSPECIFIED
            || user.getStatus() == UserStatus.UNRECOGNIZED) {
            log.warn("User Service returned an incomplete profile");
            throw internalError();
        }
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw CommonErrors.accountInactive();
        }
        if (!user.getEmailVerified()) {
            throw CommonErrors.emailNotVerified();
        }
        return new CurrentUserIdentity(userId, user.getEmail(), true);
    }

    private static UUID parseUserId(String id) {
        try {
            UUID userId = UUID.fromString(id);
            // UUID.fromString accepts abbreviated forms; the canonical form is required.
            if (userId.toString().equalsIgnoreCase(id)) return userId;
        } catch (IllegalArgumentException ignored) {
            // Handled below.
        }
        log.warn("User Service returned an invalid user identifier");
        throw internalError();
    }

    /** Keeps the remote error's semantics without exposing infrastructure details. */
    private static ServiceException translate(Status status) {
        return switch (status.getCode()) {
            case UNAUTHENTICATED -> unauthenticatedError();
            case PERMISSION_DENIED -> new ServiceException(ErrorCode.PERMISSION_DENIED,
                safeDescription(status, "No permission for this operation"));
            case NOT_FOUND -> new ServiceException(ErrorCode.NOT_FOUND,
                safeDescription(status, "User profile not found"));
            case UNAVAILABLE -> new ServiceException(ErrorCode.UNAVAILABLE,
                "The users service is not available");
            case DEADLINE_EXCEEDED -> new ServiceException(ErrorCode.DEADLINE_EXCEEDED,
                "The users service did not answer in time");
            default -> {
                log.warn("Unexpected error from User Service: {}", status.getCode());
                yield internalError();
            }
        };
    }

    /** The descriptions of these codes come from User Service's ServiceException and are suitable for the client. */
    private static String safeDescription(Status status, String fallback) {
        String description = status.getDescription();
        return description == null || description.isBlank() ? fallback : description;
    }

    private static ServiceException unauthenticatedError() {
        return CommonErrors.authenticationRequired();
    }

    private static ServiceException internalError() {
        return CommonErrors.internal();
    }
}
