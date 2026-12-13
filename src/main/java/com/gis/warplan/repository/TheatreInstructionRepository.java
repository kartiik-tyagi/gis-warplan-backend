package com.gis.warplan.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.gis.warplan.domain.TheatreInstruction;

public interface TheatreInstructionRepository extends JpaRepository<TheatreInstruction, Long> {

    List<TheatreInstruction> findByGameIdOrderByIssueDateTimeDescIdDesc(Long gameId);

    List<TheatreInstruction> findByGameIdAndTheatrePlayingNodeIdOrderByIssueDateTimeDescIdDesc(
            Long gameId, String theatrePlayingNodeId);
}
