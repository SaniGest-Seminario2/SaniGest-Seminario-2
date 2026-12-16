package com.sanigest.company.client;

import com.sanigest.company.dtos.MemberProfile;
import com.sanigest.contract.user.v1.GetUserProfilesRequest;
import com.sanigest.contract.user.v1.UserProfile;
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.grpc.user.UserServiceClient;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.StatusRuntimeException;

import java.util.ArrayList;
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
 * Lee nombre y correo de miembros en User Service ({@code GetUserProfiles}), propagando el JWT del usuario.
 * <p>
 * Solo se invoca con IDs de una empresa sobre la que el actor ya pasó {@code MEMBERS_READ}: User Service no conoce
 * las empresas y confía en esa autorización previa. Es una llamada remota bloqueante con deadline: invocarla fuera
 * de transacciones. Divide los IDs en lotes del máximo que acepta User Service. Lectura: no se cachea, porque el
 * nombre y el correo pueden cambiar y el listado debe mostrar el valor actual.
 */
@Component
public class MemberProfileClient {

    private static final Logger log = LoggerFactory.getLogger(MemberProfileClient.class);

    /** Igual a {@code UserProfileService.MAX_IDS} de User Service. */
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
     * Perfiles de los IDs dados que existen y, si {@code text} no es nulo, coinciden con él.
     *
     * @return mapa por ID; los usuarios inexistentes o que no coinciden no aparecen
     * @throws ServiceException UNAVAILABLE / DEADLINE_EXCEEDED si User Service no responde; INTERNAL en otro caso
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
            for (UserProfile p : call(request.build(), authorization)) {
                UUID id = UUID.fromString(p.getId());
                result.put(id, new MemberProfile(id, p.getFirstName(), p.getLastName(), p.getEmail()));
            }
        }
        return result;
    }

    private List<UserProfile> call(GetUserProfilesRequest request, String authorization) {
        try {
            return client.getUserProfiles(request, authorization).getProfilesList();
        } catch (StatusRuntimeException e) {
            throw switch (e.getStatus().getCode()) {
                case UNAVAILABLE -> new ServiceException(ErrorCode.UNAVAILABLE,
                    "El servicio de usuarios no está disponible");
                case DEADLINE_EXCEEDED -> new ServiceException(ErrorCode.DEADLINE_EXCEEDED,
                    "El servicio de usuarios no respondió a tiempo");
                case UNAUTHENTICATED -> CommonErrors.authenticationRequired();
                default -> {
                    log.warn("Error inesperado de User Service en GetUserProfiles: {}", e.getStatus().getCode());
                    yield CommonErrors.internal();
                }
            };
        }
    }

    private String tokenValue() {
        Jwt jwt;
        try {
            jwt = authenticatedJwt.get();
        } catch (StatusRuntimeException e) {
            throw CommonErrors.authenticationRequired();
        }
        if (jwt == null || jwt.getTokenValue() == null || jwt.getTokenValue().isBlank()) {
            throw CommonErrors.authenticationRequired();
        }
        return jwt.getTokenValue();
    }
}
