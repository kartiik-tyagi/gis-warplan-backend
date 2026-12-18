package com.gis.warplan.service;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.gis.warplan.domain.Country;
import com.gis.warplan.domain.Side;
import com.gis.warplan.domain.StandardOrbat;
import com.gis.warplan.repository.AllianceMemberRepository;
import com.gis.warplan.repository.AppUserRepository;
import com.gis.warplan.repository.PlayingOrbatRepository;
import com.gis.warplan.repository.StandardOrbatRepository;
import com.gis.warplan.repository.SideRepository;
import com.gis.warplan.web.BadRequestException;
import com.gis.warplan.web.ConflictException;
import com.gis.warplan.web.ForbiddenException;
import com.gis.warplan.web.NotFoundException;

@Service
public class SideService {

    private static final Logger log = LogManager.getLogger(SideService.class);

    public static final String KIND_SIDE = "side";
    public static final String KIND_ALLIANCE = "alliance";

    private final SideRepository sides;
    private final StandardOrbatRepository standardOrbats;
    private final PlayingOrbatRepository playingOrbats;
    private final AllianceMemberRepository allianceMembers;
    private final AppUserRepository users;
    private final ThemeAllotmentService allotment;
    private final IconService icons;
    private final AccessService access;
    private final AuditService audit;
    private final StandardOrbatService standardOrbatService;
    private final EnumCatalogService enums;
    private final RmExecutiveDirectiveService directives;
    private final NationalMilitaryAimService aims;
    private final AssetService assets;
    private final RootCatalogueService rootCatalogue;

    public SideService(SideRepository sides, StandardOrbatRepository standardOrbats,
            PlayingOrbatRepository playingOrbats, AllianceMemberRepository allianceMembers, AppUserRepository users,
            ThemeAllotmentService allotment, IconService icons, AccessService access, AuditService audit,
            StandardOrbatService standardOrbatService, EnumCatalogService enums,
            RmExecutiveDirectiveService directives, NationalMilitaryAimService aims, AssetService assets,
            RootCatalogueService rootCatalogue) {
        this.sides = sides;
        this.standardOrbats = standardOrbats;
        this.playingOrbats = playingOrbats;
        this.allianceMembers = allianceMembers;
        this.users = users;
        this.allotment = allotment;
        this.icons = icons;
        this.access = access;
        this.audit = audit;
        this.standardOrbatService = standardOrbatService;
        this.enums = enums;
        this.directives = directives;
        this.aims = aims;
        this.assets = assets;
        this.rootCatalogue = rootCatalogue;
    }

    @Transactional(readOnly = true)
    public List<Side> list() {
        List<Side> all = sides.findAll(Sort.by(Sort.Order.asc("name").ignoreCase()));
        if (!access.isSideScoped()) {
            return all;
        }
        Long own = access.administeredSideId();
        if (own == null) {
            return List.of();
        }
        return all.stream().filter(side -> own.equals(side.getId())).toList();
    }

    @Transactional(readOnly = true)
    public Side get(Long id) {
        Side side = sides.findById(id).orElseThrow(() -> new NotFoundException("Side not found."));
        access.requireSideScope(id);
        return side;
    }

    /**
     * Creates a side and its standard-ORBAT root. The SIDE node type and Side unit level are created when missing.
     * Alliances are created through the game alliance endpoint. A theme is required and must be free.
     * {@code country} is optional association with a real-world country and must be unique when set.
     */
    @Transactional
    public Side create(String name, String description, String colour, String icon, Long themeId, Country country) {
        if (access.isSideScoped()) {
            throw new ForbiddenException("Side Apex cannot create sides.");
        }
        Side side = build(new Side(), KIND_SIDE, name, description, colour, icon, themeId, country);
        Side saved = sides.saveAndFlush(side);
        assets.ensureSideFolders(saved);
        rootCatalogue.ensureSide();
        standardOrbatService.createRootIfAbsent(saved);
        log.info("side.created id={} name={}", saved.getId(), saved.getName());
        audit.record("CREATE", "Side", saved.getId(), "Side " + saved.getName() + " created",
                Map.of("themeId", String.valueOf(saved.getThemeId())));
        return saved;
    }

    @Transactional
    public Side update(Long id, String name, String description, String colour, String icon, Long themeId,
            Country country) {
        Side side = get(id);
        access.requireSideScope(id);
        Side saved = sides.save(build(side, side.getKind(),
                name == null || name.isBlank() ? side.getName() : name,
                description == null ? side.getDescription() : description,
                colour == null ? side.getColour() : colour,
                icon == null ? side.getIcon() : icon,
                themeId == null ? side.getThemeId() : themeId,
                country));
        syncRootName(saved);
        log.info("side.updated id={}", saved.getId());
        audit.record("UPDATE", "Side", saved.getId(), "Side " + saved.getName() + " updated", Map.of());
        return saved;
    }

