package com.cityevents.repository;

import com.cityevents.entity.Tag;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TagRepository extends JpaRepository<Tag, Long> {

    @EntityGraph(attributePaths = "categories")
    List<Tag> findAllByOrderByCodeAsc();

    @EntityGraph(attributePaths = "categories")
    List<Tag> findDistinctByCategoriesIdOrderByCodeAsc(Long categoryId);

    @EntityGraph(attributePaths = "categories")
    List<Tag> findDistinctByIdIn(Collection<Long> ids);
}
