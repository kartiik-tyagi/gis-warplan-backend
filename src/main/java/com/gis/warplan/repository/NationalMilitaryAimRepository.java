package com.gis.warplan.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.gis.warplan.domain.NationalMilitaryAim;

public interface NationalMilitaryAimRepository extends JpaRepository<NationalMilitaryAim, Long> {

    List<NationalMilitaryAim> findByGameIdOrderByIdDesc(Long gameId);

    boolean existsBySideId(Long sideId);

    List<NationalMilitaryAim> findByGameId(Long gameId);

    boolean existsByAttachmentAssetId(Long attachmentAssetId);
}
