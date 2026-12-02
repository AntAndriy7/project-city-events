package com.cityevents.mapper;

import com.cityevents.dto.catalog.TagResponse;
import com.cityevents.entity.Category;
import com.cityevents.entity.Tag;
import java.util.List;
import java.util.Set;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingConstants;
import org.mapstruct.ReportingPolicy;

@Mapper(componentModel = MappingConstants.ComponentModel.SPRING, unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface TagMapper {

    @Mapping(target = "categoryIds", source = "categories")
    TagResponse toResponse(Tag tag);

    List<TagResponse> toResponses(List<Tag> tags);

    default List<Long> toCategoryIds(Set<Category> categories) {
        if (categories == null) {
            return List.of();
        }
        return categories.stream().map(Category::getId).sorted().toList();
    }
}
