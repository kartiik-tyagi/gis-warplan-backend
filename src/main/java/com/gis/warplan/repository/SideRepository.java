package com.gis.warplan.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.gis.warplan.domain.Country;
import com.gis.warplan.domain.Side;

public interface SideRepository extends JpaRepository<Side, Long> {

    List<Side> findByName(String name);

    List<Side> findByGameId(Long gameId);

    List<Side> findByKind(String kind);

    Optional<Side> findByCountry(Country country);

    long countByThemeId(Long themeId);

    List<Side> findByThemeId(Long themeId);

    boolean existsByIcon(String icon);

    boolean existsByAssetFolder(String assetFolder);
}
