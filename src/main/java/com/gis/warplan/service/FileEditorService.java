package com.gis.warplan.service;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.xml.sax.InputSource;
import org.xml.sax.SAXParseException;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.MarkedYAMLException;
import org.yaml.snakeyaml.error.YAMLException;

import com.fasterxml.jackson.core.JsonLocation;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gis.warplan.config.WarplanProperties;
import com.gis.warplan.web.BadRequestException;
import com.gis.warplan.web.ConflictException;
import com.gis.warplan.web.ForbiddenException;
import com.gis.warplan.web.NotFoundException;

@Service
public class FileEditorService {

    private static final Logger log = LogManager.getLogger(FileEditorService.class);

    public static final Set<String> SUPPORTED_EXTENSIONS = Set.of("txt", "json", "yaml", "yml", "xml");

    private final Path root;
    private final long maxFileBytes;
    private final ObjectMapper objectMapper;

    @Autowired
    public FileEditorService(WarplanProperties properties, ObjectMapper objectMapper) {
        this.root = Path.of(properties.getFileEditor().getRoot()).toAbsolutePath().normalize();
        this.maxFileBytes = properties.getFileEditor().getMaxFileBytes();
        this.objectMapper = objectMapper;
        ensureRoot();
    }

    /** Constructor for tests with an explicit sandbox root. */
    public FileEditorService(Path root, long maxFileBytes, ObjectMapper objectMapper) {
        this.root = root.toAbsolutePath().normalize();
        this.maxFileBytes = maxFileBytes;
        this.objectMapper = objectMapper;
        ensureRoot();
    }

    private void ensureRoot() {
        try {
            Files.createDirectories(root);
        } catch (IOException ex) {
            throw new IllegalStateException("Could not initialize file editor root: " + root, ex);
        }
    }

    public Path getRoot() {
        return root;
    }

    public DirectoryListing list(String relativePath, String search) {
        Path dir = resolveExistingDirectory(relativePath);
        String query = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
        List<FileEntry> entries = new ArrayList<>();
        try (Stream<Path> stream = Files.list(dir)) {
            stream.forEach(item -> {
                String name = item.getFileName().toString();
                if (isHiddenOrSensitive(name)) {
                    return;
                }
                if (Files.isSymbolicLink(item) && !isInsideRealRoot(item)) {
                    return;
                }
                if (!query.isEmpty() && !name.toLowerCase(Locale.ROOT).contains(query)) {
                    return;
                }
                boolean isDir = Files.isDirectory(item);
                String ext = isDir ? "" : extensionOf(name);
                boolean supported = !isDir && SUPPORTED_EXTENSIONS.contains(ext);
                long size = 0;
                Instant modified = null;
                try {
                    if (!isDir) {
                        size = Files.size(item);
                    }
                    modified = Files.getLastModifiedTime(item).toInstant();
                } catch (IOException ignored) {
                    // Best-effort metadata
                }
                entries.add(new FileEntry(
                        name,
                        toRelative(item),
                        isDir ? "directory" : "file",
                        ext,
                        supported,
                        size,
                        modified));
            });
        } catch (IOException ex) {
            log.warn("Failed to list directory path={}", relativePath, ex);
            throw new BadRequestException("Could not read directory contents.");
        }
        entries.sort(Comparator
                .comparing((FileEntry e) -> !"directory".equals(e.type()))
                .thenComparing(e -> e.name().toLowerCase(Locale.ROOT)));
        String normPath = toRelative(dir);
        return new DirectoryListing(normPath, breadcrumbsFor(normPath), entries);
    }

    public FileDocument read(String relativePath) {
        Path file = resolveExistingFile(relativePath);
        String ext = requireSupportedExtension(file);
        try {
            long size = Files.size(file);
            if (size > maxFileBytes) {
                throw new BadRequestException("File exceeds the maximum allowed size of " + maxFileBytes + " bytes.");
            }
            byte[] bytes = Files.readAllBytes(file);
            String content = new String(bytes, StandardCharsets.UTF_8);
            Instant modified = Files.getLastModifiedTime(file).toInstant();
            String version = sha256(bytes);
            log.info("FileEditor read path={} bytes={}", toRelative(file), bytes.length);
            return new FileDocument(
                    file.getFileName().toString(),
                    toRelative(file),
                    ext,
                    languageFor(ext),
                    content,
                    "UTF-8",
                    bytes.length,
                    modified,
                    version);
        } catch (IOException ex) {
            log.warn("FileEditor read failed path={}", relativePath, ex);
            throw new BadRequestException("Could not read the file.");
        }
    }

