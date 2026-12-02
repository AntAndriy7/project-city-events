package com.cityevents.exception;

import java.util.List;
import lombok.Getter;

@Getter
public class TagsNotFoundException extends RuntimeException {

    private final List<Long> missingTagIds;

    public TagsNotFoundException(List<Long> missingTagIds) {
        super("One or more tags do not exist.");
        this.missingTagIds = List.copyOf(missingTagIds);
    }
}
