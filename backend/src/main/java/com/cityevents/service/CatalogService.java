package com.cityevents.service;

import com.cityevents.dto.catalog.CategoryResponse;
import com.cityevents.dto.catalog.TagResponse;
import com.cityevents.exception.CategoryNotFoundException;
import com.cityevents.mapper.CategoryMapper;
import com.cityevents.mapper.TagMapper;
import com.cityevents.repository.CategoryRepository;
import com.cityevents.repository.TagRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class CatalogService {

    private final CategoryRepository categoryRepository;
    private final TagRepository tagRepository;
    private final CategoryMapper categoryMapper;
    private final TagMapper tagMapper;

    public List<CategoryResponse> getCategories() {
        return categoryMapper.toResponses(categoryRepository.findAllByOrderBySortOrderAscIdAsc());
    }

    public List<TagResponse> getTags(Long categoryId) {
        if (categoryId == null) {
            return tagMapper.toResponses(tagRepository.findAllByOrderByCodeAsc());
        }
        if (!categoryRepository.existsById(categoryId)) {
            throw new CategoryNotFoundException(categoryId);
        }
        return tagMapper.toResponses(tagRepository.findDistinctByCategoriesIdOrderByCodeAsc(categoryId));
    }
}
