package com.gis.warplan.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.gis.warplan.domain.RmExecutiveDirective;

public interface RmExecutiveDirectiveRepository extends JpaRepository<RmExecutiveDirective, Long> {

    List<RmExecutiveDirective> findByScenarioIdOrderByDateTimeDescIdDesc(Long scenarioId);

    boolean existsBySideId(Long sideId);

    List<RmExecutiveDirective> findByScenarioId(Long scenarioId);

    boolean existsByAttachmentAssetId(Long attachmentAssetId);
}
