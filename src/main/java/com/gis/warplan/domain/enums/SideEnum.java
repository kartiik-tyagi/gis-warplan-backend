package com.gis.warplan.domain.enums;

import jakarta.persistence.Column;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import lombok.Getter;
import lombok.Setter;

/** Choice tied to a country side. {@code id} is a generated numeric key; the label is unique per side. */
@MappedSuperclass
@Getter
@Setter
public abstract class SideEnum implements EnumMutable {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "side_id", nullable = false)
    private Long sideId;

    @Column(nullable = false, length = 120)
    private String label;

    @Column(nullable = false)
    private boolean active = true;
}
