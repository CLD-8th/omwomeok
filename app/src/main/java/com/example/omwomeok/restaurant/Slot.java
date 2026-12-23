package com.example.omwomeok.restaurant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.LocalDate;
import java.time.LocalTime;

/**
 * 예약 가능한 시간 한 칸. 자리 수(capacity)와 잡힌 수(reserved)를 한 행에 둠 (ADR-010).
 * reserved 는 조건부 UPDATE 로만 올림 (reserved &lt; capacity 일 때만) · 예약 기능에서 사용.
 */
@Entity
@Table(name = "slot", uniqueConstraints = @UniqueConstraint(name = "uk_slot_restaurant_time",
        columnNames = {"restaurantId", "slotDate", "startTime"}))
public class Slot {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long restaurantId;

    @Column(nullable = false)
    private LocalDate slotDate;

    @Column(nullable = false)
    private LocalTime startTime;

    @Column(nullable = false)
    private int capacity;

    @Column(nullable = false)
    private int reserved;

    protected Slot() {
    }

    public Slot(Long restaurantId, LocalDate slotDate, LocalTime startTime, int capacity) {
        this.restaurantId = restaurantId;
        this.slotDate = slotDate;
        this.startTime = startTime;
        this.capacity = capacity;
        this.reserved = 0;
    }

    public Long getId() {
        return id;
    }

    public Long getRestaurantId() {
        return restaurantId;
    }

    public LocalDate getSlotDate() {
        return slotDate;
    }

    public LocalTime getStartTime() {
        return startTime;
    }

    public int getCapacity() {
        return capacity;
    }

    public int getReserved() {
        return reserved;
    }

    public int getRemaining() {
        return capacity - reserved;
    }
}
