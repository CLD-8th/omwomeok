package com.example.omwomeok.restaurant;

import com.example.omwomeok.common.ApiException;
import com.example.omwomeok.restaurant.RestaurantDtos.CreateRestaurantRequest;
import com.example.omwomeok.restaurant.RestaurantDtos.CreateSlotRequest;
import com.example.omwomeok.restaurant.RestaurantDtos.ImageResponse;
import com.example.omwomeok.restaurant.RestaurantDtos.RestaurantDetailResponse;
import com.example.omwomeok.restaurant.RestaurantDtos.RestaurantResponse;
import com.example.omwomeok.restaurant.RestaurantDtos.RouletteResponse;
import com.example.omwomeok.restaurant.RestaurantDtos.SlotResponse;
import com.example.omwomeok.storage.ImageService;
import com.example.omwomeok.storage.ImageStorage.StoredImage;
import com.example.omwomeok.user.Role;
import com.example.omwomeok.user.UserRepository;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

@Service
public class RestaurantService {

    /** 예약 한 칸의 길이 (1시간). */
    static final Duration SLOT_LENGTH = Duration.ofHours(1);

    /** 식당 한 곳에 올릴 수 있는 사진 수 (FR-15). */
    static final int MAX_IMAGES_PER_RESTAURANT = 10;

    private final RestaurantRepository restaurants;
    private final SlotRepository slots;
    private final UserRepository users;
    private final RestaurantImageRepository images;
    private final ImageService imageService;
    private final TransactionTemplate tx;
    private final int bookingWindowDays;

    public RestaurantService(RestaurantRepository restaurants, SlotRepository slots, UserRepository users,
            RestaurantImageRepository images, ImageService imageService, TransactionTemplate tx,
            @Value("${app.booking-window-days:14}") int bookingWindowDays) {
        this.restaurants = restaurants;
        this.slots = slots;
        this.users = users;
        this.images = images;
        this.imageService = imageService;
        this.tx = tx;
        this.bookingWindowDays = bookingWindowDays;
    }

