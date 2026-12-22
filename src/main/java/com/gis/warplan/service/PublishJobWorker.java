package com.gis.warplan.service;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.gis.warplan.config.WarplanProperties;
import com.gis.warplan.domain.GisServer;
import com.gis.warplan.domain.MapLayer;
import com.gis.warplan.domain.PublishJob;
import com.gis.warplan.domain.PublishJobItem;
import com.gis.warplan.repository.PublishJobItemRepository;
import com.gis.warplan.repository.PublishJobRepository;
import com.gis.warplan.service.geoserver.GeoServerException;
import com.gis.warplan.service.geoserver.GeoServerRestClient;
import com.gis.warplan.service.geoserver.GeoServerRestClient.Connection;

@Component
public class PublishJobWorker {

    private static final Logger log = LoggerFactory.getLogger(PublishJobWorker.class);

    private final PublishJobRepository jobs;
    private final PublishJobItemRepository items;
    private final MapCatalogService catalog;
    private final MapLayerGroupService groups;
    private final GeoServerConnectionService connections;
    private final GeoServerRestClient client;
    private final WarplanProperties properties;
    private final PublishJobService publishJobs;
    private final GeoServerLayerMetadataService metadata;
    private final AtomicInteger inflight = new AtomicInteger();

    public PublishJobWorker(PublishJobRepository jobs, PublishJobItemRepository items, MapCatalogService catalog,
            MapLayerGroupService groups, GeoServerConnectionService connections, GeoServerRestClient client,
            WarplanProperties properties, PublishJobService publishJobs, GeoServerLayerMetadataService metadata) {
        this.jobs = jobs;
        this.items = items;
        this.catalog = catalog;
        this.groups = groups;
        this.connections = connections;
        this.client = client;
        this.properties = properties;
        this.publishJobs = publishJobs;
        this.metadata = metadata;
    }

    @Scheduled(fixedDelay = 2000)
    public void tick() {
        int max = Math.max(1, properties.getPublish().getWorkerConcurrency());
        if (inflight.get() >= max) {
            return;
        }
        List<PublishJob> active = jobs.findByStatusInOrderByIdAsc(
                List.of(PublishJob.QUEUED, PublishJob.VALIDATING, PublishJob.RUNNING));
        for (PublishJob job : active) {
            List<PublishJobItem> queued = items.findByJobIdAndStatusOrderBySortOrderAscIdAsc(job.getId(),
                    PublishJobItem.QUEUED);
            if (queued.isEmpty()) {
                finalizeJob(job.getId());
                continue;
            }
            if (inflight.incrementAndGet() > max) {
                inflight.decrementAndGet();
                return;
            }
            try {
                processItem(job.getId(), queued.get(0).getId());
            } finally {
                inflight.decrementAndGet();
            }
            return;
        }
    }

