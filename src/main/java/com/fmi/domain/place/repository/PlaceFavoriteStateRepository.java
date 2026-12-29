package com.fmi.domain.place.repository;

import com.fmi.domain.place.data.FavoritePlaceCandidate;
import com.fmi.domain.place.data.enums.PlaceType;
import java.time.LocalDateTime;
import java.util.List;

public interface PlaceFavoriteStateRepository {
    void save(Long placeId, Long userId, LocalDateTime favoritedAt);

    void cancel(Long placeId, Long userId, LocalDateTime canceledAt);

    List<FavoritePlaceCandidate> findFavorites(Long userId, PlaceType type, LocalDateTime lastFavoriteUpdatedAt);
}
