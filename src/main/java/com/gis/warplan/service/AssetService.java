package com.gis.warplan.service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.gis.warplan.domain.ApplicationSlot;
import com.gis.warplan.domain.Asset;
import com.gis.warplan.domain.AssetKind;
import com.gis.warplan.domain.AssetManagement;
import com.gis.warplan.domain.Side;
import com.gis.warplan.repository.AppUserRepository;
import com.gis.warplan.repository.AssetRepository;
import com.gis.warplan.repository.MapLayerRepository;
import com.gis.warplan.repository.MoonPhaseRepository;
import com.gis.warplan.repository.NationalMilitaryAimRepository;
import com.gis.warplan.repository.NodeTypeRepository;
import com.gis.warplan.repository.PlayingOrbatRepository;
import com.gis.warplan.repository.StandardOrbatRepository;
import com.gis.warplan.repository.RmExecutiveDirectiveRepository;
import com.gis.warplan.repository.ScenarioRepository;
import com.gis.warplan.repository.SideRepository;
import com.gis.warplan.repository.VulnerabilityRepository;
import com.gis.warplan.web.BadRequestException;
import com.gis.warplan.web.ConflictException;
import com.gis.warplan.web.NotFoundException;
import com.gis.warplan.web.UnavailableException;

/**
 * One store for icons, pictures, documents, and the three application pictures.
 * Bytes live under the configurable base folder. A label is public.
 */
@Service
public class AssetService {

    public static final long DEFAULT_ICON_MAX = 512L * 1024L;
    public static final long DEFAULT_IMAGE_MAX = 10L * 1024L * 1024L;
    public static final long DEFAULT_DOCUMENT_MAX = 50L * 1024L * 1024L;
    public static final long CEILING = DEFAULT_DOCUMENT_MAX;

    private static final Logger log = LogManager.getLogger(AssetService.class);
    private static final Set<String> ICON_EXT = Set.of("svg", "png");
    private static final Set<String> IMAGE_EXT = Set.of("png", "jpg", "jpeg", "gif", "webp");
    private static final Set<String> DOCUMENT_EXT = Set.of("txt", "doc", "docx", "pdf");
    private static final Set<String> KNOWN_EXT;

    static {
        java.util.HashSet<String> known = new java.util.HashSet<>();
        known.addAll(ICON_EXT);
        known.addAll(IMAGE_EXT);
        known.addAll(DOCUMENT_EXT);
        KNOWN_EXT = Set.copyOf(known);
    }

    private final AssetRepository assets;
    private final AssetManagementService settings;
    private final NodeTypeRepository nodeTypes;
    private final SideRepository sides;
    private final ScenarioRepository scenarios;
    private final RmExecutiveDirectiveRepository directives;
    private final NationalMilitaryAimRepository aims;
    private final VulnerabilityRepository vulnerabilities;
    private final MoonPhaseRepository moonPhases;
    private final MapLayerRepository mapLayers;
    private final AppUserRepository users;
    private final AccessService access;
    private final JdbcTemplate jdbc;
    private final StandardOrbatRepository standardOrbats;
    private final PlayingOrbatRepository playingOrbats;

    public AssetService(AssetRepository assets, AssetManagementService settings, NodeTypeRepository nodeTypes,
            SideRepository sides, ScenarioRepository scenarios, RmExecutiveDirectiveRepository directives,
            NationalMilitaryAimRepository aims, VulnerabilityRepository vulnerabilities, MoonPhaseRepository moonPhases,
            MapLayerRepository mapLayers, AppUserRepository users, AccessService access, JdbcTemplate jdbc,
            StandardOrbatRepository standardOrbats, PlayingOrbatRepository playingOrbats) {
        this.jdbc = jdbc;
        this.standardOrbats = standardOrbats;
        this.playingOrbats = playingOrbats;
        this.assets = assets;
        this.settings = settings;
        this.nodeTypes = nodeTypes;
        this.sides = sides;
        this.scenarios = scenarios;
        this.directives = directives;
        this.aims = aims;
        this.vulnerabilities = vulnerabilities;
        this.moonPhases = moonPhases;
        this.mapLayers = mapLayers;
        this.users = users;
        this.access = access;
    }

    public record Destination(boolean shared, Long sideId) {
        public static Destination sharedArea() {
            return new Destination(true, null);
        }

        public static Destination side(Long sideId) {
            return new Destination(false, sideId);
        }
    }

    public record BulkResult(List<Asset> stored, List<BulkFailure> failed) {
    }

    public record BulkFailure(String name, String message) {
    }

    public record AssetContent(byte[] bytes, MediaType mediaType, String fileName, boolean inline) {
    }

    public record Limits(long iconMaxBytes, long imageMaxBytes, long documentMaxBytes) {
    }

    @Transactional(readOnly = true)
    public Limits limits() {
        AssetManagement row = settings.load();
        return new Limits(limit(row.getIconMaxBytes(), DEFAULT_ICON_MAX),
                limit(row.getImageMaxBytes(), DEFAULT_IMAGE_MAX),
                limit(row.getDocumentMaxBytes(), DEFAULT_DOCUMENT_MAX));
    }

    @Transactional(readOnly = true)
    public List<Asset> list(AssetKind kind) {
        return list(kind, null, null, null);
    }

    @Transactional
    public List<Asset> list(AssetKind kind, Long sideId, Boolean shared, String query) {
        if (kind == null || kind == AssetKind.APPLICATION) {
            throw new BadRequestException("Choose symbols, images, files, or others.");
        }
        Set<String> sideFolders = sideFolders();
        return assets.findByKindOrderByOriginalNameAsc(kind).stream()
                .filter(asset -> AssetLayout.isManagedKey(asset.getStorageKey(), sideFolders))
                .filter(asset -> matchesDestination(asset.getStorageKey(), sideId, shared, sideFolders))
                .filter(asset -> AssetLayout.matchesQuery(query, asset.displayName(), asset.getOriginalName(),
                        asset.getStorageKey(), asset.getLabel()))
                .toList();
    }

