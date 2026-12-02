package com.cityevents.service;

import com.cityevents.dto.user.UserResponse;
import com.cityevents.dto.catalog.TagResponse;
import com.cityevents.dto.user.UpdateInterestsRequest;
import com.cityevents.dto.user.UpdateProfileRequest;
import com.cityevents.entity.Tag;
import com.cityevents.entity.User;
import com.cityevents.exception.InvalidAccessTokenException;
import com.cityevents.exception.TagsNotFoundException;
import com.cityevents.mapper.UserMapper;
import com.cityevents.mapper.TagMapper;
import com.cityevents.repository.UserRepository;
import com.cityevents.repository.TagRepository;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UserService {

    private final UserRepository userRepository;
    private final UserMapper userMapper;
    private final TagRepository tagRepository;
    private final TagMapper tagMapper;

    public UserResponse getCurrentUser(long userId) {
        return userMapper.toResponse(userRepository.findById(userId).orElseThrow(InvalidAccessTokenException::new));
    }

    @Transactional
    public UserResponse updateProfile(long userId, UpdateProfileRequest request) {
        User user = lockCurrentUser(userId);
        user.updateDisplayName(request.displayName());
        userRepository.flush();
        return userMapper.toResponse(user);
    }

    public List<TagResponse> getInterests(long userId) {
        User user = userRepository.findWithInterestTagsById(userId).orElseThrow(InvalidAccessTokenException::new);
        return toInterestResponses(user.getInterestTags());
    }

    @Transactional
    public List<TagResponse> replaceInterests(long userId, UpdateInterestsRequest request) {
        User user = lockCurrentUser(userId);
        Set<Long> requestedIds = new TreeSet<>(request.tagIds());
        List<Tag> tags = requestedIds.isEmpty() ? List.of() : tagRepository.findDistinctByIdIn(requestedIds);
        Set<Long> foundIds = tags.stream().map(Tag::getId).collect(Collectors.toSet());
        List<Long> missingIds = requestedIds.stream().filter(id -> !foundIds.contains(id)).toList();
        if (!missingIds.isEmpty()) {
            throw new TagsNotFoundException(missingIds);
        }

        Set<Long> currentIds = user.getInterestTags().stream().map(Tag::getId).collect(Collectors.toSet());
        if (!currentIds.equals(requestedIds)) {
            user.replaceInterestTags(tags);
            userRepository.flush();
        }
        return toInterestResponses(tags);
    }

    private User lockCurrentUser(long userId) {
        return userRepository.findByIdForUpdate(userId).orElseThrow(InvalidAccessTokenException::new);
    }

    private List<TagResponse> toInterestResponses(Collection<Tag> tags) {
        return tagMapper.toResponses(tags.stream().sorted(Comparator.comparing(Tag::getCode)).toList());
    }
}
