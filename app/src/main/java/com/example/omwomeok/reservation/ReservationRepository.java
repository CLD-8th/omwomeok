package com.example.omwomeok.reservation;

import com.example.omwomeok.reservation.ReservationDtos.MyReservationResponse;
import com.example.omwomeok.reservation.ReservationDtos.OwnerReservationResponse;
import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReservationRepository extends JpaRepository<Reservation, Long> {

    Optional<Reservation> findByHoldId(Long holdId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Reservation r where r.id = :id")
    Optional<Reservation> findByIdForUpdate(@Param("id") Long id);

    /** FR-06 : 내 예약을 식당 · 날짜와 함께, 가까운 날짜가 위로 오게. */
    @Query("""
            select new com.example.omwomeok.reservation.ReservationDtos$MyReservationResponse(
                r.id, r.status, rest.id, rest.name, s.slotDate, s.startTime, r.createdAt)
            from Reservation r, Slot s, Restaurant rest
            where r.slotId = s.id and s.restaurantId = rest.id and r.userId = :userId
            order by s.slotDate desc, s.startTime desc, r.id desc
            """)
    List<MyReservationResponse> findMine(@Param("userId") Long userId);

    /** FR-07 : 내 식당들의 그날 예약 (취소된 것도 상태와 함께 보여 줌). */
    @Query("""
            select new com.example.omwomeok.reservation.ReservationDtos$OwnerReservationResponse(
                r.id, rest.id, rest.name, s.slotDate, s.startTime, u.name, r.status, r.createdAt)
            from Reservation r, Slot s, Restaurant rest, User u
            where r.slotId = s.id and s.restaurantId = rest.id and r.userId = u.id
              and rest.ownerId = :ownerId and s.slotDate = :date
            order by s.startTime, r.id
            """)
    List<OwnerReservationResponse> findForOwner(@Param("ownerId") Long ownerId, @Param("date") LocalDate date);

    /** FR-11 : 내 식당의 예약만 잠가서 가져옴 (남의 식당 예약이면 비어 있음). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select r from Reservation r
            where r.id = :id and r.slotId in (
                select s.id from Slot s, Restaurant rest
                where s.restaurantId = rest.id and rest.ownerId = :ownerId)
            """)
    Optional<Reservation> findOwnedForUpdate(@Param("id") Long id, @Param("ownerId") Long ownerId);
}
