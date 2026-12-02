package com.cityevents.controller;

import com.cityevents.dto.user.UserResponse;
import com.cityevents.dto.catalog.TagResponse;
import com.cityevents.dto.user.UpdateInterestsRequest;
import com.cityevents.dto.user.UpdateProfileRequest;
import com.cityevents.service.UserService;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;

    @GetMapping("/me")
    public ResponseEntity<UserResponse> getCurrentUser(@AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header(HttpHeaders.PRAGMA, "no-cache")
                .body(userService.getCurrentUser(Long.parseLong(jwt.getSubject())));
    }

    @PatchMapping("/me")
    public ResponseEntity<UserResponse> updateProfile(@AuthenticationPrincipal Jwt jwt,
                                                     @Valid @RequestBody UpdateProfileRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header(HttpHeaders.PRAGMA, "no-cache")
                .body(userService.updateProfile(Long.parseLong(jwt.getSubject()), request));
    }

    @GetMapping("/me/interests")
    public ResponseEntity<List<TagResponse>> getInterests(@AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header(HttpHeaders.PRAGMA, "no-cache")
                .body(userService.getInterests(Long.parseLong(jwt.getSubject())));
    }

    @PutMapping("/me/interests")
    public ResponseEntity<List<TagResponse>> replaceInterests(@AuthenticationPrincipal Jwt jwt,
                                                            @Valid @RequestBody UpdateInterestsRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header(HttpHeaders.PRAGMA, "no-cache")
                .body(userService.replaceInterests(Long.parseLong(jwt.getSubject()), request));
    }
}
