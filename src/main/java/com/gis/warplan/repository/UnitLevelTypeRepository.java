package com.gis.warplan.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.gis.warplan.domain.UnitLevelType;

public interface UnitLevelTypeRepository extends JpaRepository<UnitLevelType, Long> {

    Optional<UnitLevelType> findByNameIgnoreCase(String name);
}
