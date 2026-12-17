package com.gis.warplan.domain;

import java.util.List;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

/**
 * A named unit level that a node type can adopt. Rows are reference data, managed under
 * Enum Management. {@code sides} and {@code services} scope where the level is offered:
 * an empty or null list means all sides / all services. {@code services} holds Force service ids.
 */
@Entity
@Table(name = "unit_level_type")
@Getter
@Setter
public class UnitLevelType {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 120)
    private String name;

    /** Side ids this level applies to. Empty or null means all sides. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "sides")
    private List<Long> sides;

    /** Force service ids this level applies to. Empty or null means all services. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "services")
    private List<Long> services;

    @Column(name = "min_level", nullable = false)
    private Integer minLevel;

    /** Shallowest allowed depth. Null means any depth down to 1 (root 0 is separate). */
    @Column(name = "max_level")
    private Integer maxLevel;
}
