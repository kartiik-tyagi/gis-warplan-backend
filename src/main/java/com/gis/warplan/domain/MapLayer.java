package com.gis.warplan.domain;

import java.math.BigDecimal;
import java.time.Instant;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "map_layer", uniqueConstraints = @UniqueConstraint(columnNames = "code"))
@Getter
@Setter
public class MapLayer {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long gisServerId;

    @Column(nullable = false, length = 64)
    private String code;

    @Column(nullable = false, length = 120)
    private String label;

    @Column(name = "group_name", length = 80)
    private String groupName;

    @Column(nullable = false, length = 255)
    private String wmsLayers;

    @Column(nullable = false, length = 64)
    private String format = "image/png";

    @Column(nullable = false)
    private boolean transparent;

    @Column(nullable = false)
    private boolean baseLayer;

    @Column(nullable = false)
    private int sortOrder;

    @Column(nullable = false)
    private boolean defaultVisible;

    @Column(nullable = false, precision = 3, scale = 2)
    private BigDecimal defaultOpacity = new BigDecimal("1.00");

    private Integer minZoom;

    private Integer maxZoom;

    @Column(length = 500)
    private String cqlFilter;

    @Column(length = 500)
    private String viewParams;

    /** Comma-separated side ids allowed to see this layer. Blank means every side. */
    @Column(length = 255)
    private String sideIds;

    @Column(length = 255)
    private String attribution;

    private Double west;

    private Double south;

    private Double east;

    private Double north;

    /** Workspace that owns the GeoServer layer, taken from the qualified name. */
    @Column(length = 120)
    private String workspace;

    @Column(length = 255)
    private String gsTitle;

    @Column(columnDefinition = "text")
    private String gsAbstract;

    /** vector, coverage, or group. */
    @Column(length = 32)
    private String layerKind;

    @Column(length = 255)
    private String defaultStyle;

    /** Style chosen in Warplan. Blank means the GeoServer default style. */
    @Column(length = 255)
    private String styleName;

    @Column(columnDefinition = "text")
    private String availableStyles;

    @Column(length = 80)
    private String nativeCrs;

    /** JSON array of {name, type} for vector attributes or raster bands. */
    @Column(columnDefinition = "text")
    private String attributesJson;

    @Column(columnDefinition = "text")
    private String wmtsMatrixSets;

    @Column(columnDefinition = "text")
    private String wmtsFormats;

    private Boolean wmsAvailable;

    private Boolean wmtsAvailable;

    private Boolean wfsAvailable;

    private Boolean wcsAvailable;

    private Boolean queryable;

    /** Administrator mark that this raster stores elevation. Null means not marked. */
    private Boolean elevationRaster;

    /** Ground resolution in metres, when GeoServer reports a grid. Finer rasters win when DEMs overlap. */
    private Double rasterResolutionM;

    private Instant metadataRefreshedAt;

    @Column(length = 500)
    private String metadataError;

    @Column(nullable = false)
    private boolean footprintEnabled = false;

    private Integer footprintMinZoom;

    private Integer footprintMaxZoom;

    @Column(length = 255)
    private String footprintIcon;

    /**
     * JSON array of places where the layer has content, e.g.
     * [{"lon":77.1,"lat":28.6,"west":77.0,"south":28.5,"east":77.2,"north":28.7}, ...].
     * Each place becomes a small mark when zoomed out past Min zoom.
     */
    @Column(columnDefinition = "text")
    private String footprintPoints;

    @Column(nullable = false)
    private boolean active = true;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }
}