    public FileDocument save(String relativePath, String content, String expectedVersion, boolean forceSave) {
        if (content == null) {
            throw new BadRequestException("File content is required.");
        }
        Path file = resolveExistingFile(relativePath);
        String ext = requireSupportedExtension(file);
        byte[] nextBytes = content.getBytes(StandardCharsets.UTF_8);
        if (nextBytes.length > maxFileBytes) {
            throw new BadRequestException("Content exceeds the maximum allowed size of " + maxFileBytes + " bytes.");
        }
        if (!forceSave) {
            ValidationResult validation = validate(ext, content);
            if (!validation.valid()) {
                throw new BadRequestException("File contains validation errors: " + validation.message());
            }
        }
        try {
            byte[] currentBytes = Files.readAllBytes(file);
            String currentVersion = sha256(currentBytes);
            if (expectedVersion != null && !expectedVersion.isBlank() && !currentVersion.equals(expectedVersion)) {
                throw new ConflictException("The file was modified externally since it was opened. Reload before saving.");
            }
            writeAtomically(file, nextBytes);
            Instant modified = Files.getLastModifiedTime(file).toInstant();
            String newVersion = sha256(nextBytes);
            log.info("FileEditor save path={} bytes={}", toRelative(file), nextBytes.length);
            return new FileDocument(
                    file.getFileName().toString(),
                    toRelative(file),
                    ext,
                    languageFor(ext),
                    content,
                    "UTF-8",
                    nextBytes.length,
                    modified,
                    newVersion);
        } catch (IOException ex) {
            log.warn("FileEditor save failed path={}", relativePath, ex);
            throw new BadRequestException("Could not save the file.");
        }
    }

