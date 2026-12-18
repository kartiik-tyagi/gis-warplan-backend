package com.gis.warplan.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.gis.warplan.domain.Side;
import com.gis.warplan.domain.enums.EnumCatalog;
import com.gis.warplan.domain.enums.EnumCatalog.ListDef;
import com.gis.warplan.domain.enums.EnumCatalog.Seed;
import com.gis.warplan.domain.enums.EnumEntities.LrvBase;
import com.gis.warplan.domain.enums.EnumEntities.LrvType;
import com.gis.warplan.domain.enums.EnumMutable;
import com.gis.warplan.repository.RoleRepository;
import com.gis.warplan.repository.SideRepository;
import com.gis.warplan.web.BadRequestException;
import com.gis.warplan.web.ConflictException;
import com.gis.warplan.web.ForbiddenException;
import com.gis.warplan.web.NotFoundException;

import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Root;

@Service
public class EnumCatalogService {

    private static final Logger log = LogManager.getLogger(EnumCatalogService.class);

    /** Optional per-list values. Each list uses only the attributes it declares; others are ignored. */
    public record Attrs(List<Long> allowedRoleIds, Double latitude, Double longitude) {

        public static final Attrs NONE = new Attrs(null, null, null);
    }

    private final EntityManager em;
    private final SideRepository sides;
    private final RoleRepository roles;
    private final AccessService access;

    public EnumCatalogService(EntityManager em, SideRepository sides, RoleRepository roles, AccessService access) {
        this.em = em;
        this.sides = sides;
        this.roles = roles;
        this.access = access;
    }

    public List<ListDef> lists() {
        List<ListDef> all = EnumCatalog.lists();
        if (!access.isSideScoped()) {
            return all;
        }
        return all.stream().filter(ListDef::sideSpecific).toList();
    }

    public ListDef requireList(String key) {
        return EnumCatalog.find(key).orElseThrow(() -> new NotFoundException("The list was not found."));
    }

    @Transactional(readOnly = true)
    public List<EnumMutable> list(ListDef list) {
        requireSideScopedListAccess(list);
        List<EnumMutable> all = rows(list.type());
        if (!access.isSideScoped() || !list.sideSpecific()) {
            return all;
        }
        Long own = access.administeredSideId();
        return all.stream().filter(row -> own != null && own.equals(row.getSideId())).toList();
    }

    /**
     * Active choices. LRV types are limited to the caller's roles unless the caller manages enums;
     * a type with no allowed roles is hidden from non-managers.
     */
    @Transactional(readOnly = true)
    public List<EnumMutable> choices(ListDef list, Long sideId, Collection<Long> callerRoleIds, boolean manageEnums) {
        Long requiredSide = sideForRead(list, sideId);
        boolean filterByRole = EnumCatalog.LRV_TYPE.equals(list.key()) && !manageEnums;
        Set<Long> callerRoles = callerRoleIds == null ? Set.of() : new LinkedHashSet<>(callerRoleIds);
        List<EnumMutable> result = new ArrayList<>();
        for (EnumMutable row : rows(list.type())) {
            if (!row.isActive()) {
                continue;
            }
            if (list.sideSpecific() && !requiredSide.equals(row.getSideId())) {
                continue;
            }
            if (filterByRole && !roleAllowed(row, callerRoles)) {
                continue;
            }
            result.add(row);
        }
        return result;
    }

    @Transactional(readOnly = true)
    public EnumMutable get(ListDef list, Long id) {
        requireSideScopedListAccess(list);
        EnumMutable row = find(list, id);
        if (row == null) {
            throw new NotFoundException("The choice was not found.");
        }
        if (list.sideSpecific()) {
            access.requireSideScope(row.getSideId());
        }
        return row;
    }

    @Transactional
    public EnumMutable create(ListDef list, String label, Boolean active, Long sideId, Attrs attrs) {
        requireSideScopedListAccess(list);
        String storedLabel = requireLabel(label);
        boolean storedActive = requireActive(active);
        Long storedSide = sideForWrite(list, sideId);
        EnumMutable created = blank(list);
        applyAttrs(created, attrs == null ? Attrs.NONE : attrs);
        ensureLabelFree(list, storedLabel, null, storedSide);
        if (list.sideSpecific()) {
            created.setSideId(storedSide);
        }
        created.setLabel(storedLabel);
        created.setActive(storedActive);
        em.persist(created);
        log.info("enum.created list={} id={}", list.key(), created.getId());
        return created;
    }