    @Transactional
    public void processItem(Long jobId, Long itemId) {
        PublishJob job = jobs.findById(jobId).orElse(null);
        PublishJobItem item = items.findById(itemId).orElse(null);
        if (job == null || item == null) {
            return;
        }
        if (PublishJob.CANCELLED.equals(job.getStatus()) || PublishJobItem.CANCELLED.equals(item.getStatus())) {
            return;
        }
        job.setStatus(PublishJob.RUNNING);
        jobs.save(job);
        item.setAttempts(item.getAttempts() + 1);
        item.setStatus(PublishJobItem.VALIDATING);
        items.save(item);
        try {
            GisServer server = catalog.getServer(job.getGisServerId());
            Connection connection = connections.connectionFor(server);
            client.ensureWorkspace(connection, job.getWorkspace());
            String target = item.getTargetLayerName();
            String qualified = job.getWorkspace() + ":" + target;
            boolean exists = client.layerExists(connection, qualified);
            if (exists) {
                if (PublishJob.POLICY_SKIP.equals(job.getOverwritePolicy())) {
                    item.setStatus(PublishJobItem.SKIPPED);
                    item.setErrorCode("EXISTS");
                    item.setErrorMessage("Layer already exists on GeoServer; skipped.");
                    item.setGsLayerName(qualified);
                    items.save(item);
                    MapLayer skippedLayer = syncCatalogLayer(job, item, qualified);
                    metadata.refresh(skippedLayer, catalog.getServer(job.getGisServerId()));
                    catalog.saveLayer(skippedLayer);
                    item.setMapLayerId(skippedLayer.getId());
                    items.save(item);
                    maybeFinalizeGroup(job, item);
                    cleanupStaged(item);
                    return;
                }
                if (PublishJob.POLICY_RENAME.equals(job.getOverwritePolicy())) {
                    target = uniqueName(connection, job.getWorkspace(), target);
                    item.setTargetLayerName(target);
                    qualified = job.getWorkspace() + ":" + target;
                }
                // OVERWRITE: GeoServer file upload with configure=first typically replaces store content
            }

            item.setStatus(PublishJobItem.UPLOADING);
            items.save(item);
            Path staged = item.getStagedPath() == null ? null : Path.of(item.getStagedPath());
            switch (item.getSourceType()) {
                case PublishJobItem.SHAPEFILE_ZIP -> {
                    if (staged == null || !Files.exists(staged)) {
                        throw new GeoServerException("Staged shapefile zip is missing.", 400);
                    }
                    client.uploadShapefileZip(connection, job.getWorkspace(), target, staged, false);
                }
                case PublishJobItem.GEOJSON -> {
                    if (staged == null || !Files.exists(staged)) {
                        throw new GeoServerException("Staged GeoJSON is missing.", 400);
                    }
                    client.uploadGeoJson(connection, job.getWorkspace(), target, staged);
                }
                case PublishJobItem.GEOTIFF -> {
                    if (staged == null || !Files.exists(staged)) {
                        throw new GeoServerException("Staged GeoTIFF is missing.", 400);
                    }
                    client.uploadGeoTiff(connection, job.getWorkspace(), target, staged);
                }
                case PublishJobItem.DTED -> {
                    if (staged == null || !Files.exists(staged)) {
                        throw new GeoServerException("Staged DTED file is missing.", 400);
                    }
                    client.uploadDted(connection, job.getWorkspace(), target, staged);
                }
                case PublishJobItem.POSTGIS_TABLE -> {
                    item.setStatus(PublishJobItem.PUBLISHING);
                    items.save(item);
                    client.publishFeatureType(connection, job.getWorkspace(),
                            item.getPostgisStoreName() == null ? "postgis" : item.getPostgisStoreName(),
                            item.getTableName(), job.getDefaultCrs());
                    target = item.getTableName();
                    qualified = job.getWorkspace() + ":" + target;
                    item.setTargetLayerName(target);
                }
                default -> throw new GeoServerException("Unsupported source type: " + item.getSourceType(), 400);
            }

            item.setStatus(PublishJobItem.PUBLISHING);
            items.save(item);
            if (!client.layerExists(connection, qualified)
                    && PublishJobItem.SHAPEFILE_ZIP.equals(item.getSourceType())) {
                qualified = reconcileShapefileName(connection, job.getWorkspace(), target, item);
                target = qualified.contains(":") ? qualified.substring(qualified.indexOf(':') + 1) : qualified;
                item.setTargetLayerName(target);
            }
            try {
                GeoServerRestClient.ManualBounds manual = null;
                if (PublishJob.BBOX_MANUAL.equals(job.getBboxPolicy())) {
                    manual = new GeoServerRestClient.ManualBounds(job.getNativeMinx(), job.getNativeMiny(),
                            job.getNativeMaxx(), job.getNativeMaxy(), job.getLatMinx(), job.getLatMiny(),
                            job.getLatMaxx(), job.getLatMaxy());
                }
                client.applyBoundingBoxes(connection, qualified, job.getBboxPolicy(), job.getDefaultCrs(), manual);
            } catch (GeoServerException ex) {
                throw new GeoServerException("Bounding box update failed. " + ex.getMessage(), ex.getStatus());
            }
            try {
                String note = client.describeBounds(connection, qualified);
                item.setResultNote(note.length() > 500 ? note.substring(0, 500) : note);
            } catch (GeoServerException ex) {
                if (!PublishJob.BBOX_SKIP.equals(job.getBboxPolicy())) {
                    item.setResultNote("Published, but GeoServer did not return the bounding box.");
                }
            }
            if (item.getStyleName() != null && !item.getStyleName().isBlank()) {
                try {
                    client.setLayerDefaultStyle(connection, job.getWorkspace(), qualified, item.getStyleName());
                } catch (GeoServerException ex) {
                    log.warn("Style bind failed for {}: {}", qualified, ex.getMessage());
                }
            }

            item.setStatus(PublishJobItem.SYNCING);
            items.save(item);
            MapLayer layer = syncCatalogLayer(job, item, qualified);
            metadata.refresh(layer, catalog.getServer(job.getGisServerId()));
            if (item.getStyleName() != null && !item.getStyleName().isBlank()) {
                catalog.saveLayerPresentation(layer, null, item.getStyleName());
            } else {
                catalog.saveLayer(layer);
            }
            item.setMapLayerId(layer.getId());
            item.setGsLayerName(qualified);
            item.setStatus(PublishJobItem.SUCCEEDED);
            item.setErrorCode(null);
            item.setErrorMessage(null);
            items.save(item);
            maybeFinalizeGroup(job, item);
            cleanupStaged(item);
        } catch (GeoServerException ex) {
            handleFailure(item, ex, ex.isRetryable());
        } catch (Exception ex) {
            handleFailure(item, ex, false);
        } finally {
            jobs.findById(jobId).ifPresent(updated -> publishJobs.notifyJob(updated,
                    "Publish job " + updated.getId() + " is " + updated.getStatus() + "."));
        }
    }

