package com.gis.warplan.service;

import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.gis.warplan.web.BadRequestException;

/**
 * Validates air arsenal weapon props stored in {@code metadata.std.arsenal}.
 * Warhead MSL uses SSKP and CEP. Warhead Bomb uses REP and DEP.
 */
@Component
public class AirWeaponValidator {

    private static final List<String> NUMBERS = List.of(
            "weight", "minRange", "maxRange", "armyPenetration", "sskp", "cep", "rep", "dep");

    private final ForceServiceLookup forceServices;
    private final EnumCatalogService enums;

    public AirWeaponValidator(ForceServiceLookup forceServices, EnumCatalogService enums) {
        this.forceServices = forceServices;
        this.enums = enums;
    }

    public void validateMetadata(Long sideId, Map<String, Object> metadata) {
        Long airId = forceServices.idsByLabel().get("air");
        if (airId == null) {
            return;
        }
        Object weapons = map(map(metadata == null ? null : metadata.get("std")).get("arsenal")).get("weapons");
        if (!(weapons instanceof List<?> rows)) {
            return;
        }
        for (Object item : rows) {
            if (!(item instanceof Map<?, ?> weapon)) {
                continue;
            }
            if (!airId.equals(ForceServiceLookup.asId(weapon.get("service")))) {
                continue;
            }
            validateWeapon(sideId, weapon);
        }
    }

    private void validateWeapon(Long sideId, Map<?, ?> weapon) {
        String name = weapon.get("name") == null ? "Air weapon" : String.valueOf(weapon.get("name"));
        Map<?, ?> props = weapon.get("props") instanceof Map<?, ?> found ? found : Map.of();
        String warhead = props.get("warheadType") == null ? "" : String.valueOf(props.get("warheadType")).trim().toUpperCase(Locale.ROOT);
        if (!warhead.isEmpty() && !"BOMB".equals(warhead) && !"MSL".equals(warhead)) {
            throw new BadRequestException(name + ": warhead type must be Bomb or MSL.");
        }
        for (String key : NUMBERS) {
            Object value = props.get(key);
            if (value == null || (value instanceof String text && text.isBlank())) {
                continue;
            }
            if (!(value instanceof Number number) || !Double.isFinite(number.doubleValue()) || number.doubleValue() < 0) {
                throw new BadRequestException(name + ": " + key + " must be zero or more.");
            }
        }
        Double min = asDouble(props.get("minRange"));
        Double max = asDouble(props.get("maxRange"));
        if (min != null && max != null && min > max) {
            throw new BadRequestException(name + ": min range cannot be greater than max range.");
        }
        Object targets = props.get("validTargetIds");
        if (targets == null) {
            return;
        }
        if (!(targets instanceof List<?> ids)) {
            throw new BadRequestException(name + ": valid targets must be a list.");
        }
        for (Object id : ids) {
            Long choiceId = ForceServiceLookup.asId(id);
            if (choiceId == null || !enums.choiceUsable("air-weapon-target", choiceId, sideId)) {
                throw new BadRequestException(name + ": valid target is not available.");
            }
        }
    }

    private static Double asDouble(Object value) {
        return value instanceof Number number && Double.isFinite(number.doubleValue()) ? number.doubleValue() : null;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return value instanceof Map<?, ?> found ? (Map<String, Object>) found : Map.of();
    }
}
