package com.gis.warplan.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.gis.warplan.domain.ExerciseDocumentFile;
import com.gis.warplan.domain.ExerciseDocumentOwnerType;

public interface ExerciseDocumentFileRepository extends JpaRepository<ExerciseDocumentFile, Long> {

    List<ExerciseDocumentFile> findByOwnerTypeAndOwnerIdOrderByIdAsc(
            ExerciseDocumentOwnerType ownerType, Long ownerId);

    boolean existsByOwnerTypeAndOwnerId(ExerciseDocumentOwnerType ownerType, Long ownerId);

    long countByOwnerTypeAndOwnerId(ExerciseDocumentOwnerType ownerType, Long ownerId);
}