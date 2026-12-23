package com.example.omwomeok.restaurant;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SlotRepository extends JpaRepository<Slot, Long> {

    List<Slot> findByRestaurantIdAndSlotDateOrderByStartTime(Long restaurantId, LocalDate slotDate);

    boolean existsByRestaurantIdAndSlotDateAndStartTime(Long restaurantId, LocalDate slotDate, LocalTime startTime);

    /**
     * ADR-010 : 남은 자리 조건을 UPDATE 한 문장에 넣어, 확인과 차감 사이에 다른 요청이 끼어들 수 없게 함.
     * 영향 받은 행이 0 이면 마감 (또는 없는 슬롯).
     */
    @Modifying
    @Query("update Slot s set s.reserved = s.reserved + 1 where s.id = :id and s.reserved < s.capacity")
    int reserveOne(@Param("id") Long id);

    /** 취소 · 만료로 자리를 돌려줌. 0 아래로 내려가지 않게 조건을 둠. */
    @Modifying
    @Query("update Slot s set s.reserved = s.reserved - 1 where s.id = :id and s.reserved > 0")
    int releaseOne(@Param("id") Long id);

    /**
     * FR-17 : 그 날 남은 자리가 있는 슬롯 (종류가 비어 있으면 모든 종류). 오늘의 지난 시간은 서비스에서 거름.
     * 식당별로 묶기 쉽게 식당 · 시간 순서로 돌려줌.
     */
    @Query("""
            select s from Slot s, Restaurant r
            where s.restaurantId = r.id and s.slotDate = :date and s.reserved < s.capacity
              and (:category = '' or r.category = :category)
            order by s.restaurantId, s.startTime
            """)
    List<Slot> findAvailableOn(@Param("date") LocalDate date, @Param("category") String category);
}
