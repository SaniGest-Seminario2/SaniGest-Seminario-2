package com.sanigest.user.service;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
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
 * User profiles by ID for other services (today, Company Service's member list).
 * <p>
 * User Service does not know which company each user belongs to: the calling service authorizes before requesting
 * the IDs, and the {@code service-auth} matrix limits who can invoke the operation. That is why only IDs are
 * accepted (the whole table is never listed or searched) and their number is bounded.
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
     * @param userIds internal IDs, between 1 and {@link #MAX_IDS}; repeated ones are ignored
     * @param query   optional text; it matches "first name last name" or the email, case-insensitively
     * @return the existing profiles that match; nonexistent IDs are omitted without an error
     */
    @Transactional(readOnly = true)
    public List<UserProfile> getProfiles(Collection<UUID> userIds, String query) {
        var ids = new LinkedHashSet<>(userIds);
        if (ids.isEmpty() || ids.size() > MAX_IDS) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "userIds: itemsBetween(min=1|max=" + MAX_IDS + ")");
        }
        String text = query == null ? "" : query.strip();
        if (text.length() > MAX_QUERY_LENGTH) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT,
                "query: maxCharactersExceeded(max=" + MAX_QUERY_LENGTH + ")");
        }
        List<User> users = text.isEmpty()
            ? repository.findAllById(ids)
            : repository.searchByIds(ids, likePattern(text));
        return users.stream()
            .map(user -> new UserProfile(user.getId(), user.getFirstName(), user.getLastName(), user.getEmail()))
            .toList();
    }

    /** "Contains" {@code LIKE} pattern, with the user's wildcards escaped (they are searched literally). */
    static String likePattern(String text) {
        String escaped = text.toLowerCase(Locale.ROOT)
            .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return "%" + escaped + "%";
    }
}
