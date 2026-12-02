package com.cityevents.exception;

import java.util.List;
import lombok.Getter;

@Getter
public class CategoriesNotFoundException extends RuntimeException {

    private final List<Long> missingCategoryIds;

    public CategoriesNotFoundException(List<Long> missingCategoryIds) {
        super("One or more categories do not exist.");
        this.missingCategoryIds = List.copyOf(missingCategoryIds);
    }
}
