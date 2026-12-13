package com.gis.warplan.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.gis.warplan.domain.CoscInstruction;

public interface CoscInstructionRepository extends JpaRepository<CoscInstruction, Long> {

    List<CoscInstruction> findByGameIdOrderByIssueDateTimeDescIdDesc(Long gameId);

    List<CoscInstruction> findByGameIdAndTheatrePlayingNodeIdOrderByIssueDateTimeDescIdDesc(
            Long gameId, String theatrePlayingNodeId);

    Optional<CoscInstruction> findByIdAndGameId(Long id, Long gameId);
}