    @Transactional
    public RestaurantResponse create(CreateRestaurantRequest request) {
        if (!request.closeTime().isAfter(request.openTime())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_HOURS", "마감 시각은 시작 시각보다 늦어야 합니다.");
        }
        var owner = users.findById(request.ownerId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "OWNER_NOT_FOUND", "사장 계정을 찾을 수 없습니다."));
        if (owner.getRole() != Role.OWNER) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "NOT_AN_OWNER", "연결할 계정이 사장 계정이 아닙니다.");
        }
        Restaurant saved = restaurants.save(new Restaurant(request.name().trim(), request.category().trim(),
                request.address().trim(), request.description(), request.openTime(), request.closeTime(),
                owner.getId()));
        return RestaurantResponse.of(saved);
    }

    @Transactional(readOnly = true)
    public List<RestaurantResponse> search(String name, String category) {
        return restaurants.search(name == null ? "" : name.trim(), category == null ? "" : category.trim())
                .stream().map(RestaurantResponse::of).toList();
    }

    @Transactional(readOnly = true)
    public RestaurantDetailResponse get(Long id) {
        Restaurant restaurant = find(id);
        List<ImageResponse> photos = images.findByRestaurantIdOrderById(id).stream().map(ImageResponse::of).toList();
        return RestaurantDetailResponse.of(restaurant, photos);
    }

    @Transactional(readOnly = true)
    public List<SlotResponse> slotsOn(Long restaurantId, LocalDate date) {
        find(restaurantId);
        return slots.findByRestaurantIdAndSlotDateOrderByStartTime(restaurantId, date)
                .stream().map(SlotResponse::of).toList();
    }

    @Transactional
    public SlotResponse openSlot(Long ownerId, Long restaurantId, CreateSlotRequest request) {
        Restaurant restaurant = find(restaurantId);
        checkOwner(restaurant, ownerId);
        LocalDate today = LocalDate.now();
        if (request.date().isBefore(today) || request.date().isAfter(today.plusDays(bookingWindowDays))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "DATE_OUT_OF_RANGE",
                    "예약은 오늘부터 " + bookingWindowDays + "일 안의 날짜만 열 수 있습니다.");
        }
        LocalTime start = request.startTime();
        LocalTime end = start.plus(SLOT_LENGTH);
        boolean onTheHour = start.getMinute() == 0 && start.getSecond() == 0 && start.getNano() == 0;
        // 자정을 넘기면 end 가 start 보다 작아지므로 함께 막음
        boolean inHours = !start.isBefore(restaurant.getOpenTime()) && end.isAfter(start)
                && !end.isAfter(restaurant.getCloseTime());
        if (!onTheHour || !inHours) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SLOT_TIME",
                    "시간은 영업시간 안의 정각이어야 합니다 (한 칸은 1시간).");
        }
        if (slots.existsByRestaurantIdAndSlotDateAndStartTime(restaurantId, request.date(), start)) {
            throw slotExists();
        }
        try {
            Slot saved = slots.saveAndFlush(new Slot(restaurantId, request.date(), start, request.capacity()));
            return SlotResponse.of(saved);
        } catch (DataIntegrityViolationException e) {
            // 동시에 같은 시간을 열려고 한 경우 (유니크 제약이 막음)
            throw slotExists();
        }
    }

    /**
     * FR-15 : 사장이 자기 식당 사진을 올림.
     * 파일을 저장소(S3)에 먼저 올리고 DB 에 위치를 기록함 · 저장소 호출은 트랜잭션 밖에서 함.
     * DB 기록이 실패하면 올린 파일을 지움.
     */
    public ImageResponse addImage(Long ownerId, Long restaurantId, MultipartFile file) {
        Restaurant restaurant = find(restaurantId);
        checkOwner(restaurant, ownerId);
        ImageService.Checked checked = imageService.check(file);
        if (images.countByRestaurantId(restaurantId) >= MAX_IMAGES_PER_RESTAURANT) {
            throw imageLimit();
        }
        ImageService.Uploaded uploaded = imageService.store("restaurants/" + restaurantId, checked);
        try {
            RestaurantImage saved = tx.execute(status -> {
                // 동시에 올린 경우를 위해 트랜잭션 안에서 한 번 더 셈
                if (images.countByRestaurantId(restaurantId) >= MAX_IMAGES_PER_RESTAURANT) {
                    throw imageLimit();
                }
                return images.saveAndFlush(new RestaurantImage(restaurantId, uploaded.key(),
                        uploaded.contentType(), LocalDateTime.now()));
            });
            return ImageResponse.of(saved);
        } catch (RuntimeException e) {
            imageService.deleteQuietly(uploaded.key());
            throw e;
        }
    }

    /** FR-15 · FR-10 : 사진 파일을 내려줌. 저장소 호출 동안 DB 연결을 잡지 않도록 트랜잭션을 두지 않음. */
    public StoredImage imageFile(Long restaurantId, Long imageId) {
        RestaurantImage image = images.findByIdAndRestaurantId(imageId, restaurantId)
                .orElseThrow(RestaurantService::imageNotFound);
        StoredImage stored = imageService.load(image.getObjectKey());
        if (stored == null) {
            // 장애 전환 직후 S3 복제가 아직 안 된 사진 (RPO 1분, ADR-004)
            throw imageNotFound();
        }
        return new StoredImage(stored.bytes(), image.getContentType());
    }

    /**
     * FR-17 : 조건에 맞고 지금 예약할 수 있는 식당 하나를 무작위로 고름.
     * 날짜를 주지 않으면 오늘 · 오늘이면 이미 시작한 시간은 뺌.
     */
    @Transactional(readOnly = true)
    public RouletteResponse roulette(String category, LocalDate date) {
        LocalDateTime now = LocalDateTime.now();
        LocalDate today = now.toLocalDate();
        LocalDate day = date == null ? today : date;
        if (day.isBefore(today) || day.isAfter(today.plusDays(bookingWindowDays))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "DATE_OUT_OF_RANGE",
                    "오늘부터 " + bookingWindowDays + "일 안의 날짜만 고를 수 있습니다.");
        }
        Map<Long, List<Slot>> byRestaurant = new LinkedHashMap<>();
        for (Slot slot : slots.findAvailableOn(day, category == null ? "" : category.trim())) {
            if (LocalDateTime.of(slot.getSlotDate(), slot.getStartTime()).isAfter(now)) {
                byRestaurant.computeIfAbsent(slot.getRestaurantId(), k -> new ArrayList<>()).add(slot);
            }
        }
        if (byRestaurant.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "NO_CANDIDATE", "조건에 맞는 예약 가능한 식당이 없습니다.");
        }
        List<Long> candidates = new ArrayList<>(byRestaurant.keySet());
        Long picked = candidates.get(ThreadLocalRandom.current().nextInt(candidates.size()));
        return new RouletteResponse(RestaurantResponse.of(find(picked)), day,
                byRestaurant.get(picked).stream().map(SlotResponse::of).toList());
    }

    private static void checkOwner(Restaurant restaurant, Long ownerId) {
        if (!restaurant.getOwnerId().equals(ownerId)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "NOT_YOUR_RESTAURANT", "내 식당이 아닙니다.");
        }
    }

    private static ApiException imageLimit() {
        return new ApiException(HttpStatus.CONFLICT, "IMAGE_LIMIT",
                "식당 사진은 " + MAX_IMAGES_PER_RESTAURANT + "장까지 올릴 수 있습니다.");
    }

    private static ApiException imageNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "IMAGE_NOT_FOUND", "사진을 찾을 수 없습니다.");
    }

    private Restaurant find(Long id) {
        return restaurants.findById(id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "RESTAURANT_NOT_FOUND", "식당을 찾을 수 없습니다."));
    }

    private static ApiException slotExists() {
        return new ApiException(HttpStatus.CONFLICT, "SLOT_EXISTS", "이미 열려 있는 시간입니다.");
    }
}