    @Transactional
    public Asset storeUpload(AssetKind kind, String originalName, byte[] content, String label) {
        return storeUpload(kind, originalName, content, label, Destination.sharedArea());
    }

    @Transactional
    public Asset storeUpload(AssetKind kind, String originalName, byte[] content, String label, Destination destination) {
        if (kind == null || kind == AssetKind.APPLICATION) {
            throw new BadRequestException("Choose symbols, images, files, or others.");
        }
        Destination dest = resolveDestination(destination, true);
        Prepared prepared = prepare(kind, originalName, content, kind == AssetKind.ICON);
        Asset saved = writeNew(kind, null, prepared, label, dest);
        log.info("asset.stored id={} kind={} bytes={}", saved.getId(), kind, saved.getSizeBytes());
        return saved;
    }

    @Transactional
    public BulkResult storeUploads(AssetKind kind, List<NamedBytes> files, String label, Destination destination) {
        Destination dest = resolveDestination(destination, true);
        List<Asset> stored = new ArrayList<>();
        List<BulkFailure> failed = new ArrayList<>();
        if (files == null || files.isEmpty()) {
            throw new BadRequestException("Choose a file to upload.");
        }
        for (NamedBytes file : files) {
            String name = file == null ? "" : file.name();
            try {
                stored.add(storeUpload(kind, name, file == null ? null : file.bytes(), label, dest));
            } catch (RuntimeException exception) {
                failed.add(new BulkFailure(name == null || name.isBlank() ? "file" : name,
                        exception.getMessage() == null ? "The file could not be stored." : exception.getMessage()));
            }
        }
        return new BulkResult(stored, failed);
    }

    public record NamedBytes(String name, byte[] bytes) {
    }

    /** Stores an exercise attachment in the given folder without forcing the caller's side. */
    @Transactional
    public Asset storeOwned(AssetKind kind, String originalName, byte[] content, Destination destination) {
        if (kind == null || kind == AssetKind.APPLICATION) {
            throw new BadRequestException("Choose images or files.");
        }
        Destination dest = resolveDestination(destination, false);
        Prepared prepared = prepare(kind, originalName, content, false);
        Asset saved = writeNew(kind, null, prepared, null, dest);
        log.info("asset.owned_stored id={} kind={} bytes={}", saved.getId(), kind, saved.getSizeBytes());
        return saved;
    }

    /** A drawing is always a new SVG icon. The original file is never overwritten. */
    @Transactional
    public Asset storeDrawing(String name, String svg, String label) {
        return storeDrawing(name, svg, label, Destination.sharedArea());
    }

    @Transactional
    public Asset storeDrawing(String name, String svg, String label, Destination destination) {
        String fileName = name == null ? "" : name.trim();
        if (!fileName.toLowerCase(Locale.ROOT).endsWith(".svg")) {
            fileName = fileName + ".svg";
        }
        Destination dest = resolveDestination(destination, true);
        Prepared prepared = prepare(AssetKind.ICON, fileName, svg == null ? null : svg.getBytes(java.nio.charset.StandardCharsets.UTF_8), true);
        Asset saved = writeNew(AssetKind.ICON, null, prepared, label, dest);
        log.info("asset.drawn id={} bytes={}", saved.getId(), saved.getSizeBytes());
        return saved;
    }

