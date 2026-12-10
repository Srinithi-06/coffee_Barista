
package com.demo.coffee.repository;

import com.demo.coffee.entity.CoffeeRecommendation;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CoffeeRecommendationRepository
        extends JpaRepository<CoffeeRecommendation, Long> {

}
