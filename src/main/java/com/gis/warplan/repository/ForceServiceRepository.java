package com.gis.warplan.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import com.gis.warplan.domain.enums.EnumEntities;

/** Force service rows used by node types, unit levels, and arsenal weapons. */
public interface ForceServiceRepository extends JpaRepository<EnumEntities.ForceService, Long> {
}