    /** A side-specific choice may move to another side; its id stays the same. */
    @Transactional
    public EnumMutable update(ListDef list, Long id, String label, Boolean active, Long sideId, Attrs attrs) {
        requireSideScopedListAccess(list);
        String storedLabel = requireLabel(label);
        boolean storedActive = requireActive(active);
        Long storedSide = sideForWrite(list, sideId);
        EnumMutable existing = find(list, id);
        if (existing == null) {
            throw new NotFoundException("The choice was not found.");
        }
        if (list.sideSpecific()) {
            access.requireSideScope(existing.getSideId());
        }
        applyAttrs(existing, attrs == null ? Attrs.NONE : attrs);
        ensureLabelFree(list, storedLabel, existing.getId(), list.sideSpecific() ? storedSide : null);
        if (list.sideSpecific()) {
            existing.setSideId(storedSide);
        }
        existing.setLabel(storedLabel);
        existing.setActive(storedActive);
        log.info("enum.updated list={} id={}", list.key(), id);
        return existing;
    }

    @Transactional(readOnly = true)
    public boolean sideInUse(Long sideId) {
        if (sideId == null) {
            return false;
        }
        for (ListDef list : EnumCatalog.lists()) {
            if (!list.sideSpecific()) {
                continue;
            }
            for (EnumMutable row : rows(list.type())) {
                if (sideId.equals(row.getSideId())) {
                    return true;
                }
            }
        }
        return false;
    }

    @Transactional(readOnly = true)
    public String sideName(Long sideId) {
        if (sideId == null) {
            return null;
        }
        return sides.findById(sideId).map(Side::getName).orElse(null);
    }

    /** Inserts missing seed rows (matched by label). An existing row is left as the user saved it. */
    @Transactional
    public void seedMissing() {
        for (ListDef list : EnumCatalog.lists()) {
            for (Seed seed : list.seeds()) {
                Long sideId = null;
                if (list.sideSpecific()) {
                    List<Side> matches = countrySidesNamed(seed.sideName());
                    if (matches.size() != 1) {
                        log.warn("enum.seed.skipped list={} label={} reason={}", list.key(), seed.label(),
                                matches.isEmpty() ? "missing_side" : "ambiguous_side");
                        continue;
                    }
                    sideId = matches.get(0).getId();
                }
                if (labelExists(list, seed.label(), sideId)) {
                    continue;
                }
                EnumMutable created = blank(list);
                if (list.sideSpecific()) {
                    created.setSideId(sideId);
                }
                created.setLabel(seed.label());
                created.setActive(true);
                em.persist(created);
                log.info("enum.seeded list={} label={}", list.key(), seed.label());
            }
        }
    }

