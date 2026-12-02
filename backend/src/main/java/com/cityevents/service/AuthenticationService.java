package com.cityevents.service;

import com.cityevents.config.AuthProperties;
import com.cityevents.dto.auth.AuthenticationResponse;
import com.cityevents.dto.auth.LoginRequest;
import com.cityevents.entity.User;
import com.cityevents.exception.InvalidCredentialsException;
import com.cityevents.exception.InvalidRefreshTokenException;
import com.cityevents.mapper.UserMapper;
import com.cityevents.repository.UserRepository;
import java.util.UUID;
import java.util.Optional;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class AuthenticationService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final AccessTokenService accessTokenService;
    private final RefreshTokenService refreshTokenService;
    private final UserMapper userMapper;
    private final AuthProperties properties;
    private final String dummyPasswordHash;

    public AuthenticationService(UserRepository userRepository, PasswordEncoder passwordEncoder,
                                 AccessTokenService accessTokenService, RefreshTokenService refreshTokenService,
                                 UserMapper userMapper, AuthProperties properties) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.accessTokenService = accessTokenService;
        this.refreshTokenService = refreshTokenService;
        this.userMapper = userMapper;
        this.properties = properties;
        this.dummyPasswordHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    public AuthenticationResponse login(LoginRequest request) {
        Optional<User> user = userRepository.findByEmail(request.email());
        boolean matches = passwordEncoder.matches(request.password(),
                user.map(User::getPasswordHash).orElse(dummyPasswordHash));
        if (user.isEmpty() || !matches) {
            throw new InvalidCredentialsException();
        }
        return startSession(user.orElseThrow());
    }

    public AuthenticationResponse startSession(User user) {
        return response(refreshTokenService.issue(user));
    }

    public AuthenticationResponse refresh(String token) {
        // rotate commits session revocation before an invalid/reused token becomes a 401.
        RefreshTokenService.RefreshGrant grant = refreshTokenService.rotate(token)
                .orElseThrow(InvalidRefreshTokenException::new);
        return response(grant);
    }

    public void logout(String token) {
        refreshTokenService.revoke(token);
    }

    private AuthenticationResponse response(RefreshTokenService.RefreshGrant grant) {
        return new AuthenticationResponse(userMapper.toResponse(grant.user()),
                accessTokenService.issue(grant.user()), grant.token(), "Bearer",
                properties.accessTokenTtl().getSeconds(), grant.expiresAt());
    }
}
