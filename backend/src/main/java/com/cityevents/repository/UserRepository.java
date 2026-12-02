package com.cityevents.repository;

import com.cityevents.entity.User;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<User, Long> {

    boolean existsByEmail(String email);

    Optional<User> findByEmail(String email);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select account from User account where account.id = :id")
    Optional<User> findByIdForUpdate(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select account from User account where account.id = :id")
    Optional<User> findByIdForReadLock(@Param("id") Long id);

    @EntityGraph(attributePaths = {"interestTags", "interestTags.categories"})
    @Query("select distinct account from User account where account.id = :id")
    Optional<User> findWithInterestTagsById(@Param("id") Long id);
}
