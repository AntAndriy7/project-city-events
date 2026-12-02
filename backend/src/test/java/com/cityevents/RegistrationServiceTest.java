package com.cityevents;

import com.cityevents.dto.auth.RegistrationRequest;
import com.cityevents.entity.User;
import com.cityevents.exception.EmailAlreadyRegisteredException;
import com.cityevents.repository.UserRepository;
import com.cityevents.service.AuthenticationService;
import com.cityevents.service.RegistrationService;
import java.sql.SQLException;
import java.util.UUID;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.Mock;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RegistrationServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private AuthenticationService authenticationService;

    @InjectMocks
    private RegistrationService registrationService;

    @Test
    void translatesAnEmailUniquenessRaceIntoAnEmailConflict() {
        RegistrationRequest request = new RegistrationRequest("race@example.com", UUID.randomUUID().toString(), "User");
        DataIntegrityViolationException failure = constraintFailure("uq_users_email", "23505");
        when(userRepository.existsByEmail(request.email())).thenReturn(false);
        when(passwordEncoder.encode(request.password())).thenReturn("synthetic-hash-" + UUID.randomUUID());
        when(userRepository.saveAndFlush(any(User.class))).thenThrow(failure);

        assertThatThrownBy(() -> registrationService.register(request))
                .isInstanceOf(EmailAlreadyRegisteredException.class);

        verifyNoInteractions(authenticationService);
    }

    @Test
    void propagatesOtherConstraintViolationsWithoutCallingThemEmailConflicts() {
        RegistrationRequest request = new RegistrationRequest("user@example.com", UUID.randomUUID().toString(), "User");
        DataIntegrityViolationException failure = constraintFailure("ck_users_role", "23514");
        when(userRepository.existsByEmail(request.email())).thenReturn(false);
        when(passwordEncoder.encode(request.password())).thenReturn("synthetic-hash-" + UUID.randomUUID());
        when(userRepository.saveAndFlush(any(User.class))).thenThrow(failure);

        assertThatThrownBy(() -> registrationService.register(request)).isSameAs(failure);

        verifyNoInteractions(authenticationService);
    }

    private static DataIntegrityViolationException constraintFailure(String constraint, String sqlState) {
        SQLException sqlException = new SQLException("Synthetic constraint violation", sqlState);
        ConstraintViolationException hibernateException = new ConstraintViolationException("Constraint violation", sqlException, constraint);
        return new DataIntegrityViolationException("Could not persist user", hibernateException);
    }
}
