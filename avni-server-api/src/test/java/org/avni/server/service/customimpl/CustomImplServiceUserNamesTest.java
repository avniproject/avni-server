package org.avni.server.service.customimpl;

import org.avni.server.dao.EncounterRepository;
import org.avni.server.dao.EncounterTypeRepository;
import org.avni.server.dao.LocationRepository;
import org.avni.server.dao.UserRepository;
import org.avni.server.domain.Organisation;
import org.avni.server.domain.User;
import org.avni.server.domain.UserContext;
import org.avni.server.domain.factory.TestOrganisationBuilder;
import org.avni.server.domain.factory.UserBuilder;
import org.avni.server.framework.security.UserContextHolder;
import org.avni.server.service.LocationService;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// tanuh-webapp PE-391: the names of given logins, for the clinician web app's Health worker column.
public class CustomImplServiceUserNamesTest {
    private UserRepository userRepository;
    private CustomImplService service;

    @Before
    public void setUp() {
        userRepository = mock(UserRepository.class);
        service = new CustomImplService(mock(EncounterRepository.class), mock(EncounterTypeRepository.class),
                mock(LocationService.class), mock(LocationRepository.class), userRepository);
        signInTo(new TestOrganisationBuilder().setId(42L).build());
    }

    @After
    public void tearDown() {
        UserContextHolder.clear();
    }

    private void signInTo(Organisation organisation) {
        UserContext context = new UserContext();
        context.setUser(new UserBuilder().id(1L).userName("clinician@org").organisationId(42L).build());
        context.setOrganisation(organisation);
        UserContextHolder.create(context);
    }

    private static User user(String username, String name) {
        User user = new UserBuilder().userName(username).organisationId(42L).build();
        user.setName(name);
        return user;
    }

    @Test
    public void readsOnlyTheCallersOrganisation() {
        when(userRepository.findAllByOrganisationIdAndUsernameIn(eq(42L), any())).thenReturn(List.of(user("asha@org", "Asha")));
        assertThat(service.getUserNames(List.of("asha@org"))).isEqualTo(Map.of("asha@org", "Asha"));
        verify(userRepository).findAllByOrganisationIdAndUsernameIn(42L, Set.of("asha@org"));
    }

    @Test
    public void leavesOutABlankNameAndTrimsTheRest() {
        when(userRepository.findAllByOrganisationIdAndUsernameIn(eq(42L), any()))
                .thenReturn(List.of(user("blank@org", "  "), user("none@org", null), user("asha@org", " Asha ")));
        assertThat(service.getUserNames(List.of("blank@org", "none@org", "asha@org"))).isEqualTo(Map.of("asha@org", "Asha"));
    }

    @Test
    public void asksNothingForNoUsableLogin() {
        assertThat(service.getUserNames(List.of("", " "))).isEmpty();
        assertThat(service.getUserNames(Collections.emptyList())).isEmpty();
        verify(userRepository, never()).findAllByOrganisationIdAndUsernameIn(anyLong(), any());
    }

    @Test
    public void answersNothingWithoutAnOrganisation() {
        signInTo(null);
        assertThat(service.getUserNames(List.of("asha@org"))).isEmpty();
        verify(userRepository, never()).findAllByOrganisationIdAndUsernameIn(anyLong(), any());
    }

    @Test
    public void takes100LoginsAndRefuses101() {
        List<String> logins = new ArrayList<>();
        for (int i = 0; i < 100; i++) logins.add("w" + i + "@org");
        when(userRepository.findAllByOrganisationIdAndUsernameIn(eq(42L), any())).thenReturn(List.of());
        assertThat(service.getUserNames(logins)).isEmpty();
        logins.add("w100@org");
        assertThatThrownBy(() -> service.getUserNames(logins))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    }
}
