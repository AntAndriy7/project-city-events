package com.cityevents.mapper;

import com.cityevents.dto.event.EventResponse;
import com.cityevents.dto.event.PublicEventResponse;
import com.cityevents.entity.Category;
import com.cityevents.entity.Event;
import com.cityevents.entity.Tag;
import java.util.List;
import java.util.Set;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingConstants;
import org.mapstruct.ReportingPolicy;

@Mapper(componentModel = MappingConstants.ComponentModel.SPRING, unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface EventMapper {

    @Mapping(target = "organizerId", source = "organizer.id")
    @Mapping(target = "organizerName", source = "organizer.displayName")
    @Mapping(target = "categoryIds", source = "categories")
    @Mapping(target = "tagIds", source = "tags")
    EventResponse toResponse(Event event);

    @Mapping(target = "organizerName", source = "organizer.displayName")
    @Mapping(target = "categoryIds", source = "categories")
    @Mapping(target = "tagIds", source = "tags")
    PublicEventResponse toPublicResponse(Event event);

    default List<Long> toCategoryIds(Set<Category> categories) {
        return categories == null ? List.of() : categories.stream().map(Category::getId).sorted().toList();
    }

    default List<Long> toTagIds(Set<Tag> tags) {
        return tags == null ? List.of() : tags.stream().map(Tag::getId).sorted().toList();
    }
}
