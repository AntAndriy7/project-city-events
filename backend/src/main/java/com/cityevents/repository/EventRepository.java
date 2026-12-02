package com.cityevents.repository;

import com.cityevents.entity.Event;
import com.cityevents.entity.EventStatus;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EventRepository extends JpaRepository<Event, Long> {

    @Query(value = "select e.id from Event e where e.organizer.id = :organizerId",
            countQuery = "select count(e) from Event e where e.organizer.id = :organizerId")
    Page<Long> findIdsByOrganizerId(@Param("organizerId") Long organizerId, Pageable pageable);

    @EntityGraph(attributePaths = {"organizer", "categories", "tags"})
    @Query("""
            select distinct e from Event e
            where e.organizer.id = :organizerId and e.id in :eventIds
            order by e.createdAt desc, e.id desc
            """)
    List<Event> findOwnedWithDetails(@Param("organizerId") Long organizerId,
                                    @Param("eventIds") Collection<Long> eventIds);

    @EntityGraph(attributePaths = {"organizer", "categories", "tags"})
    Optional<Event> findByIdAndOrganizerId(Long id, Long organizerId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Event e where e.id = :id and e.organizer.id = :organizerId")
    Optional<Event> findOwnedByIdForUpdate(@Param("id") Long id, @Param("organizerId") Long organizerId);

    @Query("""
            select e.id from Event e
            where e.status = :status and e.cancelledAt is null and e.startsAt > :now
            """)
    Page<Long> findModerationIds(@Param("status") EventStatus status, @Param("now") Instant now, Pageable pageable);

    @EntityGraph(attributePaths = {"organizer", "categories", "tags"})
    @Query("""
            select distinct e from Event e where e.id in :eventIds
            order by e.updatedAt asc, e.id asc
            """)
    List<Event> findModerationEventsWithDetails(@Param("eventIds") Collection<Long> eventIds);

    @Query("""
            select e.id from Event e
            where e.status = com.cityevents.entity.EventStatus.APPROVED and e.cancelledAt is null
                and (:q = '' or locate(lower(:q), lower(e.title)) > 0
                    or locate(lower(:q), lower(e.description)) > 0)
                and (:categoryId is null or exists (
                    select matching.id from Event matching join matching.categories category
                    where matching.id = e.id and category.id = :categoryId))
                and (:tagId is null or exists (
                    select matching.id from Event matching join matching.tags tag
                    where matching.id = e.id and tag.id = :tagId))
                and e.startsAt >= coalesce(:startsAtFrom, e.startsAt)
                and e.startsAt <= coalesce(:startsAtThrough, e.startsAt)
                and e.priceUah <= coalesce(:maxPriceUah, e.priceUah)
            order by e.startsAt asc, e.id asc
            """)
    Page<Long> findPublishedIds(@Param("q") String q,
                                @Param("categoryId") Long categoryId,
                                @Param("tagId") Long tagId,
                                @Param("startsAtFrom") Instant startsAtFrom,
                                @Param("startsAtThrough") Instant startsAtThrough,
                                @Param("maxPriceUah") BigDecimal maxPriceUah,
                                Pageable pageable);

    @EntityGraph(attributePaths = {"organizer", "categories", "tags"})
    @Query("""
            select distinct e from Event e
            where e.status = com.cityevents.entity.EventStatus.APPROVED and e.cancelledAt is null
                and e.id in :eventIds
            order by e.startsAt asc, e.id asc
            """)
    List<Event> findPublishedWithDetails(@Param("eventIds") Collection<Long> eventIds);

    @EntityGraph(attributePaths = {"organizer", "categories", "tags"})
    @Query("""
            select distinct e from Event e
            where e.id = :eventId and e.status = com.cityevents.entity.EventStatus.APPROVED
                and e.cancelledAt is null
            """)
    Optional<Event> findPublishedById(@Param("eventId") long eventId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Event e where e.id = :id")
    Optional<Event> findByIdForUpdate(@Param("id") Long id);
}
