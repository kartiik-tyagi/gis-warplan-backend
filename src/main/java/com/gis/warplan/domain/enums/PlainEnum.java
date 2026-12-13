package com.gis.warplan.domain.enums;

import jakarta.persistence.Column;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import lombok.Getter;
import lombok.Setter;

/** Choice that is not tied to a side. {@code id} is a generated numeric key. */
@MappedSuperclass
@Getter
@Setter
public abstract class PlainEnum implements EnumMutable {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 120)
    private String label;

    @Column(nullable = false)
    private boolean active = true;

    @Override
    public Long getSideId() {
        return null;
    }

    @Override
    public void setSideId(Long sideId) {
        // This list does not store a side.
    }
}