    @Transactional
    public Asset replaceApplication(ApplicationSlot slot, String originalName, byte[] content) {
        if (slot == null) {
            throw new BadRequestException("Choose a logo, favicon, or login picture.");
        }
        AssetKind check = slot == ApplicationSlot.LOGIN_BACKGROUND ? AssetKind.IMAGE : AssetKind.ICON;
        Set<String> allowed = slot == ApplicationSlot.LOGIN_BACKGROUND
                ? Set.of("svg", "png", "jpg", "jpeg", "webp")
                : Set.of("svg", "png");
        Prepared prepared = prepareAllowed(check, allowed, originalName, content, slot != ApplicationSlot.LOGIN_BACKGROUND);
        Asset existing = assets.findByKindAndSlot(AssetKind.APPLICATION, slot).orElse(null);
        if (existing == null) {
            Asset created = writeNew(AssetKind.APPLICATION, slot, prepared, null, Destination.sharedArea());
            log.info("asset.application_stored slot={} id={}", slot, created.getId());
            return created;
        }
        String key = unusedStorageKey(AssetKind.APPLICATION, existing.getId(), prepared.originalName(), prepared.extension(), Destination.sharedArea(), existing.getId());
        Path file = resolveKey(key);
        try {
            Files.createDirectories(file.getParent());
            Files.write(file, prepared.bytes(), StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
            if (!key.equalsIgnoreCase(existing.getStorageKey())) {
                Files.deleteIfExists(resolveKey(existing.getStorageKey()));
            }
        } catch (IOException exception) {
            log.error("asset.write_failed slot={} reason={}", slot, exception.getMessage());
            throw new UnavailableException("The asset folder could not be written.");
        }
        existing.setOriginalName(prepared.originalName());
        existing.setMediaType(prepared.mediaType().toString());
        existing.setSizeBytes(prepared.bytes().length);
        existing.setStorageKey(key);
        Asset saved = assets.save(existing);
        log.info("asset.application_replaced slot={} id={} bytes={}", slot, saved.getId(), saved.getSizeBytes());
        return saved;
    }

    @Transactional(readOnly = true)
    public AssetContent readByKey(String storageKey) {
        String key = requireKey(storageKey);
        Asset asset = assets.findByStorageKey(key).orElse(null);
        if (asset != null) {
            return readFile(asset);
        }
        Asset renamed = findRenamedNumericAsset(key);
        if (renamed != null) {
            return readFile(renamed);
        }
        return readLoose(key);
    }

    @Transactional(readOnly = true)
    public AssetContent read(Long id) {
        Asset asset = assets.findById(id).orElse(null);
        if (asset == null) {
            log.warn("asset.missing id={}", id);
            throw new NotFoundException("The file was not found.");
        }
        return readFile(asset);
    }

    /** Public picture for the sign-in screen and the top bar. Null when the slot has not been stored. */
    @Transactional(readOnly = true)
    public AssetContent readApplication(ApplicationSlot slot) {
        if (slot == null) {
            return null;
        }
        Asset asset = assets.findByKindAndSlot(AssetKind.APPLICATION, slot).orElse(null);
        if (asset == null) {
            return null;
        }
        Path file = resolveKey(asset.getStorageKey());
        if (!Files.isRegularFile(file)) {
            log.warn("asset.application_file_missing slot={} key={}", slot, asset.getStorageKey());
            return null;
        }
        try {
            return new AssetContent(Files.readAllBytes(file), MediaType.parseMediaType(asset.getMediaType()),
                    asset.displayName(), true);
        } catch (IOException exception) {
            log.warn("asset.application_read_failed slot={} reason={}", slot, exception.getMessage());
            return null;
        }
    }

    public String applicationUrl(ApplicationSlot slot) {
        AssetContent content = readApplication(slot);
        if (content == null) {
            return null;
        }
        return "/api/v1/assets/application/" + slot.key() + "/content";
    }

    /** Sets a public label only when the file is already registered and has no label yet. */
    @Transactional
    public void labelIfBlank(String storageKey, String label) {
        String key = requireKey(storageKey);
        Asset asset = assets.findByStorageKey(key).orElse(null);
        if (asset == null || (asset.getLabel() != null && !asset.getLabel().isBlank())) {
            return;
        }
        asset.setLabel(requireLabel(label));
        assets.save(asset);
    }

    @Transactional
    public Asset setLabelByKey(String storageKey, String label) {
        String key = requireKey(storageKey);
        Asset asset = assets.findByStorageKey(key).orElse(null);
        if (asset == null) {
            log.warn("asset.missing key={}", key);
            throw new NotFoundException("The file was not found.");
        }
        return setLabel(asset.getId(), label);
    }

    @Transactional
    public Asset setLabel(Long id, String label) {
        String value = requireLabel(label);
        Asset asset = require(id);
        asset.setLabel(value);
        Asset saved = assets.save(asset);
        log.info("asset.label_set id={}", id);
        return saved;
    }

    @Transactional
    public Asset clearLabelByKey(String storageKey) {
        String key = requireKey(storageKey);
        Asset asset = assets.findByStorageKey(key).orElse(null);
        if (asset == null) {
            log.warn("asset.missing key={}", key);
            throw new NotFoundException("The file was not found.");
        }
        return clearLabel(asset.getId());
    }

    @Transactional
    public Asset clearLabel(Long id) {
        Asset asset = require(id);
        asset.setLabel(null);
        Asset saved = assets.save(asset);
        log.info("asset.label_cleared id={}", id);
        return saved;
    }

    @Transactional
    public void delete(Long id) {
        Asset asset = require(id);
        if (asset.getKind() != AssetKind.APPLICATION) {
            String key = asset.getStorageKey();
            if (nodeTypes.existsByIconPath(key) || sides.existsByIcon(key) || vulnerabilities.existsByIconPath(key)
                    || moonPhases.existsByIcon(key) || mapLayers.existsByFootprintIcon(key)
                    || users.existsByIconPath(key)) {
                log.warn("asset.delete_rejected id={} reason=in_use", id);
                throw new ConflictException("This file is still used as a symbol.");
            }
            if (scenarios.existsByAttachmentAssetId(id)
                    || directives.existsByAttachmentAssetId(id)
                    || aims.existsByAttachmentAssetId(id)) {
                log.warn("asset.delete_rejected id={} reason=attachment", id);
                throw new ConflictException("This file is still attached to a scenario, directive, or aim.");
            }
        }
        deleteFile(asset);
        assets.delete(asset);
        log.info("asset.deleted id={} kind={}", id, asset.getKind());
    }

    /** Removes a scenario's file. Missing rows are ignored so a delete can finish. */
    @Transactional
    public void deleteQuietly(Long id) {
        if (id == null) {
            return;
        }
        Asset asset = assets.findById(id).orElse(null);
        if (asset == null) {
            return;
        }
        deleteFile(asset);
        assets.delete(asset);
        log.info("asset.deleted id={} kind={} quiet=true", id, asset.getKind());
    }

    /** Creates Shared and country-side folders, then registers files that sit in the new layout. */
    @Transactional
    public void ensureLayout() {
        Path root = root();
        createFolder(root.resolve(AssetLayout.SHARED));
        for (String folder : AssetLayout.SHARED_FOLDERS) {
            createFolder(root.resolve(AssetLayout.SHARED).resolve(folder));
        }
        for (Side side : sides.findByKind("side")) {
            ensureSideFolders(side);
        }
    }

    @Transactional
    public void ensureSideFolders(Side side) {
        if (side == null || side.getId() == null || !"side".equals(side.getKind())) {
            return;
        }
        String folder = side.getAssetFolder();
        if (folder == null || folder.isBlank()) {
            folder = uniqueFolder(side);
            side.setAssetFolder(folder);
            sides.save(side);
        }
        Path root = root();
        Path sideRoot = root.resolve(folder);
        createFolder(sideRoot);
        for (String child : AssetLayout.SIDE_FOLDERS) {
            createFolder(sideRoot.resolve(child));
        }
    }

    /** Registers files already sitting in Shared or a country-side folder. Old root files stay hidden. */
    @Transactional
    public void importLooseIcons(Map<String, String> publicLabels) {
        scanCatalog(publicLabels);
    }

    @Transactional
    public void scanCatalog(Map<String, String> publicLabels) {
        ensureLayout();
        Path root = root();
        scanFolder(root, root.resolve(AssetLayout.SHARED), publicLabels);
        for (Side side : sides.findByKind("side")) {
            if (side.getAssetFolder() == null || side.getAssetFolder().isBlank()) {
                continue;
            }
            scanFolder(root, root.resolve(side.getAssetFolder()), publicLabels);
        }
    }

    @Transactional
    public Asset ensureSeedSlot(ApplicationSlot slot, String classpath, String fileName) {
        if (assets.findByKindAndSlot(AssetKind.APPLICATION, slot).isPresent()) {
            return assets.findByKindAndSlot(AssetKind.APPLICATION, slot).orElseThrow();
        }
        try (InputStream in = AssetService.class.getResourceAsStream(classpath)) {
            if (in == null) {
                log.warn("asset.seed_missing slot={} resource={}", slot, classpath);
                return null;
            }
            byte[] bytes = in.readAllBytes();
            if (bytes.length == 0) {
                return null;
            }
            return replaceApplication(slot, fileName, bytes);
        } catch (IOException exception) {
            log.warn("asset.seed_failed slot={} reason={}", slot, exception.getMessage());
            return null;
        } catch (RuntimeException exception) {
            log.warn("asset.seed_failed slot={} reason={}", slot, exception.getMessage());
            return null;
        }
    }

    private void scanFolder(Path root, Path folder, Map<String, String> publicLabels) {
        if (!Files.isDirectory(folder)) {
            return;
        }
        try (var stream = Files.walk(folder)) {
            stream.filter(Files::isRegularFile).forEach(file -> registerManaged(root, file, publicLabels));
        } catch (IOException exception) {
            log.warn("asset.scan_skipped path={} reason={}", folder, exception.getMessage());
        }
    }

    private void registerManaged(Path root, Path file, Map<String, String> publicLabels) {
        try {
            String relative = root.relativize(file).toString().replace('\\', '/');
            if (relative.isBlank() || assets.existsByStorageKey(relative)) {
                return;
            }
            if (!AssetLayout.isManagedKey(relative, sideFolders())) {
                return;
            }
            String[] parts = relative.split("/");
            AssetKind kind = AssetLayout.kindForFolder(parts[1]);
            if (kind == null || kind == AssetKind.APPLICATION) {
                return;
            }
            String extension = extensionOf(file.getFileName().toString());
            if (kind != AssetKind.OTHER && !allowed(kind).contains(extension)) {
                log.warn("asset.scan_skipped key={} reason=type", relative);
                return;
            }
            long size;
            try {
                size = Files.size(file);
            } catch (IOException exception) {
                log.warn("asset.scan_skipped key={} reason=unreadable", relative);
                return;
            }
            if (size <= 0) {
                return;
            }
            long max = maxFor(kind);
            if (size > max) {
                log.warn("asset.scan_skipped key={} reason=size", relative);
                return;
            }
            Asset asset = new Asset();
            asset.setKind(kind);
            asset.setStorageKey(relative);
            asset.setOriginalName(file.getFileName().toString());
            asset.setMediaType(mediaType(extension).toString());
            asset.setSizeBytes(size);
            String label = publicLabels == null ? null : publicLabels.get(relative);
            if (label == null && publicLabels != null) {
                label = publicLabels.get(file.getFileName().toString());
            }
            if (label != null && !label.isBlank() && !label.equals(asset.getOriginalName())) {
                asset.setLabel(trimLabel(label));
            }
            assets.save(asset);
            log.info("asset.imported key={}", relative);
        } catch (RuntimeException exception) {
            log.warn("asset.scan_skipped file={} reason={}", file, exception.getMessage());
        }
    }

    private Asset writeNew(AssetKind kind, ApplicationSlot slot, Prepared prepared, String label, Destination destination) {
        Asset asset = new Asset();
        asset.setKind(kind == AssetKind.APPLICATION ? AssetKind.APPLICATION : kind);
        asset.setSlot(slot);
        asset.setStorageKey("pending");
        asset.setOriginalName(prepared.originalName());
        asset.setMediaType(prepared.mediaType().toString());
        asset.setSizeBytes(prepared.bytes().length);
        asset.setCreatedBy(access.currentPrincipal().map(principal -> principal.userId()).orElse(null));
        if (label != null && !label.isBlank()) {
            asset.setLabel(requireLabel(label));
        }
        Asset saved = assets.saveAndFlush(asset);
        String key = unusedStorageKey(saved.getKind(), saved.getId(), prepared.originalName(), prepared.extension(), destination, null);
        Path target = resolveKey(key);
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, prepared.bytes(), StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
        } catch (IOException exception) {
            assets.delete(saved);
            log.error("asset.write_failed key={} reason={}", key, exception.getMessage());
            throw new UnavailableException("The asset folder could not be written.");
        }
        saved.setStorageKey(key);
        return assets.save(saved);
    }

