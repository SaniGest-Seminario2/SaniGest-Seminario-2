package com.sanigest.user.services;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.user.dtos.UserProfile;
import com.sanigest.user.entity.User;
import com.sanigest.user.repository.UserRepository;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Perfiles de usuarios por ID para otros servicios (hoy, el listado de miembros de Company Service).
 * <p>
 * User Service no sabe a qué empresa pertenece cada usuario: la autorización la hace el servicio llamador antes de
 * pedir los IDs, y la matriz {@code service-auth} limita quién puede invocar la operación. Por eso solo se aceptan
 * IDs (nunca se lista ni se busca sobre toda la tabla) y se acota su cantidad.
 */
@Service
public class UserProfileService {

    public static final int MAX_IDS = 500;
    public static final int MAX_QUERY_LENGTH = 100;

    private final UserRepository repository;

    public UserProfileService(UserRepository repository) {
        this.repository = repository;
    }

    /**
     * @param userIds IDs internos, entre 1 y {@link #MAX_IDS}; los repetidos se ignoran
     * @param query   texto opcional; coincide sin distinguir mayúsculas con "nombre apellido" o con el correo
     * @return los perfiles existentes que coinciden; los IDs inexistentes se omiten sin error
     */
    @Transactional(readOnly = true)
    public List<UserProfile> getProfiles(Collection<UUID> userIds, String query) {
        var ids = new LinkedHashSet<>(userIds);
        if (ids.isEmpty() || ids.size() > MAX_IDS) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "userIds: Debe tener entre 1 y " + MAX_IDS + " elementos");
        }
        String text = query == null ? "" : query.strip();
        if (text.length() > MAX_QUERY_LENGTH) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT,
                "query: No debe superar " + MAX_QUERY_LENGTH + " caracteres");
        }
        List<User> users = text.isEmpty()
            ? repository.findAllById(ids)
            : repository.searchByIds(ids, likePattern(text));
        return users.stream()
            .map(u -> new UserProfile(u.getId(), u.getFirstName(), u.getLastName(), u.getEmail()))
            .toList();
    }

    /** Patrón {@code LIKE} "contiene", con los comodines del usuario escapados (se buscan literalmente). */
    static String likePattern(String text) {
        String escaped = text.toLowerCase(Locale.ROOT)
            .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return "%" + escaped + "%";
    }
}
