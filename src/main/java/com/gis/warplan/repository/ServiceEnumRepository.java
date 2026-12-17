package com.gis.warplan.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import com.gis.warplan.domain.enums.EnumEntities;

/** Direct access to the {@code enum_services} rows for seeding and CSV label mapping. */
public interface ServiceEnumRepository extends JpaRepository<EnumEntities.Service, Long> {
}
