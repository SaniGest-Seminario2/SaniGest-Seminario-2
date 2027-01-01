package com.sanigest.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.user.repository.UserRepository;

import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

class UserProfileServiceTest {

    private final UserRepository repository = mock(UserRepository.class);
    private final UserProfileService service = new UserProfileService(repository);

    @Test
    void rejectsAnEmptyListOrOneAboveTheMaximumWithoutQuerying() {
        assertInvalid(() -> service.getProfiles(List.of(), null));
        var tooMany = Stream.generate(UUID::randomUUID).limit(UserProfileService.MAX_IDS + 1).toList();
        assertInvalid(() -> service.getProfiles(tooMany, null));
        verifyNoInteractions(repository);
    }

    @Test
    void rejectsTextThatIsTooLong() {
        assertInvalid(() -> service.getProfiles(List.of(UUID.randomUUID()), "x".repeat(101)));
        verifyNoInteractions(repository);
    }

    @Test
    void thePatternEscapesWildcardsAndIsLowercase() {
        assertThat(UserProfileService.likePattern("Ana_50%\\")).isEqualTo("%ana\\_50\\%\\\\%");
    }

    private static void assertInvalid(Runnable call) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(ServiceException.class,
            exception -> assertThat(exception.getCode()).isEqualTo(ErrorCode.INVALID_ARGUMENT));
    }
}
