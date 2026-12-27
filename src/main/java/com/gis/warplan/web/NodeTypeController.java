package com.gis.warplan.web;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.gis.warplan.domain.FunctionalityCodes;
import com.gis.warplan.domain.NodeType;
import com.gis.warplan.service.AccessService;
import com.gis.warplan.service.NodeTypeService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Node types are read by any signed-in user (the map needs their icons); changes need MANAGE_NODE_TYPES. */
@RestController
@RequestMapping("/api/v1/node-types")
public class NodeTypeController {

    private final NodeTypeService nodeTypes;
    private final AccessService access;

    public NodeTypeController(NodeTypeService nodeTypes, AccessService access) {
        this.nodeTypes = nodeTypes;
        this.access = access;
    }

    @GetMapping
    public List<NodeTypeResponse> list() {
        access.requirePrincipal();
        return nodeTypes.list().stream().map(NodeTypeResponse::of).toList();
    }

    /** Paged catalogue for the node-type table. Dropdowns keep the unpaged list. */
    @GetMapping(params = "page")
    public PageResponse<NodeTypeResponse> listPaged(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) List<Long> sideIds,
            @RequestParam(required = false) List<Long> serviceIds,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        access.requirePrincipal();
        List<NodeTypeResponse> rows = nodeTypes.list().stream()
                .filter(type -> matchesNodeType(type, q, sideIds, serviceIds))
                .map(NodeTypeResponse::of)
                .toList();
        return PageResponse.slice(rows, page, size);
    }

    private static boolean matchesNodeType(NodeType type, String query, List<Long> sideIds, List<Long> serviceIds) {
        if (!ListPaging.matches(query, type.getName(), type.getCode())) {
            return false;
        }
        java.util.Map<String, Object> properties = type.getProperties() == null ? java.util.Map.of() : type.getProperties();
        List<Long> sides = ListPaging.numbers(properties.get("sides"));
        if (sideIds != null && !sideIds.isEmpty() && !sides.isEmpty()
                && sideIds.stream().noneMatch(sides::contains)) {
            return false;
        }
        List<Long> services = ListPaging.numbers(properties.get("services"));
        if (serviceIds != null && !serviceIds.isEmpty() && !services.isEmpty()
                && serviceIds.stream().noneMatch(services::contains)) {
            return false;
        }
        return true;
    }

    @GetMapping(value = "/export", produces = "text/csv")
    public ResponseEntity<byte[]> export() {
        access.requireFunctionality(FunctionalityCodes.MANAGE_NODE_TYPES);
        byte[] body = nodeTypes.exportCsv().getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"node-types.csv\"")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(body);
    }

    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ImportResponse importCsv(@RequestParam("file") MultipartFile file,
            @RequestParam(value = "replace", defaultValue = "false") boolean replace) throws IOException {
        access.requireFunctionality(FunctionalityCodes.MANAGE_NODE_TYPES);
        NodeTypeService.ImportResult result = nodeTypes.importCsv(file == null ? null : file.getBytes(), replace);
        return new ImportResponse(result.created(), result.updated(), result.deleted());
    }

    @GetMapping("/{id}")
    public NodeTypeResponse get(@PathVariable Long id) {
        access.requirePrincipal();
        return NodeTypeResponse.of(nodeTypes.get(id));
    }

    @PostMapping
    public ResponseEntity<NodeTypeResponse> create(@Valid @RequestBody NodeTypeRequest request) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_NODE_TYPES);
        NodeType type = nodeTypes.create(request.code(), request.name(), request.description(), request.iconPath(),
                request.properties());
        return ResponseEntity.status(HttpStatus.CREATED).body(NodeTypeResponse.of(type));
    }

    @PutMapping("/{id}")
    public NodeTypeResponse update(@PathVariable Long id, @Valid @RequestBody NodeTypeRequest request) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_NODE_TYPES);
        return NodeTypeResponse.of(nodeTypes.update(id, request.code(), request.name(), request.description(),
                request.iconPath(), request.properties()));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_NODE_TYPES);
        nodeTypes.delete(id);
        return ResponseEntity.noContent().build();
    }

    public record ImportResponse(int created, int updated, int deleted) {
    }

    public record NodeTypeRequest(
            @Size(max = 60) @Pattern(regexp = "^$|^[A-Za-z][A-Za-z0-9_]*$") String code,
            @NotBlank @Size(max = 120) String name,
            @Size(max = 500) String description,
            @Size(max = 300) String iconPath,
            Map<String, Object> properties) {
    }

    public record NodeTypeResponse(Long id, String code, String name, String description, String iconPath,
            Map<String, Object> properties, Instant createdAt, Instant updatedAt, Long createdBy, Long updatedBy) {

        static NodeTypeResponse of(NodeType type) {
            return new NodeTypeResponse(type.getId(), type.getCode(), type.getName(), type.getDescription(),
                    type.getIconPath(), type.getProperties(), type.getCreatedAt(), type.getUpdatedAt(),
                    type.getCreatedBy(), type.getUpdatedBy());
        }
    }
}