    private Prepared prepare(AssetKind kind, String originalName, byte[] content, boolean svgSanitize) {
        Set<String> allowed = allowed(kind);
        return prepareAllowed(kind, allowed, originalName, content, svgSanitize);
    }

    private static Set<String> allowed(AssetKind kind) {
        return switch (kind) {
            case ICON -> ICON_EXT;
            case IMAGE -> IMAGE_EXT;
            case DOCUMENT -> DOCUMENT_EXT;
            case OTHER, APPLICATION -> Set.of();
        };
    }

    private Prepared prepareAllowed(AssetKind limitKind, Set<String> allowed, String originalName, byte[] content,
            boolean svgSanitize) {
        if (content == null || content.length == 0) {
            log.warn("asset.rejected reason=empty");
            throw new BadRequestException("The file is empty.");
        }
        String safeName = sanitizeFileName(originalName);
        String extension = extensionOf(safeName);
        if (limitKind != AssetKind.OTHER && !allowed.contains(extension)) {
            log.warn("asset.rejected reason=type extension={}", extension);
            throw new BadRequestException("That file type is not allowed here.");
        }
        if (limitKind == AssetKind.OTHER && KNOWN_EXT.contains(extension)) {
            throw new BadRequestException("That file belongs in Symbols, Images, or Files.");
        }
        long max = maxFor(limitKind);
        if (content.length > max) {
            log.warn("asset.rejected reason=size bytes={} max={}", content.length, max);
            throw new BadRequestException("The file is larger than " + humanSize(max) + ".");
        }
        byte[] bytes = content;
        if (svgSanitize && "svg".equals(extension)) {
            String cleaned = SvgIconSanitizer.sanitize(new String(content, java.nio.charset.StandardCharsets.UTF_8));
            bytes = cleaned.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            if (bytes.length > max) {
                throw new BadRequestException("The file is larger than " + humanSize(max) + ".");
            }
        }
        return new Prepared(safeName, extension, mediaType(extension), bytes);
    }

