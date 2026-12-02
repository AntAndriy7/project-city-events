package com.cityevents.controller;

import com.cityevents.dto.catalog.CategoryResponse;
import com.cityevents.service.CatalogService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/categories")
@RequiredArgsConstructor
public class CategoryController {

    private final CatalogService catalogService;

    @GetMapping
    public List<CategoryResponse> getCategories() {
        return catalogService.getCategories();
    }
}
