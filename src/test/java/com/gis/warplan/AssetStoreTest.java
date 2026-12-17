package com.gis.warplan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;

import com.gis.warplan.domain.ApplicationSlot;
import com.gis.warplan.domain.AssetKind;
import com.gis.warplan.domain.Scenario;
import com.gis.warplan.domain.Side;
import com.gis.warplan.repository.AssetRepository;
import com.gis.warplan.repository.ScenarioRepository;
import com.gis.warplan.repository.SideRepository;
import com.gis.warplan.service.AssetLayout;
import com.gis.warplan.service.AssetManagementService;
import com.gis.warplan.service.AssetService;
import com.gis.warplan.service.ScenarioAttachmentService;
import com.gis.warplan.web.BadRequestException;
import com.gis.warplan.web.NotFoundException;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:assetstore;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
class AssetStoreTest {

    @Autowired
    private AssetService assets;
    @Autowired
    private AssetManagementService settings;
    @Autowired
    private AssetRepository repository;
    @Autowired
    private ScenarioAttachmentService attachments;
    @Autowired
    private ScenarioRepository scenarios;
    @Autowired
    private SideRepository sides;

    @Test
    void legacyLabelsKeepTheLowestUserId() {
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("9", Map.of("circle.svg", "Later"));
        nested.put("2", Map.of("circle.svg", "First"));
        Map<String, String> flat = AssetService.flattenLabels(nested);
        assertThat(flat).containsEntry("circle.svg", "First");
    }

    @Test
    void aDocumentIsNotAnIconAndATinyLimitIsEnforced() {
        assertThatThrownBy(() -> assets.storeUpload(AssetKind.ICON, "notes.pdf", "hello".getBytes(), null))
                .isInstanceOf(BadRequestException.class);
        settings.updateLimits(8L, AssetService.DEFAULT_IMAGE_MAX, AssetService.DEFAULT_DOCUMENT_MAX);
        try {
            assertThatThrownBy(() -> assets.storeUpload(AssetKind.ICON, "mark.png", "0123456789".getBytes(), null))
                    .isInstanceOf(BadRequestException.class)
                    .hasMessageContaining("8 bytes");
        } finally {
            settings.updateLimits(AssetService.DEFAULT_ICON_MAX, AssetService.DEFAULT_IMAGE_MAX, AssetService.DEFAULT_DOCUMENT_MAX);
        }
    }

