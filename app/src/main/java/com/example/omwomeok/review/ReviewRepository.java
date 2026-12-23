package com.example.omwomeok.review;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReviewRepository extends JpaRepository<Review, Long> {

    boolean existsByReservationId(Long reservationId);

    Optional<Review> findByIdAndRestaurantId(Long id, Long restaurantId);

    /** 후기와 작성자 이름 (작성자의 이메일 등은 꺼내지 않음). */
    record ReviewRow(Review review, String authorName) {
    }

    /** FR-16 : 식당의 후기를 최신순으로. */
    @Query("""
            select new com.example.omwomeok.review.ReviewRepository$ReviewRow(v, u.name)
            from Review v, User u
            where v.userId = u.id and v.restaurantId = :restaurantId
            order by v.createdAt desc, v.id desc
            """)
    List<ReviewRow> findForRestaurant(@Param("restaurantId") Long restaurantId);
}
