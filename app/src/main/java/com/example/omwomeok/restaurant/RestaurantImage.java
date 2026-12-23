package com.example.omwomeok.restaurant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/** 식당 사진 한 장 (FR-15). 파일은 S3 에 두고 DB 에는 위치(objectKey)만 둠 (ADR-004). */
@Entity
@Table(name = "restaurant_image", indexes = @Index(name = "idx_restaurant_image_restaurant", columnList = "restaurantId"))
public class RestaurantImage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long restaurantId;

    @Column(nullable = false, length = 200)
    private String objectKey;

    @Column(nullable = false, length = 30)
    private String contentType;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    protected RestaurantImage() {
    }

    public RestaurantImage(Long restaurantId, String objectKey, String contentType, LocalDateTime createdAt) {
        this.restaurantId = restaurantId;
        this.objectKey = objectKey;
        this.contentType = contentType;
        this.createdAt = createdAt;
    }

    public Long getId() {
        return id;
    }

    public Long getRestaurantId() {
        return restaurantId;
    }

    public String getObjectKey() {
        return objectKey;
    }

    public String getContentType() {
        return contentType;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