    public FileDocument saveAs(String relativePath, String content, boolean overwrite, boolean forceSave) {
        if (content == null) {
            throw new BadRequestException("File content is required.");
        }
        Path file = resolveTargetFile(relativePath);
        String ext = requireSupportedExtension(file);
        byte[] nextBytes = content.getBytes(StandardCharsets.UTF_8);
        if (nextBytes.length > maxFileBytes) {
            throw new BadRequestException("Content exceeds the maximum allowed size of " + maxFileBytes + " bytes.");
        }
        if (!forceSave) {
            ValidationResult validation = validate(ext, content);
            if (!validation.valid()) {
                throw new BadRequestException("File contains validation errors: " + validation.message());
            }
        }
        if (Files.exists(file) && !overwrite) {
            throw new ConflictException("A file already exists at this location. Confirm overwrite to replace it.");
        }
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
                if (!isInsideRealRoot(parent)) {
                    throw new ForbiddenException("Target directory is outside the allowed workspace.");
                }
            }
            writeAtomically(file, nextBytes);
            Instant modified = Files.getLastModifiedTime(file).toInstant();
            String newVersion = sha256(nextBytes);
            log.info("FileEditor saveAs path={} bytes={}", toRelative(file), nextBytes.length);
            return new FileDocument(
                    file.getFileName().toString(),
                    toRelative(file),
                    ext,
                    languageFor(ext),
                    content,
                    "UTF-8",
                    nextBytes.length,
                    modified,
                    newVersion);
        } catch (IOException ex) {
            log.warn("FileEditor saveAs failed path={}", relativePath, ex);
            throw new BadRequestException("Could not save the file.");
        }
    }

    public ValidationResult validate(String formatOrExt, String content) {
        String ext = normalizeFormat(formatOrExt);
        if (!SUPPORTED_EXTENSIONS.contains(ext)) {
            throw new BadRequestException("Unsupported file format: " + formatOrExt);
        }
        String text = content == null ? "" : content;
        return switch (ext) {
            case "txt" -> ValidationResult.ok("Plain text does not require structural validation.");
            case "json" -> validateJson(text);
            case "yaml", "yml" -> validateYaml(text);
            case "xml" -> validateXml(text);
            default -> ValidationResult.ok("Valid.");
        };
    }

    private ValidationResult validateJson(String text) {
        try {
            objectMapper.readTree(text);
            return ValidationResult.ok("Valid JSON.");
        } catch (JsonProcessingException ex) {
            JsonLocation loc = ex.getLocation();
            Integer line = loc != null && loc.getLineNr() > 0 ? loc.getLineNr() : null;
            Integer col = loc != null && loc.getColumnNr() > 0 ? loc.getColumnNr() : null;
            String msg = ex.getOriginalMessage() != null ? ex.getOriginalMessage() : "Invalid JSON syntax.";
            return ValidationResult.fail(msg, line, col);
        }
    }

    private ValidationResult validateYaml(String text) {
        try {
            LoaderOptions options = new LoaderOptions();
            options.setAllowDuplicateKeys(false);
            Yaml yaml = new Yaml(new SafeConstructor(options));
            for (Object ignored : yaml.loadAll(text)) {
                // Consume all YAML documents to validate syntax completely
            }
            return ValidationResult.ok("Valid YAML.");
        } catch (MarkedYAMLException ex) {
            Integer line = ex.getProblemMark() != null ? ex.getProblemMark().getLine() + 1 : null;
            Integer col = ex.getProblemMark() != null ? ex.getProblemMark().getColumn() + 1 : null;
            String msg = ex.getProblem() != null ? ex.getProblem() : "Invalid YAML syntax.";
            return ValidationResult.fail(msg, line, col);
        } catch (YAMLException ex) {
            return ValidationResult.fail(ex.getMessage() != null ? ex.getMessage() : "Invalid YAML syntax.", null, null);
        }
    }

    private ValidationResult validateXml(String text) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            DocumentBuilder builder = factory.newDocumentBuilder();
            builder.setErrorHandler(null);
            builder.parse(new InputSource(new StringReader(text)));
            return ValidationResult.ok("Valid XML.");
        } catch (SAXParseException ex) {
            Integer line = ex.getLineNumber() > 0 ? ex.getLineNumber() : null;
            Integer col = ex.getColumnNumber() > 0 ? ex.getColumnNumber() : null;
            return ValidationResult.fail(ex.getMessage() != null ? ex.getMessage() : "Invalid XML syntax.", line, col);
        } catch (Exception ex) {
            return ValidationResult.fail(ex.getMessage() != null ? ex.getMessage() : "Invalid XML syntax.", null, null);
        }
    }

    private void writeAtomically(Path target, byte[] bytes) throws IOException {
        Path parent = target.getParent();
        Path temp = Files.createTempFile(parent, ".file-editor-", ".tmp");
        try {
            Files.write(temp, bytes);
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private Path resolveExistingDirectory(String relativePath) {
        Path candidate = resolveNormalized(relativePath, true);
        if (!Files.exists(candidate)) {
            throw new NotFoundException("Directory not found.");
        }
        if (!Files.isDirectory(candidate)) {
            throw new BadRequestException("Path is not a directory.");
        }
        if (!isInsideRealRoot(candidate)) {
            throw new ForbiddenException("Access outside the allowed workspace is forbidden.");
        }
        return candidate;
    }

    private Path resolveExistingFile(String relativePath) {
        Path candidate = resolveNormalized(relativePath, false);
        if (!Files.exists(candidate, LinkOption.NOFOLLOW_LINKS) && !Files.exists(candidate)) {
            throw new NotFoundException("File not found.");
        }
        if (!isInsideRealRoot(candidate)) {
            throw new ForbiddenException("Access outside the allowed workspace is forbidden.");
        }
        if (!Files.isRegularFile(candidate)) {
            throw new BadRequestException("Path is not a regular file.");
        }
        return candidate;
    }

    private Path resolveTargetFile(String relativePath) {
        Path candidate = resolveNormalized(relativePath, false);
        if (Files.exists(candidate, LinkOption.NOFOLLOW_LINKS)) {
            if (!isInsideRealRoot(candidate)) {
                throw new ForbiddenException("Access outside the allowed workspace is forbidden.");
            }
            if (Files.isDirectory(candidate)) {
                throw new BadRequestException("Target path is a directory.");
            }
        }
        return candidate;
    }

    private Path resolveNormalized(String relativePath, boolean allowEmpty) {
        String cleaned = relativePath == null ? "" : relativePath.trim().replace('\\', '/');
        if (cleaned.contains("\0")) {
            throw new BadRequestException("Invalid path.");
        }
        while (cleaned.startsWith("/")) {
            cleaned = cleaned.substring(1);
        }
        if (cleaned.isEmpty()) {
            if (!allowEmpty) {
                throw new BadRequestException("File path is required.");
            }
            return root;
        }
        for (String segment : cleaned.split("/")) {
            if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) {
                throw new ForbiddenException("Directory traversal is not allowed.");
            }
            if (isHiddenOrSensitive(segment)) {
                throw new ForbiddenException("Access to hidden or sensitive files is not allowed.");
            }
        }
        Path resolved = root.resolve(cleaned).normalize();
        if (!resolved.startsWith(root)) {
            throw new ForbiddenException("Path escapes the allowed workspace.");
        }
        return resolved;
    }

    private boolean isInsideRealRoot(Path candidate) {
        try {
            Path realRoot = root.toRealPath();
            Path realCandidate = candidate.toRealPath();
            return realCandidate.startsWith(realRoot);
        } catch (IOException ex) {
            return false;
        }
    }

    private static boolean isHiddenOrSensitive(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.startsWith(".")
                || lower.equals("credentials")
                || lower.endsWith(".key")
                || lower.endsWith(".pem")
                || lower.endsWith(".p12")
                || lower.endsWith(".jks");
    }

    private static String requireSupportedExtension(Path file) {
        String ext = extensionOf(file.getFileName().toString());
        if (!SUPPORTED_EXTENSIONS.contains(ext)) {
            throw new BadRequestException("Unsupported file type. Allowed: txt, json, yaml, yml, xml.");
        }
        return ext;
    }

    private static String extensionOf(String filename) {
        int dot = filename.lastIndexOf('.');
        if (dot < 0 || dot == filename.length() - 1) {
            return "";
        }
        return filename.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static String normalizeFormat(String format) {
        if (format == null) {
            return "";
        }
        String trimmed = format.trim().toLowerCase(Locale.ROOT);
        if (trimmed.startsWith(".")) {
            trimmed = trimmed.substring(1);
        }
        if ("plaintext".equals(trimmed) || "text".equals(trimmed)) {
            return "txt";
        }
        return trimmed;
    }

    private static String languageFor(String ext) {
        return switch (ext) {
            case "json" -> "json";
            case "yaml", "yml" -> "yaml";
            case "xml" -> "xml";
            default -> "plaintext";
        };
    }

    private String toRelative(Path path) {
        Path rel = root.relativize(path.toAbsolutePath().normalize());
        String s = rel.toString().replace('\\', '/');
        return ".".equals(s) ? "" : s;
    }

    private static List<Breadcrumb> breadcrumbsFor(String relativePath) {
        List<Breadcrumb> crumbs = new ArrayList<>();
        crumbs.add(new Breadcrumb("Workspace", ""));
        if (relativePath == null || relativePath.isEmpty()) {
            return crumbs;
        }
        StringBuilder acc = new StringBuilder();
        for (String part : relativePath.split("/")) {
            if (part.isEmpty()) {
                continue;
            }
            if (!acc.isEmpty()) {
                acc.append('/');
            }
            acc.append(part);
            crumbs.add(new Breadcrumb(part, acc.toString()));
        }
        return crumbs;
    }

    private static String sha256(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    public record Breadcrumb(String name, String path) {}

    public record FileEntry(
            String name,
            String path,
            String type,
            String extension,
            boolean supported,
            long size,
            Instant lastModified) {}

    public record DirectoryListing(
            String path,
            List<Breadcrumb> breadcrumbs,
            List<FileEntry> entries) {}

    public record FileDocument(
            String name,
            String path,
            String extension,
            String language,
            String content,
            String encoding,
            long size,
            Instant lastModified,
            String version) {}

    public record ValidationResult(
            boolean valid,
            String message,
            Integer line,
            Integer column) {
        public static ValidationResult ok(String message) {
            return new ValidationResult(true, message, null, null);
        }

        public static ValidationResult fail(String message, Integer line, Integer column) {
            return new ValidationResult(false, message, line, column);
        }
    }
}
