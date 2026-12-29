package com.fmi.domain.place.repository;

import com.fmi.domain.place.data.enums.PlaceType;
import java.time.LocalDateTime;

public interface PlaceFavoriteRepositoryCustom {
    long countFavorites(Long userId, PlaceType type, LocalDateTime now);
}