    private long maxFor(AssetKind kind) {
        Limits current = limits();
        return switch (kind) {
            case ICON, APPLICATION -> current.iconMaxBytes();
            case IMAGE -> current.imageMaxBytes();
            case DOCUMENT, OTHER -> current.documentMaxBytes();
        };
    }

    private AssetContent readFile(Asset asset) {
        Path file = resolveKey(asset.getStorageKey());
        if (!Files.isRegularFile(file)) {
            log.warn("asset.file_missing id={} key={}", asset.getId(), asset.getStorageKey());
            throw new NotFoundException("The file was not found.");
        }
        try {
            String extension = extensionOf(asset.getOriginalName());
            boolean inline = asset.getKind() != AssetKind.OTHER
                    && Set.of("svg", "png", "jpg", "jpeg", "gif", "webp", "txt", "pdf").contains(extension);
            return new AssetContent(Files.readAllBytes(file), MediaType.parseMediaType(asset.getMediaType()),
                    asset.displayName(), inline);
        } catch (IOException exception) {
            log.error("asset.read_failed id={} reason={}", asset.getId(), exception.getMessage());
            throw new UnavailableException("The file could not be read.");
        }
    }

    /** Leftover files from the old layout stay readable by stored path even when they are hidden from the catalog. */
    private AssetContent readLoose(String key) {
        Path file = resolveKey(key);
        if (!Files.isRegularFile(file)) {
            log.warn("asset.missing key={}", key);
            throw new NotFoundException("The file was not found.");
        }
        try {
            String name = file.getFileName().toString();
            String extension = extensionOf(name);
            boolean inline = Set.of("svg", "png", "jpg", "jpeg", "gif", "webp", "txt", "pdf").contains(extension);
            return new AssetContent(Files.readAllBytes(file), mediaType(extension), name, inline);
        } catch (IOException exception) {
            log.error("asset.read_failed key={} reason={}", key, exception.getMessage());
            throw new UnavailableException("The file could not be read.");
        }
    }

    private void deleteFile(Asset asset) {
        try {
            Files.deleteIfExists(resolveKey(asset.getStorageKey()));
        } catch (IOException exception) {
            log.warn("asset.file_delete_failed id={} reason={}", asset.getId(), exception.getMessage());
        }
    }

    private Asset require(Long id) {
        if (id == null) {
            throw new BadRequestException("The file is required.");
        }
        return assets.findById(id).orElseThrow(() -> {
            log.warn("asset.missing id={}", id);
            return new NotFoundException("The file was not found.");
        });
    }

    private Path root() {
        Path path = Paths.get(settings.path()).toAbsolutePath().normalize();
        try {
            Files.createDirectories(path);
        } catch (IOException exception) {
            log.error("asset.root_unavailable path={} reason={}", path, exception.getMessage());
            throw new UnavailableException("The asset folder is not available.");
        }
        return path;
    }

