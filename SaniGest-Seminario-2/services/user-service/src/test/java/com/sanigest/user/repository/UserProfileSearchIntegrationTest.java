package com.sanigest.user.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.sanigest.user.config.PostgreSqlTestConfig;
import com.sanigest.user.config.UserJpaTestConfig;
import com.sanigest.user.dtos.UserProfile;
import com.sanigest.user.entity.User;
import com.sanigest.user.service.UserProfileService;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ContextConfiguration;

@DataJpaTest
@ContextConfiguration(classes = UserJpaTestConfig.class)
@Import({PostgreSqlTestConfig.class, UserProfileService.class})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@DisplayName("Profile search by IDs")
class UserProfileSearchIntegrationTest {

    private static final String ISSUER = "http://localhost:8080/realms/sanigest";

    @Autowired private UserRepository repository;
    @Autowired private UserProfileService service;

    private User ana;
    private User luis;
    private User outsider;

    @BeforeEach
    void setUp() {
        ana = repository.saveAndFlush(new User(ISSUER, "s-ana", "Ana", "Martínez", "ana@pyme.do", true));
        luis = repository.saveAndFlush(new User(ISSUER, "s-luis", "Luis", "Gómez", "luis_g@pyme.do", true));
        outsider = repository.saveAndFlush(new User(ISSUER, "s-out", "Ana", "Ajena", "ana@otra.do", true));
    }

    @Test
    void withoutTextReturnsOnlyTheRequestedIdsAndIgnoresMissingOnes() {
        List<UserProfile> profiles = service.getProfiles(List.of(ana.getId(), luis.getId(), UUID.randomUUID()), null);

        assertThat(profiles).extracting(UserProfile::id).containsExactlyInAnyOrder(ana.getId(), luis.getId());
        assertThat(profiles).filteredOn(userProfile -> userProfile.id().equals(ana.getId())).singleElement()
            .satisfies(userProfile -> {
                assertThat(userProfile.firstName()).isEqualTo("Ana");
                assertThat(userProfile.email()).isEqualTo("ana@pyme.do");
            });
    }

    @Test
    void searchesByFullNameOrEmailWithoutLeavingTheIds() {
        var ids = List.of(ana.getId(), luis.getId());

        assertThat(service.getProfiles(ids, "ANA mar")).extracting(UserProfile::id).containsExactly(ana.getId());
        assertThat(service.getProfiles(ids, "pyme.do")).hasSize(2);
        // "ana" also matches the unrelated user, but they are not among the requested IDs.
        assertThat(service.getProfiles(ids, "ana")).extracting(UserProfile::id).containsExactly(ana.getId());
    }

    @Test
    void wildcardsAreSearchedLiterally() {
        var ids = List.of(ana.getId(), luis.getId(), outsider.getId());

        assertThat(service.getProfiles(ids, "%")).isEmpty();
        assertThat(service.getProfiles(ids, "_g@")).extracting(UserProfile::id).containsExactly(luis.getId());
    }
}
