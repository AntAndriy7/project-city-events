package com.cityevents.controller;

import com.cityevents.dto.catalog.TagResponse;
import com.cityevents.service.CatalogService;
import jakarta.validation.constraints.Positive;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/tags")
@RequiredArgsConstructor
public class TagController {

    private final CatalogService catalogService;

    @GetMapping
    public List<TagResponse> getTags(@RequestParam(required = false) @Positive Long categoryId) {
        return catalogService.getTags(categoryId);
    }
}