    private boolean labelExists(ListDef list, String label, Long sideId) {
        String wanted = label.trim().toLowerCase(Locale.ROOT);
        for (EnumMutable row : rows(list.type())) {
            if (list.sideSpecific() && !Objects.equals(sideId, row.getSideId())) {
                continue;
            }
            if (wanted.equals(row.getLabel().trim().toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private List<Side> countrySidesNamed(String name) {
        return sides.findByName(name).stream()
                .filter(side -> SideService.KIND_SIDE.equals(side.getKind()))
                .toList();
    }

    private boolean roleAllowed(EnumMutable row, Set<Long> callerRoles) {
        if (!(row instanceof LrvType type) || type.getAllowedRoleIds() == null) {
            return false;
        }
        for (Long roleId : type.getAllowedRoleIds()) {
            if (callerRoles.contains(roleId)) {
                return true;
            }
        }
        return false;
    }

    private void applyAttrs(EnumMutable row, Attrs attrs) {
        if (row instanceof LrvType type) {
            // Null (omitted) = every role, so inline "Add…" from a dropdown is usable immediately.
            // An explicit empty list still means no role may use the type.
            if (attrs.allowedRoleIds() == null) {
                type.setAllowedRoleIds(allRoleIds());
            } else {
                type.setAllowedRoleIds(checkedRoleIds(attrs.allowedRoleIds()));
            }
        } else if (row instanceof LrvBase base) {
            base.setLatitude(requireCoordinate("latitude", attrs.latitude(), 90));
            base.setLongitude(requireCoordinate("longitude", attrs.longitude(), 180));
        }
    }

    private List<Long> allRoleIds() {
        return roles.findAll().stream().map(role -> role.getId()).filter(Objects::nonNull).toList();
    }

    private List<Long> checkedRoleIds(List<Long> roleIds) {
        Set<Long> unique = new LinkedHashSet<>(roleIds == null ? List.of() : roleIds);
        if (unique.contains(null)) {
            throw invalid(Map.of("allowedRoleIds", "Role ids cannot be empty."));
        }
        if (!unique.isEmpty() && roles.findAllById(unique).size() != unique.size()) {
            throw invalid(Map.of("allowedRoleIds", "One or more roles were not found."));
        }
        return new ArrayList<>(unique);
    }

    private double requireCoordinate(String field, Double value, int limit) {
        if (value == null || value.isNaN() || value.isInfinite()) {
            throw invalid(Map.of(field, "Enter a number."));
        }
        if (value < -limit || value > limit) {
            throw invalid(Map.of(field, "Enter a value from -" + limit + " to " + limit + "."));
        }
        return value;
    }

    private Long sideForRead(ListDef list, Long sideId) {
        if (list.sideSpecific()) {
            if (sideId == null) {
                throw invalid(Map.of("sideId", "Choose a side."));
            }
            return sideId;
        }
        if (sideId != null) {
            throw invalid(Map.of("sideId", "This list does not use a side."));
        }
        return null;
    }

    private Long sideForWrite(ListDef list, Long sideId) {
        if (!list.sideSpecific()) {
            if (sideId != null) {
                throw invalid(Map.of("sideId", "This list does not use a side."));
            }
            return null;
        }
        if (sideId == null) {
            throw invalid(Map.of("sideId", "Choose a side."));
        }
        Side side = sides.findById(sideId).orElse(null);
        if (side == null) {
            throw invalid(Map.of("sideId", "The side was not found."));
        }
        if (!SideService.KIND_SIDE.equals(side.getKind())) {
            throw invalid(Map.of("sideId", "Choose a side."));
        }
        access.requireSideScope(side.getId());
        return side.getId();
    }

    /** Side Apex may only manage side-specific enum lists for the side they administer. */
    private void requireSideScopedListAccess(ListDef list) {
        if (access.isSideScoped() && !list.sideSpecific()) {
            throw new ForbiddenException("Side Apex can only manage side-specific lists.");
        }
    }

    /** {@code selfId} is the row being edited, or null on create. Side lists compare labels within one side. */
    private void ensureLabelFree(ListDef list, String label, Long selfId, Long sideId) {
        String wanted = label.toLowerCase(Locale.ROOT);
        for (EnumMutable row : rows(list.type())) {
            if (selfId != null && selfId.equals(row.getId())) {
                continue;
            }
            if (list.sideSpecific() && !Objects.equals(sideId, row.getSideId())) {
                continue;
            }
            if (wanted.equals(row.getLabel().trim().toLowerCase(Locale.ROOT))) {
                throw new ConflictException("A choice with this label already exists.");
            }
        }
    }

    /**
     * True when the choice exists, is active, and belongs to {@code sideId} on a side list.
     * Used by Standard Data catalogue validation; it does not apply Manage-enums list access.
     */
    @Transactional(readOnly = true)
    public boolean choiceUsable(String listKey, Long id, Long sideId) {
        ListDef list = EnumCatalog.find(listKey).orElse(null);
        if (list == null || id == null) {
            return false;
        }
        EnumMutable row = find(list, id);
        if (row == null || !row.isActive()) {
            return false;
        }
        if (list.sideSpecific() && (sideId == null || !sideId.equals(row.getSideId()))) {
            return false;
        }
        return true;
    }

    private EnumMutable find(ListDef list, Long id) {
        if (id == null) {
            return null;
        }
        return em.find(list.type(), id);
    }

    private String requireLabel(String label) {
        if (label == null || label.trim().isEmpty()) {
            throw invalid(Map.of("label", "Enter a label."));
        }
        String stored = label.trim();
        if (stored.length() > 120) {
            throw invalid(Map.of("label", "Use at most 120 characters."));
        }
        for (int i = 0; i < stored.length(); i++) {
            if (Character.isISOControl(stored.charAt(i))) {
                throw invalid(Map.of("label", "Use plain text."));
            }
        }
        return stored;
    }

    private boolean requireActive(Boolean active) {
        if (active == null) {
            throw invalid(Map.of("active", "Choose whether this choice is available."));
        }
        return active;
    }

    private BadRequestException invalid(Map<String, String> fields) {
        return new BadRequestException("The request is not valid.", new LinkedHashMap<>(fields));
    }

    private EnumMutable blank(ListDef list) {
        try {
            return list.type().getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("Could not create a choice for " + list.key(), ex);
        }
    }

    /** Always label A to Z, ignoring case; id breaks ties. */
    @SuppressWarnings("unchecked")
    private List<EnumMutable> rows(Class<? extends EnumMutable> type) {
        CriteriaBuilder cb = em.getCriteriaBuilder();
        CriteriaQuery<EnumMutable> query = (CriteriaQuery<EnumMutable>) cb.createQuery(type);
        Root<EnumMutable> root = (Root<EnumMutable>) query.from(type);
        query.select(root);
        query.orderBy(cb.asc(cb.lower(root.get("label"))), cb.asc(root.get("id")));
        return em.createQuery(query).getResultList();
    }
}
