package com.gis.warplan.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gis.warplan.web.BadRequestException;

class AirWeaponValidatorTest {

    @Test
    void rejectsAnUnknownWarheadAndARangeOrder() {
        ForceServiceLookup forceServices = mock(ForceServiceLookup.class);
        EnumCatalogService enums = mock(EnumCatalogService.class);
        when(forceServices.idsByLabel()).thenReturn(Map.of("air", 1L));
        AirWeaponValidator validator = new AirWeaponValidator(forceServices, enums);

        Map<String, Object> weapon = new LinkedHashMap<>();
        weapon.put("name", "Bomb");
        weapon.put("service", 1);
        weapon.put("props", Map.of("warheadType", "ROCKET"));
        Map<String, Object> metadata = Map.of("std", Map.of("arsenal", Map.of("weapons", List.of(weapon))));
        assertThatThrownBy(() -> validator.validateMetadata(9L, metadata)).isInstanceOf(BadRequestException.class);

        weapon.put("props", Map.of("warheadType", "BOMB", "minRange", 20, "maxRange", 10));
        assertThatThrownBy(() -> validator.validateMetadata(9L, metadata)).isInstanceOf(BadRequestException.class);
    }
}
