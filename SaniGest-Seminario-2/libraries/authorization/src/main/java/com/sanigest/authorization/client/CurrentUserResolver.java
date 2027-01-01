package com.sanigest.authorization.client;

import com.sanigest.authorization.config.properties.CurrentUserCacheProperties;
import com.sanigest.authorization.dtos.CurrentUserIdentity;
import com.sanigest.cache.service.CacheService;
import com.sanigest.cache.service.NoOpCacheService;
import com.sanigest.cache.utils.CacheKeys;
import com.sanigest.contract.user.v1.UserResponse;
import com.sanigest.contract.user.v1.UserStatus;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.RemoteErrors;
import com.sanigest.grpc.user.UserServiceClient;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.StatusRuntimeException;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Resolves the internal UUID of the JWT's user with User Service's {@code GetCurrentUser}, which requires a verified
 * email and {@code ACTIVE} status. It never uses Keycloak's {@code sub} as an identifier.
 * <p>
 * Blocking remote call with a deadline: invoke it before opening a transaction.
 * <p>
 * The already validated identity is cached by the {@code (issuer, sub)} of the gRPC context's JWT for
 * {@code sanigest.current-user-cache.ttl}; a suspension takes at most that TTL to take effect here. The cache is only
 * used if that JWT is the same as the one in the received header. Errors are never cached.
 */
public class CurrentUserResolver {

    private static final Logger log = LoggerFactory.getLogger(CurrentUserResolver.class);
    private static final int AUTHOR_LENGTH = 200;

    private final UserServiceClient client;
    private final Supplier<Jwt> contextJwt;
    private final CacheService cache;
    private final Duration cacheTtl;

    public CurrentUserResolver(UserServiceClient client, CacheService cache, CurrentUserCacheProperties cacheProperties) {
        this(client, GrpcSecurityContext::getJwt, cache, cacheProperties.ttl());
    }

    /** No cache (tests). */
    public CurrentUserResolver(UserServiceClient client) {
        this(client, () -> null, new NoOpCacheService(), Duration.ofMinutes(1));
    }

    CurrentUserResolver(UserServiceClient client, Supplier<Jwt> contextJwt, CacheService cache, Duration cacheTtl) {
        this.client = Objects.requireNonNull(client, "client");
        this.contextJwt = Objects.requireNonNull(contextJwt, "contextJwt");
        this.cache = Objects.requireNonNull(cache, "cache");
        this.cacheTtl = Objects.requireNonNull(cacheTtl, "cacheTtl");
    }

    /** @param authorization {@code Bearer <jwt>} header already validated by the gRPC interceptor */
    public CurrentUserIdentity resolve(String authorization) {
        Optional<String> key = cacheKey(authorization);
        if (key.isPresent()) {
            Optional<CurrentUserIdentity> cached = cache.get(key.get(), CurrentUserIdentity.class);
            if (cached.isPresent()) return cached.get();
        }
        CurrentUserIdentity identity = fetchIdentity(authorization);
        key.ifPresent(cacheKey -> cache.put(cacheKey, identity, cacheTtl));
        return identity;
    }

    /**
     * Hash of (issuer, sub) of the context's validated JWT, only if it is the header's: the caller builds the header
     * and is not trusted to choose the entry. Without a context or claims nothing is cached.
     */
    private Optional<String> cacheKey(String authorization) {
        Jwt jwt;
        try {
            jwt = contextJwt.get();
        } catch (RuntimeException exception) {
            return Optional.empty();
        }
        if (jwt == null || authorization == null || jwt.getIssuer() == null || jwt.getSubject() == null
            || jwt.getSubject().isBlank() || !authorization.equals("Bearer " + jwt.getTokenValue())) {
            return Optional.empty();
        }
        return Optional.of("current-user:" + CacheKeys.hash(jwt.getIssuer().toString(), jwt.getSubject()));
    }

    private CurrentUserIdentity fetchIdentity(String authorization) {
        UserResponse user;
        try {
            user = client.getCurrentUser(authorization);
        } catch (StatusRuntimeException exception) {
            throw RemoteErrors.translate(exception.getStatus(), "users");
        }
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw CommonErrors.accountInactive();
        }
        if (!user.getEmailVerified()) {
            throw CommonErrors.emailNotVerified();
        }
        String name = (user.getFirstName().strip() + " " + user.getLastName().strip()).strip();
        return new CurrentUserIdentity(parseUserId(user.getId()),
            name.isEmpty() ? shortenForAuthor(user.getEmail()) : name);
    }

    /** The columns of the author hold 200 characters and an email can have 254. */
    private static String shortenForAuthor(String email) {
        return email.length() <= AUTHOR_LENGTH ? email : email.substring(0, AUTHOR_LENGTH);
    }

    private static UUID parseUserId(String id) {
        try {
            UUID userId = UUID.fromString(id);
            // UUID.fromString accepts abbreviated forms; the canonical one is required.
            if (userId.toString().equalsIgnoreCase(id)) return userId;
        } catch (IllegalArgumentException ignored) {
            // handled below
        }
        log.warn("User Service returned an invalid user identifier");
        throw CommonErrors.internal();
    }
}
