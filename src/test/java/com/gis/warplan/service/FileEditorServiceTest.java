package com.gis.warplan.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gis.warplan.service.FileEditorService.DirectoryListing;
import com.gis.warplan.service.FileEditorService.FileDocument;
import com.gis.warplan.service.FileEditorService.ValidationResult;
import com.gis.warplan.web.BadRequestException;
import com.gis.warplan.web.ConflictException;
import com.gis.warplan.web.ForbiddenException;
import com.gis.warplan.web.NotFoundException;

class FileEditorServiceTest {

    @TempDir
    Path tempDir;

    private FileEditorService service;

    @BeforeEach
    void setUp() throws Exception {
        service = new FileEditorService(tempDir, 1024 * 64, new ObjectMapper());
        Files.writeString(tempDir.resolve("notes.txt"), "hello world\nline 2", StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("config.json"), "{\"name\":\"warplan\",\"enabled\":true}\n", StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("app.yaml"), "name: warplan\nport: 8091\n", StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("layout.xml"), "<root><item id=\"1\">Alpha</item></root>", StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("binary.exe"), "nope", StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve(".env"), "SECRET=123", StandardCharsets.UTF_8);
        Path nested = Files.createDirectories(tempDir.resolve("configs/sub"));
        Files.writeString(nested.resolve("nested.yml"), "mode: prod\n", StandardCharsets.UTF_8);
    }

    @Test
    void listsDirectoriesAndFiltersHiddenAndSearch() {
        DirectoryListing root = service.list("", "");
        assertThat(root.entries()).extracting(FileEditorService.FileEntry::name)
                .contains("configs", "notes.txt", "config.json", "app.yaml", "layout.xml", "binary.exe")
                .doesNotContain(".env");

        FileEditorService.FileEntry exe = root.entries().stream()
                .filter(e -> e.name().equals("binary.exe"))
                .findFirst().orElseThrow();
        assertThat(exe.supported()).isFalse();

        DirectoryListing searched = service.list("", "yaml");
        assertThat(searched.entries()).extracting(FileEditorService.FileEntry::name)
                .containsExactly("app.yaml");

        DirectoryListing nested = service.list("configs/sub", "");
        assertThat(nested.breadcrumbs()).extracting(FileEditorService.Breadcrumb::name)
                .containsExactly("Workspace", "configs", "sub");
        assertThat(nested.entries()).extracting(FileEditorService.FileEntry::name)
                .containsExactly("nested.yml");
    }

    @Test
    void readsAndPersistsAllSupportedFormats() {
        FileDocument txt = service.read("notes.txt");
        assertThat(txt.language()).isEqualTo("plaintext");
        assertThat(txt.content()).contains("hello world");

        FileDocument updatedTxt = service.save("notes.txt", "updated text\n", txt.version(), false);
        assertThat(updatedTxt.version()).isNotEqualTo(txt.version());
        assertThat(service.read("notes.txt").content()).isEqualTo("updated text\n");

        FileDocument json = service.read("config.json");
        assertThat(json.language()).isEqualTo("json");
        service.save("config.json", "{\"name\":\"updated\",\"enabled\":false}\n", json.version(), false);
        assertThat(service.read("config.json").content()).contains("\"updated\"");

        FileDocument yaml = service.read("app.yaml");
        assertThat(yaml.language()).isEqualTo("yaml");
        service.save("app.yaml", "name: updated\nport: 9000\n", yaml.version(), false);
        assertThat(service.read("app.yaml").content()).contains("9000");

        FileDocument xml = service.read("layout.xml");
        assertThat(xml.language()).isEqualTo("xml");
        service.save("layout.xml", "<root><item id=\"2\">Bravo</item></root>", xml.version(), false);
        assertThat(service.read("layout.xml").content()).contains("Bravo");
    }

    @Test
    void detectsExternalModificationConflict() throws Exception {
        FileDocument opened = service.read("config.json");
        Files.writeString(tempDir.resolve("config.json"), "{\"changed\":\"externally\"}", StandardCharsets.UTF_8);

        assertThatThrownBy(() -> service.save("config.json", "{\"mine\":true}", opened.version(), false))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void saveAsCreatesNewFileAndGuardsOverwrite() {
        FileDocument created = service.saveAs("configs/new-file.json", "{\"ok\":true}", false, false);
        assertThat(created.path()).isEqualTo("configs/new-file.json");
        assertThat(service.read("configs/new-file.json").content()).isEqualTo("{\"ok\":true}");

        assertThatThrownBy(() -> service.saveAs("configs/new-file.json", "{\"ok\":false}", false, false))
                .isInstanceOf(ConflictException.class);

        FileDocument overwritten = service.saveAs("configs/new-file.json", "{\"ok\":false}", true, false);
        assertThat(overwritten.content()).isEqualTo("{\"ok\":false}");
    }

    @Test
    void validatesJsonYamlXmlAndBlocksInvalidSaveUnlessForced() {
        ValidationResult badJson = service.validate("json", "{bad json");
        assertThat(badJson.valid()).isFalse();
        assertThat(badJson.line()).isNotNull();

        ValidationResult badYaml = service.validate("yaml", "a: [1, 2\n  b: 3");
        assertThat(badYaml.valid()).isFalse();

        ValidationResult badXml = service.validate("xml", "<root><unclosed></root>");
        assertThat(badXml.valid()).isFalse();
        assertThat(badXml.line()).isNotNull();

        FileDocument opened = service.read("config.json");
        assertThatThrownBy(() -> service.save("config.json", "{invalid", opened.version(), false))
                .isInstanceOf(BadRequestException.class);

        FileDocument forced = service.save("config.json", "{invalid", opened.version(), true);
        assertThat(forced.content()).isEqualTo("{invalid");
    }

    @Test
    void blocksSecurityViolations() {
        assertThatThrownBy(() -> service.read("../secret.txt"))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.list("configs/../../etc", ""))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.read(".env"))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.read("binary.exe"))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.read("does-not-exist.txt"))
                .isInstanceOf(NotFoundException.class);

        FileDocument opened = service.read("notes.txt");
        String huge = "x".repeat(1024 * 70);
        assertThatThrownBy(() -> service.save("notes.txt", huge, opened.version(), false))
                .isInstanceOf(BadRequestException.class);
    }
}
