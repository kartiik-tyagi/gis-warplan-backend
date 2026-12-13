package com.gis.warplan.domain.enums;

/** A choice row. Side lists also carry {@code sideId}; other lists leave it empty. */
public interface EnumMutable {

    Long getId();

    String getLabel();

    void setLabel(String label);

    boolean isActive();

    void setActive(boolean active);

    Long getSideId();

    void setSideId(Long sideId);
}