    private Path resolveKey(String storageKey) {
        String key = requireKey(storageKey);
        Path root = root();
        Path resolved = root;
        for (String segment : key.split("/")) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                log.warn("asset.rejected reason=path key={}", key);
                throw new BadRequestException("The file path is not valid.");
            }
            resolved = resolved.resolve(segment);
        }
        resolved = resolved.normalize();
        if (!resolved.startsWith(root)) {
            log.warn("asset.rejected reason=escape key={}", key);
            throw new BadRequestException("The file path is not valid.");
        }
        return resolved;
    }

    private static String requireKey(String storageKey) {
        String key = storageKey == null ? "" : storageKey.trim().replace('\\', '/');
        if (key.isEmpty() || key.indexOf('\0') >= 0 || key.startsWith("/") || key.contains(":") || key.contains("..")) {
            log.warn("asset.rejected reason=path");
            throw new BadRequestException("The file path is not valid.");
        }
        return key;
    }

    /**
     * Stores the file under its original name. If that name is already used by another file
     * in the same folder, a numeric suffix is added before the extension: name-2.ext.
     */
    private String unusedStorageKey(AssetKind kind, Long id, String originalName, String extension,
            Destination destination, Long reusableId) {
        String folder = storageFolder(kind, destination);
        String fileName = diskFileName(originalName, extension);
        String key = folder + "/" + fileName;
        if (keyAvailable(key, reusableId)) {
            return key;
        }
        int dot = fileName.lastIndexOf('.');
        String base = dot > 0 ? fileName.substring(0, dot) : fileName;
        String suffix = dot > 0 ? fileName.substring(dot) : "";
        for (int n = 2; n <= 1000; n++) {
            String candidate = folder + "/" + base + "-" + n + suffix;
            if (keyAvailable(candidate, reusableId)) {
                return candidate;
            }
        }
        throw new UnavailableException("The asset folder could not be written.");
    }

    private boolean keyAvailable(String key, Long reusableId) {
        Asset owner = assets.findByStorageKey(key).orElse(null);
        if (owner != null) {
            return reusableId != null && reusableId.equals(owner.getId());
        }
        Path path = resolveKey(key);
        if (!Files.exists(path)) {
            Path parent = path.getParent();
            if (parent != null && Files.isDirectory(parent)) {
                String wanted = path.getFileName().toString();
                try (var entries = Files.list(parent)) {
                    boolean sameName = entries.anyMatch(entry -> entry.getFileName().toString().equalsIgnoreCase(wanted));
                    if (sameName) {
                        return false;
                    }
                } catch (IOException exception) {
                    return false;
                }
            }
            return key.length() <= 300;
        }
        return reusableId != null && Files.isRegularFile(path)
                && assets.findById(reusableId).map(asset -> key.equals(asset.getStorageKey())).orElse(false);
    }

    private static String diskFileName(String originalName, String extension) {
        String name = originalName == null ? "" : originalName.trim();
        if (name.isBlank()) {
            String suffix = extension == null || extension.isBlank() ? "bin" : extension;
            name = "file." + suffix;
        }
        name = name.replaceAll("[<>:\"/\\\\|?*\\u0000-\\u001F]", "_");
        name = name.replaceAll("[. ]+$", "");
        if (name.isBlank()) {
            name = "file";
        }
        String stem = name;
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            stem = name.substring(0, dot);
        }
        if (stem.matches("(?i)CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9]")) {
            name = "_" + name;
        }
        return name;
    }

    private String storageFolder(AssetKind kind, Destination destination) {
        if (kind == AssetKind.APPLICATION) {
            return AssetLayout.SHARED + "/" + AssetLayout.APPLICATION;
        }
        Destination dest = destination == null ? Destination.sharedArea() : destination;
        return dest.shared()
                ? AssetLayout.SHARED + "/" + AssetLayout.kindFolder(kind)
                : folderOf(dest.sideId()) + "/" + AssetLayout.kindFolder(kind);
    }

    /**
     * Renames files that were stored under their numeric id so each file on disk keeps the name it was uploaded with.
     * References that still point at the old numeric path are updated to the new path.
     */
    @Transactional
    public void retainOriginalFileNames() {
        Map<String, String> renamed = new LinkedHashMap<>();
        for (Asset asset : assets.findAll()) {
            String oldKey = asset.getStorageKey();
            if (oldKey == null || asset.getId() == null || asset.getOriginalName() == null || asset.getOriginalName().isBlank()) {
                continue;
            }
            int slash = oldKey.lastIndexOf('/');
            if (slash < 0) {
                continue;
            }
            String fileName = oldKey.substring(slash + 1);
            String id = String.valueOf(asset.getId());
            if (!fileName.matches(java.util.regex.Pattern.quote(id) + "(-\\d+)?(\\.[^.]+)?")) {
                continue;
            }
            String wanted = diskFileName(asset.getOriginalName(), extensionOf(asset.getOriginalName()));
            if (fileName.equalsIgnoreCase(wanted)) {
                continue;
            }
            String folder = oldKey.substring(0, slash);
            String newKey = folder + "/" + wanted;
            int dot = wanted.lastIndexOf('.');
            String base = dot > 0 ? wanted.substring(0, dot) : wanted;
            String suffix = dot > 0 ? wanted.substring(dot) : "";
            int n = 2;
            while (!keyAvailable(newKey, asset.getId())) {
                newKey = folder + "/" + base + "-" + n + suffix;
                n++;
                if (n > 1000) {
                    break;
                }
            }
            if (n > 1000 || newKey.equals(oldKey) || newKey.length() > 300) {
                continue;
            }
            try {
                Path source = resolveKey(oldKey);
                Path target = resolveKey(newKey);
                if (Files.isRegularFile(source)) {
                    Files.createDirectories(target.getParent());
                    Files.move(source, target);
                } else if (!Files.isRegularFile(target)) {
                    log.warn("asset.rename_skipped key={} reason=missing", oldKey);
                    continue;
                }
            } catch (IOException exception) {
                log.warn("asset.rename_failed key={} reason={}", oldKey, exception.getMessage());
                continue;
            }
            asset.setStorageKey(newKey);
            assets.save(asset);
            renamed.put(oldKey, newKey);
            log.info("asset.renamed from={} to={}", oldKey, newKey);
        }
        if (!renamed.isEmpty()) {
            updatePathReferences(renamed);
        }
    }

    private void updatePathReferences(Map<String, String> renamed) {
        String[][] columns = {
                {"node_type", "icon_path"},
                {"app_user", "icon_path"},
                {"vulnerability", "icon_path"},
                {"side", "icon"},
                {"moon_phase", "icon"},
                {"map_layer", "footprint_icon"},
        };
        renamed.forEach((oldKey, newKey) -> {
            for (String[] column : columns) {
                try {
                    jdbc.update("UPDATE " + column[0] + " SET " + column[1] + " = ? WHERE " + column[1] + " = ?", newKey, oldKey);
                } catch (RuntimeException exception) {
                    log.warn("asset.reference_update_failed table={} reason={}", column[0], exception.getMessage());
                }
            }
        });
        try {
            standardOrbats.findAll().forEach(row -> {
                boolean changed = replaceJsonPaths(row.getOrbatJson(), renamed);
                changed = replaceJsonPaths(row.getMetadata(), renamed) || changed;
                if (changed) {
                    standardOrbats.save(row);
                }
            });
            playingOrbats.findAll().forEach(row -> {
                boolean changed = replaceJsonPaths(row.getOrbatJson(), renamed);
                changed = replaceJsonPaths(row.getMetadata(), renamed) || changed;
                if (changed) {
                    playingOrbats.save(row);
                }
            });
        } catch (RuntimeException exception) {
            log.warn("asset.reference_update_failed table=orbat reason={}", exception.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private static boolean replaceJsonPaths(Object value, Map<String, String> renamed) {
        boolean changed = false;
        if (value instanceof Map<?, ?> map) {
            Map<Object, Object> writable = (Map<Object, Object>) map;
            for (Map.Entry<Object, Object> entry : writable.entrySet()) {
                Object current = entry.getValue();
                if (current instanceof String text && renamed.containsKey(text)) {
                    entry.setValue(renamed.get(text));
                    changed = true;
                } else {
                    changed = replaceJsonPaths(current, renamed) || changed;
                }
            }
        } else if (value instanceof List<?> list) {
            List<Object> writable = (List<Object>) list;
            for (int i = 0; i < writable.size(); i++) {
                Object current = writable.get(i);
                if (current instanceof String text && renamed.containsKey(text)) {
                    writable.set(i, renamed.get(text));
                    changed = true;
                } else {
                    changed = replaceJsonPaths(current, renamed) || changed;
                }
            }
        }
        return changed;
    }

    /** Old stored paths used the asset id as the file name. Keep those references readable after renaming. */
    private Asset findRenamedNumericAsset(String key) {
        int slash = key.lastIndexOf('/');
        String fileName = slash < 0 ? key : key.substring(slash + 1);
        String folder = slash < 0 ? "" : key.substring(0, slash + 1);
        java.util.regex.Matcher match = java.util.regex.Pattern.compile("^(\\d+)(?:-\\d+)?\\.[^.]+$").matcher(fileName);
        if (!match.matches() || Files.exists(resolveKey(key))) {
            return null;
        }
        long id;
        try {
            id = Long.parseLong(match.group(1));
        } catch (NumberFormatException exception) {
            return null;
        }
        Asset asset = assets.findById(id).orElse(null);
        if (asset == null || asset.getStorageKey() == null || !asset.getStorageKey().startsWith(folder)) {
            return null;
        }
        return asset;
    }

    private Destination resolveDestination(Destination destination, boolean bindToCaller) {
        Destination requested = destination == null ? Destination.sharedArea() : destination;
        Long bound = bindToCaller ? boundSideId() : null;
        if (bound != null) {
            Side side = requireCountrySide(bound);
            ensureSideFolders(side);
            return Destination.side(side.getId());
        }
        if (requested.shared() || requested.sideId() == null) {
            if (!requested.shared() && requested.sideId() == null) {
                throw new BadRequestException("Choose Shared or a side.");
            }
            ensureLayout();
            return Destination.sharedArea();
        }
        Side side = requireCountrySide(requested.sideId());
        ensureSideFolders(side);
        return Destination.side(side.getId());
    }

    private Long boundSideId() {
        if (access.currentPrincipal().isEmpty() || access.isAdministrator()) {
            return null;
        }
        try {
            return access.orbatSideId();
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private Side requireCountrySide(Long sideId) {
        if (sideId == null) {
            throw new BadRequestException("Choose a side.");
        }
        Side side = sides.findById(sideId).orElseThrow(() -> new NotFoundException("Side not found."));
        if (!"side".equals(side.getKind())) {
            throw new BadRequestException("Alliance sides do not have asset folders.");
        }
        return side;
    }

    private String folderOf(Long sideId) {
        Side side = requireCountrySide(sideId);
        if (side.getAssetFolder() == null || side.getAssetFolder().isBlank()) {
            ensureSideFolders(side);
            side = sides.findById(sideId).orElse(side);
        }
        return side.getAssetFolder();
    }

    private Set<String> sideFolders() {
        Set<String> folders = new java.util.LinkedHashSet<>();
        for (Side side : sides.findByKind("side")) {
            if (side.getAssetFolder() != null && !side.getAssetFolder().isBlank()) {
                folders.add(side.getAssetFolder());
            }
        }
        return folders;
    }

    private boolean matchesDestination(String storageKey, Long sideId, Boolean shared, Set<String> sideFolders) {
        if (storageKey == null) {
            return false;
        }
        if (Boolean.TRUE.equals(shared)) {
            return storageKey.startsWith(AssetLayout.SHARED + "/");
        }
        if (sideId != null) {
            Side side = sides.findById(sideId).orElse(null);
            return side != null && side.getAssetFolder() != null && storageKey.startsWith(side.getAssetFolder() + "/");
        }
        return AssetLayout.isManagedKey(storageKey, sideFolders);
    }

    private String uniqueFolder(Side side) {
        String base = AssetLayout.sanitizeFolderName(side.getName());
        String candidate = base;
        int n = 2;
        while (AssetLayout.SHARED.equalsIgnoreCase(candidate) || folderTaken(candidate, side.getId())) {
            candidate = base + "-" + (side.getId() == null ? n : side.getId());
            if (folderTaken(candidate, side.getId())) {
                candidate = base + "-" + side.getId() + "-" + n;
            }
            n++;
            if (n > 50) {
                candidate = "side-" + side.getId();
                break;
            }
        }
        return candidate;
    }

    private boolean folderTaken(String folder, Long sideId) {
        for (Side other : sides.findByKind("side")) {
            if (sideId != null && sideId.equals(other.getId())) {
                continue;
            }
            if (folder.equalsIgnoreCase(other.getAssetFolder())) {
                return true;
            }
        }
        return false;
    }

    private static void createFolder(Path path) {
        try {
            Files.createDirectories(path);
        } catch (IOException exception) {
            throw new UnavailableException("The asset folder could not be created.");
        }
    }

    private static String requireLabel(String label) {
        String value = trimLabel(label);
        if (value.isEmpty()) {
            throw new BadRequestException("A label is required.");
        }
        return value;
    }

    private static String trimLabel(String label) {
        String value = label == null ? "" : label.trim();
        if (value.length() > 120) {
            throw new BadRequestException("The label is too long.");
        }
        return value;
    }

    private static String sanitizeFileName(String original) {
        if (original == null || original.isBlank()) {
            throw new BadRequestException("The file name is missing.");
        }
        if (original.contains("..") || original.indexOf('/') >= 0 || original.indexOf('\\') >= 0) {
            throw new BadRequestException("The file name is not valid.");
        }
        String name = Paths.get(original).getFileName().toString().trim();
        name = name.replaceAll("[\\\\/]+", "");
        name = name.replaceAll("[^A-Za-z0-9._ -]", "_");
        if (name.isBlank() || name.equals(".") || name.equals("..")) {
            throw new BadRequestException("The file name is not valid.");
        }
        if (name.length() > 180) {
            String extension = extensionOf(name);
            name = name.substring(0, 160) + (extension.isEmpty() ? "" : "." + extension);
        }
        return name;
    }

    static String extensionOf(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return "";
        }
        return name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    public static AssetKind kindForScenario(String fileName) {
        String extension = extensionOf(fileName == null ? "" : fileName);
        if (IMAGE_EXT.contains(extension)) {
            return AssetKind.IMAGE;
        }
        if (DOCUMENT_EXT.contains(extension)) {
            return AssetKind.DOCUMENT;
        }
        return null;
    }

    private static MediaType mediaType(String extension) {
        return switch (extension) {
            case "svg" -> MediaType.valueOf("image/svg+xml");
            case "png" -> MediaType.IMAGE_PNG;
            case "jpg", "jpeg" -> MediaType.IMAGE_JPEG;
            case "gif" -> MediaType.IMAGE_GIF;
            case "webp" -> MediaType.valueOf("image/webp");
            case "txt" -> MediaType.TEXT_PLAIN;
            case "pdf" -> MediaType.APPLICATION_PDF;
            case "doc" -> MediaType.valueOf("application/msword");
            case "docx" -> MediaType.valueOf("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
            default -> MediaType.APPLICATION_OCTET_STREAM;
        };
    }

    private static long limit(Long stored, long fallback) {
        if (stored == null || stored < 1) {
            return fallback;
        }
        return Math.min(stored, CEILING);
    }

    public static String humanSize(long bytes) {
        if (bytes % (1024L * 1024L) == 0) {
            return (bytes / (1024L * 1024L)) + " MB";
        }
        if (bytes % 1024L == 0) {
            return (bytes / 1024L) + " KB";
        }
        return bytes + " bytes";
    }

    /** Flattens the old per-user label map. The lowest user id wins when several people named one file. */
    public static Map<String, String> flattenLabels(Map<String, Object> raw) {
        Map<String, String> flat = new LinkedHashMap<>();
        if (raw == null || raw.isEmpty()) {
            return flat;
        }
        boolean nested = raw.values().stream().anyMatch(value -> value instanceof Map<?, ?>);
        if (!nested) {
            raw.forEach((key, value) -> {
                if (key != null && value != null && !(value instanceof Map<?, ?>)) {
                    String label = String.valueOf(value).trim();
                    if (!label.isEmpty()) {
                        flat.put(String.valueOf(key), label);
                    }
                }
            });
            return flat;
        }
        Map<Long, Map<String, String>> byUser = new TreeMap<>();
        raw.forEach((userKey, value) -> {
            if (!(value instanceof Map<?, ?> inner)) {
                return;
            }
            long userId;
            try {
                userId = Long.parseLong(String.valueOf(userKey));
            } catch (NumberFormatException exception) {
                return;
            }
            Map<String, String> labels = new LinkedHashMap<>();
            inner.forEach((path, label) -> {
                if (path != null && label != null) {
                    String text = String.valueOf(label).trim();
                    if (!text.isEmpty()) {
                        labels.put(String.valueOf(path), text);
                    }
                }
            });
            byUser.put(userId, labels);
        });
        byUser.values().forEach(labels -> labels.forEach(flat::putIfAbsent));
        return flat;
    }

    private record Prepared(String originalName, String extension, MediaType mediaType, byte[] bytes) {
    }

    /** Used by tests that need a stable ordering of imported keys. */
    public List<String> importedKeys() {
        List<String> keys = new ArrayList<>();
        assets.findAll().forEach(asset -> keys.add(asset.getStorageKey()));
        keys.sort(Comparator.naturalOrder());
        return keys;
    }
}