    @Transactional
    public void delete(Long id) {
        Side side = get(id);
        if (access.isSideScoped()) {
            throw new ForbiddenException("Side Apex cannot delete sides.");
        }
        if (enums.sideInUse(id)) {
            throw new ConflictException("The side is in use by enum choices.");
        }
        if (directives.existsForSide(id) || aims.existsForSide(id)) {
            throw new ConflictException("The side is named on RM Executive Directives or National and Military Aims.");
        }
        if (!playingOrbats.findBySideId(id).isEmpty() || !allianceMembers.findByMemberSideId(id).isEmpty()
                || !users.findByAdministeredSideId(id).isEmpty()) {
            throw new ConflictException("The side is in use by playing ORBATs, alliances or users.");
        }
        for (StandardOrbat orbat : standardOrbats.findBySideId(id)) {
            if (!users.findByStandardOrbatId(orbat.getId()).isEmpty()) {
                throw new ConflictException("Users are marked on this side. Remove those accounts first.");
            }
            standardOrbats.delete(orbat);
        }
        allianceMembers.deleteAll(allianceMembers.findByAllianceSideId(id));
        sides.delete(side);
        log.info("side.deleted id={}", id);
        audit.record("DELETE", "Side", id, "Side " + side.getName() + " deleted", Map.of());
    }

    /** The standard-ORBAT root is the side, so it keeps the side's name. */
    private void syncRootName(Side side) {
        if (!KIND_SIDE.equals(side.getKind())) {
            return;
        }
        for (StandardOrbat orbat : standardOrbats.findBySideId(side.getId())) {
            List<Map<String, Object>> nodes = OrbatSupport.nodesOf(orbat.getOrbatJson());
            boolean changed = false;
            for (Map<String, Object> node : nodes) {
                if (node.get("parentId") == null && !side.getName().equals(node.get("name"))) {
                    node.put("name", side.getName());
                    changed = true;
                }
            }
            if (changed || !side.getName().equals(orbat.getName())) {
                orbat.setName(side.getName());
                orbat.setOrbatJson(OrbatSupport.document(nodes));
                standardOrbats.save(orbat);
            }
        }
    }

    /**
     * Fills the editable fields; shared with alliance creation. Names are unique among sides of the same kind
     * and, for alliance sides, within their game (set {@code gameId} on the side before calling). Alliance sides never
     * carry a country; sides may optionally link one unique real-world {@link Country}.
     */
    Side build(Side side, String kind, String name, String description, String colour, String icon, Long themeId) {
        return build(side, kind, name, description, colour, icon, themeId, null);
    }

    Side build(Side side, String kind, String name, String description, String colour, String icon, Long themeId,
            Country country) {
        String trimmed = name.trim();
        sides.findByName(trimmed).stream()
                .filter(other -> !Objects.equals(other.getId(), side.getId()))
                .filter(other -> Objects.equals(other.getGameId(), side.getGameId()))
                .findAny()
                .ifPresent(other -> {
                    throw new ConflictException("A side with this name already exists.");
                });
        allotment.requireAllottableToSide(themeId, side.getId());
        if (icon != null && !icon.isBlank()) {
            try {
                icons.read(icon);
            } catch (RuntimeException ignored) {
                // A missing symbol must not block the side. The UI shows a placeholder.
            }
        }
        side.setName(trimmed);
        side.setKind(kind);
        side.setDescription(description);
        side.setColour(colour == null || colour.isBlank() ? null : colour.trim());
        side.setIcon(icon == null || icon.isBlank() ? null : icon.trim());
        side.setThemeId(themeId);
        applyCountry(side, kind, country);
        return side;
    }

    /**
     * Country association is only for sides (not alliances). Null on update keeps the existing value; alliance
     * sides always clear it. A country may be allotted to only one side.
     */
    private void applyCountry(Side side, String kind, Country country) {
        if (KIND_ALLIANCE.equals(kind)) {
            if (country != null) {
                throw new BadRequestException("Alliance sides do not have a country.");
            }
            side.setCountry(null);
            return;
        }
        Country next = country != null ? country : side.getCountry();
        if (next != null) {
            sides.findByCountry(next).stream()
                    .filter(other -> !Objects.equals(other.getId(), side.getId()))
                    .findAny()
                    .ifPresent(other -> {
                        throw new ConflictException("Country " + next.label() + " is already allotted to another side.");
                    });
        }
        side.setCountry(next);
    }
}
