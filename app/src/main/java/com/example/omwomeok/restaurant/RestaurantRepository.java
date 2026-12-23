package com.example.omwomeok.restaurant;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RestaurantRepository extends JpaRepository<Restaurant, Long> {

    /** 이름은 일부 일치(대소문자 무시), 종류는 정확히 일치. 빈 문자열이면 그 조건을 쓰지 않음. */
    @Query("""
            select r from Restaurant r
            where (:name = '' or lower(r.name) like lower(concat('%', :name, '%')))
              and (:category = '' or r.category = :category)
            order by r.name
            """)
    List<Restaurant> search(@Param("name") String name, @Param("category") String category);
}
