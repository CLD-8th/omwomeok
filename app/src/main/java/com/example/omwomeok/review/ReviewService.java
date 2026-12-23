package com.example.omwomeok.review;

import com.example.omwomeok.common.ApiException;
import com.example.omwomeok.reservation.Reservation;
import com.example.omwomeok.reservation.ReservationRepository;
import com.example.omwomeok.reservation.ReservationStatus;
import com.example.omwomeok.restaurant.RestaurantRepository;
import com.example.omwomeok.restaurant.SlotRepository;
import com.example.omwomeok.review.ReviewDtos.ReviewResponse;
import com.example.omwomeok.storage.ImageService;
import com.example.omwomeok.storage.ImageStorage.StoredImage;
import com.example.omwomeok.user.UserRepository;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

/**
 * FR-16 후기.
 * - 내 예약 중 방문 완료(VISITED) 인 것에만 쓸 수 있고, 예약 한 건에 하나 (reservationId 유니크)
 * - 사진은 선택 · 사진을 올릴 수 없는 때(EKS 전환 중 · 저장소 장애)에는 사진 없는 후기만 받음 (ADR-004)
 */
@Service
public class ReviewService {

    private final ReviewRepository reviews;
    private final ReservationRepository reservations;
    private final SlotRepository slots;
    private final RestaurantRepository restaurants;
    private final UserRepository users;
    private final ImageService imageService;
    private final TransactionTemplate tx;

    public ReviewService(ReviewRepository reviews, ReservationRepository reservations, SlotRepository slots,
            RestaurantRepository restaurants, UserRepository users, ImageService imageService,
            TransactionTemplate tx) {
        this.reviews = reviews;
        this.reservations = reservations;
        this.slots = slots;
        this.restaurants = restaurants;
        this.users = users;
        this.imageService = imageService;
        this.tx = tx;
    }

    public ReviewResponse create(Long userId, Long reservationId, int rating, String content, MultipartFile image) {
        if (rating < 1 || rating > 5) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_RATING", "별점은 1~5 사이여야 합니다.");
        }
        String text = content == null ? "" : content.trim();
        if (text.isEmpty() || text.length() > 1000) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CONTENT", "후기 내용은 1~1000자여야 합니다.");
        }
        // 사진을 올리기 전에 쓸 수 있는 예약인지 먼저 확인 (헛된 업로드를 막음)
        Long restaurantId = reviewableRestaurant(userId, reservationId);
        ImageService.Checked checked = hasFile(image) ? imageService.check(image) : null;
        ImageService.Uploaded uploaded = checked == null ? null
                : imageService.store("reviews/" + restaurantId, checked);
        try {
            Review saved = tx.execute(status -> {
                reviewableRestaurant(userId, reservationId);
                return reviews.saveAndFlush(new Review(reservationId, restaurantId, userId, rating, text,
                        uploaded == null ? null : uploaded.key(), uploaded == null ? null : uploaded.contentType(),
                        LocalDateTime.now()));
            });
            String author = users.findById(userId).map(u -> u.getName()).orElse(null);
            return ReviewResponse.of(saved, author);
        } catch (RuntimeException e) {
            if (uploaded != null) {
                imageService.deleteQuietly(uploaded.key());
            }
            if (e instanceof DataIntegrityViolationException) {
                // 같은 예약으로 동시에 두 번 쓴 경우 (유니크 제약이 막음)
                throw reviewExists();
            }
            throw e;
        }
    }

    @Transactional(readOnly = true)
    public List<ReviewResponse> forRestaurant(Long restaurantId) {
        if (!restaurants.existsById(restaurantId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "RESTAURANT_NOT_FOUND", "식당을 찾을 수 없습니다.");
        }
        return reviews.findForRestaurant(restaurantId).stream()
                .map(row -> ReviewResponse.of(row.review(), row.authorName())).toList();
    }

    /** 후기 사진 파일. 저장소 호출 동안 DB 연결을 잡지 않도록 트랜잭션을 두지 않음. */
    public StoredImage imageFile(Long restaurantId, Long reviewId) {
        Review review = reviews.findByIdAndRestaurantId(reviewId, restaurantId)
                .filter(v -> v.getImageKey() != null)
                .orElseThrow(ReviewService::imageNotFound);
        StoredImage stored = imageService.load(review.getImageKey());
        if (stored == null) {
            throw imageNotFound();
        }
        return new StoredImage(stored.bytes(), review.getImageContentType());
    }

    /** 내 예약이고 방문 완료이며 아직 후기가 없으면 그 식당 번호를 돌려줌. */
    private Long reviewableRestaurant(Long userId, Long reservationId) {
        Reservation reservation = reservations.findById(reservationId)
                .filter(r -> r.getUserId().equals(userId))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "RESERVATION_NOT_FOUND", "예약을 찾을 수 없습니다."));
        if (reservation.getStatus() != ReservationStatus.VISITED) {
            throw new ApiException(HttpStatus.CONFLICT, "NOT_VISITED", "방문 완료된 예약에만 후기를 쓸 수 있습니다.");
        }
        if (reviews.existsByReservationId(reservationId)) {
            throw reviewExists();
        }
        return slots.findById(reservation.getSlotId()).orElseThrow().getRestaurantId();
    }

    private static boolean hasFile(MultipartFile file) {
        return file != null && !file.isEmpty();
    }

    private static ApiException reviewExists() {
        return new ApiException(HttpStatus.CONFLICT, "REVIEW_EXISTS", "이 예약에는 이미 후기를 썼습니다.");
    }

    private static ApiException imageNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "IMAGE_NOT_FOUND", "사진을 찾을 수 없습니다.");
    }
}
