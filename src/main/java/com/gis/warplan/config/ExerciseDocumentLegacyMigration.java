package com.gis.warplan.config;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import com.gis.warplan.domain.ExerciseDocumentOwnerType;
import com.gis.warplan.domain.NationalMilitaryAim;
import com.gis.warplan.domain.RmExecutiveDirective;
import com.gis.warplan.domain.Scenario;
import com.gis.warplan.repository.NationalMilitaryAimRepository;
import com.gis.warplan.repository.RmExecutiveDirectiveRepository;
import com.gis.warplan.repository.ScenarioRepository;
import com.gis.warplan.service.ExerciseDocumentFileService;
import com.gis.warplan.service.ExerciseDocumentFileService.LegacyAttachment;

@Component
public class ExerciseDocumentLegacyMigration implements ApplicationRunner {

    private final ScenarioRepository scenarios;
    private final RmExecutiveDirectiveRepository directives;
    private final NationalMilitaryAimRepository aims;
    private final ExerciseDocumentFileService files;

    public ExerciseDocumentLegacyMigration(ScenarioRepository scenarios, RmExecutiveDirectiveRepository directives,
            NationalMilitaryAimRepository aims, ExerciseDocumentFileService files) {
        this.scenarios = scenarios;
        this.directives = directives;
        this.aims = aims;
        this.files = files;
    }

    @Override
    public void run(ApplicationArguments args) {
        for (Scenario scenario : scenarios.findAll()) {
            if (scenario.getAttachmentAssetId() != null) {
                files.migrateLegacy(ExerciseDocumentOwnerType.SCENARIO, scenario.getId(), scenarioLegacy(scenario));
            }
        }
        for (RmExecutiveDirective row : directives.findAll()) {
            if (row.getAttachmentAssetId() != null) {
                files.migrateLegacy(ExerciseDocumentOwnerType.RM_DIRECTIVE, row.getId(), directiveLegacy(row));
            }
        }
        for (NationalMilitaryAim row : aims.findAll()) {
            if (row.getAttachmentAssetId() != null) {
                files.migrateLegacy(ExerciseDocumentOwnerType.NATIONAL_AIM, row.getId(), aimLegacy(row));
            }
        }
    }

    private static LegacyAttachment scenarioLegacy(Scenario scenario) {
        return new LegacyAttachment(scenario.getAttachmentAssetId(), scenario.getAttachedFile(), null);
    }

    private static LegacyAttachment directiveLegacy(RmExecutiveDirective row) {
        return new LegacyAttachment(row.getAttachmentAssetId(), row.getAttachedFile(), null);
    }

    private static LegacyAttachment aimLegacy(NationalMilitaryAim row) {
        return new LegacyAttachment(row.getAttachmentAssetId(), row.getAttachedFile(), null);
    }
}