    /** Delete staged upload bytes once GeoServer has them (or the item was skipped). */
    private void cleanupStaged(PublishJobItem item) {
        if (item.getStagedPath() == null || item.getStagedPath().isBlank()) {
            return;
        }
        try {
            Path staged = Path.of(item.getStagedPath());
            Files.deleteIfExists(staged);
            Path parent = staged.getParent();
            if (parent != null && parent.getFileName() != null
                    && parent.getFileName().toString().startsWith("job-")) {
                try (Stream<Path> stream = Files.list(parent)) {
                    if (stream.findAny().isEmpty()) {
                        Files.deleteIfExists(parent);
                    }
                }
            }
            item.setStagedPath(null);
            items.save(item);
        } catch (Exception ex) {
            log.warn("Could not clean staging for publish item {}: {}", item.getId(), ex.getMessage());
        }
    }

    private void cleanupJobStaging(Long jobId) {
        for (PublishJobItem item : items.findByJobIdOrderBySortOrderAscIdAsc(jobId)) {
            if (item.getStagedPath() != null && !item.getStagedPath().isBlank()) {
                cleanupStaged(item);
            }
        }
        Path root = Path.of(properties.getPublish().getStagingRoot()).toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) {
            return;
        }
        try (Stream<Path> dirs = Files.list(root)) {
            dirs.filter(path -> path.getFileName() != null && path.getFileName().toString().startsWith("job-" + jobId + "-"))
                    .forEach(dir -> {
                        try {
                            deleteRecursive(dir);
                        } catch (IOException ex) {
                            log.warn("Could not remove staging dir {}: {}", dir, ex.getMessage());
                        }
                    });
        } catch (IOException ex) {
            log.warn("Could not scan staging root for job {}: {}", jobId, ex.getMessage());
        }
    }

    private static void deleteRecursive(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // best effort
                }
            });
        }
    }

    private void handleFailure(PublishJobItem item, Exception ex, boolean retryable) {
        String message = PublishFailure.explain(ex.getMessage());
        if (message.length() > 1900) {
            message = message.substring(0, 1900);
        }
        log.warn("Publish item {} failed: {}", item.getId(), message);
        if (retryable && item.getAttempts() < 3) {
            item.setStatus(PublishJobItem.QUEUED);
            item.setErrorCode("RETRY");
            item.setErrorMessage(message);
        } else {
            item.setStatus(PublishJobItem.FAILED);
            item.setErrorCode(ex instanceof GeoServerException gs && gs.isUnauthorized() ? "AUTH" : "ERROR");
            item.setErrorMessage(message);
        }
        items.save(item);
    }

    private MapLayer syncCatalogLayer(PublishJob job, PublishJobItem item, String qualified) {
        String label = item.getTitleLabel() == null || item.getTitleLabel().isBlank() ? item.getTargetLayerName()
                : item.getTitleLabel();
        return catalog.findByServerAndWms(job.getGisServerId(), qualified).map(existing -> catalog.updateLayer(
                existing.getId(), job.getGisServerId(), existing.getCode(), label,
                item.getGroupCode() == null ? existing.getGroupName() : item.getGroupCode(), qualified,
                existing.getFormat(), existing.isTransparent(), existing.isBaseLayer(), existing.getSortOrder(),
                existing.isDefaultVisible(), existing.getDefaultOpacity(), existing.getMinZoom(), existing.getMaxZoom(),
                existing.getCqlFilter(), existing.getAttribution(), true, existing.getSideIds(),
                existing.getViewParams())).orElseGet(() -> {
                    String code = item.getTargetLayerName().toLowerCase().replaceAll("[^a-z0-9_\\-]+", "-");
                    return catalog.createLayer(job.getGisServerId(), uniqueCode(code), label, item.getGroupCode(),
                            qualified, "image/png", true, false, null, false, BigDecimal.ONE, null,
                            null, null, null, true);
                });
    }

    private String uniqueCode(String base) {
        String code = base;
        int i = 2;
        while (true) {
            String candidate = code;
            if (catalog.listLayers().stream().noneMatch(layer -> layer.getCode().equals(candidate))) {
                return candidate;
            }
            code = base + "-" + i++;
        }
    }

    private String reconcileShapefileName(Connection connection, String workspace, String target, PublishJobItem item) {
        List<String> published = client.listFeatureTypes(connection, workspace, target);
        if (published.isEmpty()) {
            throw new GeoServerException("GeoServer did not publish a layer from the shapefile.", 502);
        }
        String actual = published.get(0);
        if (!actual.equals(target) && PublishJob.POLICY_RENAME.equals(
                jobs.findById(item.getJobId()).map(PublishJob::getOverwritePolicy).orElse(PublishJob.POLICY_SKIP))) {
            actual = uniqueName(connection, workspace, target);
        }
        if (!actual.equals(target)) {
            try {
                client.renameFeatureType(connection, workspace, target, actual, target);
                actual = target;
            } catch (GeoServerException ex) {
                log.warn("Could not rename shapefile layer {} to {}: {}", actual, target, ex.getMessage());
            }
        }
        return workspace + ":" + actual;
    }

    private String uniqueName(Connection connection, String workspace, String base) {
        String candidate = base;
        int i = 2;
        while (client.layerExists(connection, workspace + ":" + candidate)) {
            candidate = base + "_" + i++;
        }
        return candidate;
    }

    @Transactional
    public void maybeFinalizeGroup(PublishJob job, PublishJobItem item) {
        if (item.getGroupCode() == null || item.getGroupCode().isBlank()) {
            return;
        }
        List<PublishJobItem> peers = items.findByJobIdOrderBySortOrderAscIdAsc(job.getId()).stream()
                .filter(peer -> item.getGroupCode().equals(peer.getGroupCode())).toList();
        boolean allTerminal = peers.stream().allMatch(peer -> PublishJobService.isItemTerminal(peer.getStatus()));
        if (!allTerminal) {
            return;
        }
        List<Long> layerIds = new ArrayList<>();
        for (PublishJobItem peer : peers) {
            if (PublishJobItem.SUCCEEDED.equals(peer.getStatus()) && peer.getMapLayerId() != null) {
                layerIds.add(peer.getMapLayerId());
            }
        }
        if (layerIds.isEmpty()) {
            return;
        }
        groups.assignLayers(job.getGisServerId(), item.getGroupCode(), layerIds, false);
    }

    @Transactional
    public void finalizeJob(Long jobId) {
        PublishJob job = jobs.findById(jobId).orElse(null);
        if (job == null || PublishJobService.isTerminal(job.getStatus())) {
            return;
        }
        List<PublishJobItem> all = items.findByJobIdOrderBySortOrderAscIdAsc(jobId);
        if (all.stream().anyMatch(item -> !PublishJobService.isItemTerminal(item.getStatus()))) {
            return;
        }
        int ok = (int) all.stream().filter(item -> PublishJobItem.SUCCEEDED.equals(item.getStatus())).count();
        int failed = (int) all.stream().filter(item -> PublishJobItem.FAILED.equals(item.getStatus())).count();
        int skipped = (int) all.stream().filter(item -> PublishJobItem.SKIPPED.equals(item.getStatus())).count();
        job.setSucceededItems(ok);
        job.setFailedItems(failed);
        job.setSkippedItems(skipped);
        if (PublishJob.CANCELLED.equals(job.getStatus())
                || all.stream().anyMatch(item -> PublishJobItem.CANCELLED.equals(item.getStatus())) && ok == 0
                        && failed == 0) {
            job.setStatus(PublishJob.CANCELLED);
        } else if (failed > 0 && ok > 0) {
            job.setStatus(PublishJob.PARTIAL);
            job.setMessage("Completed with failures.");
        } else if (failed > 0) {
            job.setStatus(PublishJob.FAILED);
            job.setMessage("All items failed.");
        } else {
            job.setStatus(PublishJob.COMPLETED);
            job.setMessage("Completed.");
        }
        jobs.save(job);
        if (!PublishJob.FAILED.equals(job.getStatus()) && !PublishJob.PARTIAL.equals(job.getStatus())) {
            cleanupJobStaging(jobId);
        }
        publishJobs.notifyJob(job, "Publish job " + job.getId() + " " + job.getStatus() + ".");
    }
}
