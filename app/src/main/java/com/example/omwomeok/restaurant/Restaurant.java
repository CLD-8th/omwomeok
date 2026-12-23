package com.example.omwomeok.restaurant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.LocalTime;

@Entity
@Table(name = "restaurant", indexes = @Index(name = "idx_restaurant_owner", columnList = "ownerId"))
public class Restaurant {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(nullable = false, length = 30)
    private String category;

    @Column(nullable = false, length = 200)
    private String address;

    @Column(length = 1000)
    private String description;

    @Column(nullable = false)
    private LocalTime openTime;

    @Column(nullable = false)
    private LocalTime closeTime;

    /** 이 식당을 관리하는 사장 계정 (FR-18). */
    @Column(nullable = false)
    private Long ownerId;

    protected Restaurant() {
    }

    public Restaurant(String name, String category, String address, String description, LocalTime openTime,
            LocalTime closeTime, Long ownerId) {
        this.name = name;
        this.category = category;
        this.address = address;
        this.description = description;
        this.openTime = openTime;
        this.closeTime = closeTime;
        this.ownerId = ownerId;
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getCategory() {
        return category;
    }

    public String getAddress() {
        return address;
    }

    public String getDescription() {
        return description;
    }

    public LocalTime getOpenTime() {
        return openTime;
    }

    public LocalTime getCloseTime() {
        return closeTime;
    }

    public Long getOwnerId() {
        return ownerId;
    }
}
