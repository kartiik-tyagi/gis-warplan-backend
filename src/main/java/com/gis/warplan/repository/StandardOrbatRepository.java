package com.gis.warplan.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.gis.warplan.domain.StandardOrbat;

import jakarta.persistence.LockModeType;

public interface StandardOrbatRepository extends JpaRepository<StandardOrbat, Long> {

    List<StandardOrbat> findBySideId(Long sideId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from StandardOrbat o where o.sideId = :sideId")
    Optional<StandardOrbat> lockBySideId(@Param("sideId") Long sideId);
}