    @Test
    void aPathCannotLeaveTheFolderAndAMissingFileIsNotFound() {
        assertThatThrownBy(() -> assets.readByKey("../secret.txt")).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> assets.readByKey("icons/missing.png")).isInstanceOf(NotFoundException.class);
    }

    @Test
    void aLabelIsStoredOnTheAssetForEveryone() {
        var stored = assets.storeUpload(AssetKind.DOCUMENT, "brief.txt", "orders".getBytes(), null);
        var labeled = assets.setLabel(stored.getId(), "Orders");
        assertThat(repository.findById(labeled.getId()).orElseThrow().getLabel()).isEqualTo("Orders");
        assertThat(assets.list(AssetKind.DOCUMENT).stream().filter(item -> item.getId().equals(labeled.getId())).findFirst().orElseThrow().displayName())
                .isEqualTo("Orders");
    }

    @Test
    void aMissingApplicationPictureIsNullAndAScenarioFileIsRemovedWithTheScenario() throws Exception {
        assertThat(assets.readApplication(null)).isNull();
        assertThat(assets.applicationUrl(ApplicationSlot.LOGO)).isNotBlank();

        Scenario scenario = new Scenario();
        scenario.setName("Asset scenario");
        scenario = scenarios.save(scenario);
        MockMultipartFile file = new MockMultipartFile("file", "note.txt", "text/plain", "hello".getBytes());
        attachments.store(scenario.getId(), file);
        scenario = scenarios.findById(scenario.getId()).orElseThrow();
        Long assetId = scenario.getAttachmentAssetId();
        assertThat(assetId).isNotNull();
        attachments.purge(scenario.getId());
        assertThat(repository.findById(assetId)).isEmpty();
    }

    @Test
    void startupCreatesSharedFoldersAndACountrySideKeepsItsFolderAfterRename() throws Exception {
        assets.ensureLayout();
        Path root = Paths.get(settings.path()).toAbsolutePath().normalize();
        assertThat(Files.isDirectory(root.resolve("Shared").resolve("Symbols"))).isTrue();
        assertThat(Files.isDirectory(root.resolve("Shared").resolve("Images"))).isTrue();
        assertThat(Files.isDirectory(root.resolve("Shared").resolve("Files"))).isTrue();
        assertThat(Files.isDirectory(root.resolve("Shared").resolve("Others"))).isTrue();
        assertThat(Files.isDirectory(root.resolve("Shared").resolve("Application"))).isTrue();

        Side side = new Side();
        side.setName("Folder " + UUID.randomUUID().toString().substring(0, 8));
        side.setKind("side");
        side = sides.saveAndFlush(side);
        assets.ensureSideFolders(side);
        side = sides.findById(side.getId()).orElseThrow();
        String folder = side.getAssetFolder();
        assertThat(folder).isNotBlank();
        assertThat(Files.isDirectory(root.resolve(folder).resolve("Symbols"))).isTrue();
        assertThat(Files.isDirectory(root.resolve(folder).resolve("Others"))).isTrue();

        side.setName("Renamed " + UUID.randomUUID().toString().substring(0, 8));
        sides.save(side);
        assets.ensureSideFolders(sides.findById(side.getId()).orElseThrow());
        assertThat(sides.findById(side.getId()).orElseThrow().getAssetFolder()).isEqualTo(folder);
        assertThat(Files.isDirectory(root.resolve(folder))).isTrue();
    }

    @Test
    void scanRegistersNewLayoutFilesAndLeavesOldPathsReadable() throws Exception {
        assets.ensureLayout();
        Path root = Paths.get(settings.path()).toAbsolutePath().normalize();
        String unique = "scan-" + UUID.randomUUID().toString().substring(0, 8);
        Path managed = root.resolve("Shared").resolve("Symbols").resolve(unique + ".svg");
        Files.writeString(managed, "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 8 8\"><rect width=\"8\" height=\"8\"/></svg>");
        Path leftover = root.resolve(unique + "-old.svg");
        Files.writeString(leftover, "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 8 8\"><circle cx=\"4\" cy=\"4\" r=\"3\"/></svg>");

        assets.scanCatalog(Map.of());
        List<String> listed = assets.list(AssetKind.ICON, null, true, unique).stream().map(item -> item.getStorageKey()).toList();
        assertThat(listed).contains("Shared/Symbols/" + unique + ".svg");
        assertThat(assets.list(AssetKind.ICON).stream().map(item -> item.getStorageKey()).toList())
                .doesNotContain(unique + "-old.svg");
        assertThat(new String(assets.readByKey(unique + "-old.svg").bytes(), StandardCharsets.UTF_8)).contains("<svg");
        assertThat(AssetLayout.isManagedKey("Shared/Symbols/" + unique + ".svg", java.util.Set.of())).isTrue();
    }

    @Test
    void othersRejectKnownTypesAndBulkUploadKeepsTheGoodFile() {
        assertThatThrownBy(() -> assets.storeUpload(AssetKind.OTHER, "mark.png", "png".getBytes(), null))
                .isInstanceOf(BadRequestException.class);
        var stored = assets.storeUpload(AssetKind.OTHER, "pack.zip", "zip-bytes".getBytes(), null);
        assertThat(stored.getStorageKey()).startsWith("Shared/Others/");
        assertThat(assets.readByKey(stored.getStorageKey()).inline()).isFalse();

        settings.updateLimits(AssetService.DEFAULT_ICON_MAX, AssetService.DEFAULT_IMAGE_MAX, 8L);
        try {
            assertThatThrownBy(() -> assets.storeUpload(AssetKind.OTHER, "big.bin", "0123456789".getBytes(), null))
                    .isInstanceOf(BadRequestException.class)
                    .hasMessageContaining("8 bytes");
        } finally {
            settings.updateLimits(AssetService.DEFAULT_ICON_MAX, AssetService.DEFAULT_IMAGE_MAX, AssetService.DEFAULT_DOCUMENT_MAX);
        }

        var bulk = assets.storeUploads(AssetKind.DOCUMENT, List.of(
                new AssetService.NamedBytes("ok.txt", "hello".getBytes()),
                new AssetService.NamedBytes("bad.exe", "nope".getBytes())), null, AssetService.Destination.sharedArea());
        assertThat(bulk.stored()).hasSize(1);
        assertThat(bulk.failed()).hasSize(1);
    }
}
