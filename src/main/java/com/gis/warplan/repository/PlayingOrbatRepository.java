package com.gis.warplan.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

import com.gis.warplan.domain.PlayingOrbat;

public interface PlayingOrbatRepository extends JpaRepository<PlayingOrbat, Long> {

    List<PlayingOrbat> findBySideId(Long sideId);

    List<PlayingOrbat> findByScenarioId(Long scenarioId);

    List<PlayingOrbat> findByGameId(Long gameId);

    List<PlayingOrbat> findByGameIdOrderByNameAsc(Long gameId);

    Optional<PlayingOrbat> findFirstByGameIdAndSideId(Long gameId, Long sideId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from PlayingOrbat o where o.id = :id and o.gameId = :gameId")
    Optional<PlayingOrbat> lockByIdAndGameId(@Param("id") Long id, @Param("gameId") Long gameId);
}
