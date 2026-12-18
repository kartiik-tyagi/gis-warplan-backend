package com.gis.warplan.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.gis.warplan.domain.AppUser;
import com.gis.warplan.domain.FunctionalityCodes;
import com.gis.warplan.domain.Functionality;
import com.gis.warplan.domain.RoleCodes;
import com.gis.warplan.domain.RoleEntity;
import com.gis.warplan.domain.StandardOrbat;
import com.gis.warplan.domain.UserSession;
import com.gis.warplan.repository.AppUserRepository;
import com.gis.warplan.repository.FunctionalityRepository;
import com.gis.warplan.repository.RoleRepository;
import com.gis.warplan.repository.StandardOrbatRepository;
import com.gis.warplan.repository.SideRepository;
import com.gis.warplan.repository.UserSessionRepository;
import com.gis.warplan.security.UserPrincipal;
import com.gis.warplan.realtime.Audience;
import com.gis.warplan.realtime.DomainEventPublisher;
import com.gis.warplan.realtime.RealtimeEventTypes;
import com.gis.warplan.web.BadRequestException;
import com.gis.warplan.web.ConflictException;
import com.gis.warplan.web.ForbiddenException;
import com.gis.warplan.web.NotFoundException;

@Service
public class UserService {

    private final AppUserRepository users;
    private final RoleRepository roles;
    private final FunctionalityRepository functionalities;
    private final StandardOrbatRepository standardOrbats;
    private final SideRepository sides;
    private final UserSessionRepository sessions;
    private final PasswordEncoder passwordEncoder;
    private final ThemeAllotmentService allotment;
    private final AccessService access;
    private final AuditService audit;
    private final ActivationService activation;
    private final DomainEventPublisher realtime;
    private final IconService icons;

    public UserService(AppUserRepository users, RoleRepository roles, FunctionalityRepository functionalities,
            StandardOrbatRepository standardOrbats, SideRepository sides, UserSessionRepository sessions,
            PasswordEncoder passwordEncoder, ThemeAllotmentService allotment, AccessService access, AuditService audit,
            ActivationService activation, DomainEventPublisher realtime, IconService icons) {
        this.users = users;
        this.roles = roles;
        this.functionalities = functionalities;
        this.standardOrbats = standardOrbats;
        this.sides = sides;
        this.sessions = sessions;
        this.passwordEncoder = passwordEncoder;
        this.allotment = allotment;
        this.access = access;
        this.audit = audit;
        this.activation = activation;
        this.realtime = realtime;
        this.icons = icons;
    }

    @Transactional
    public List<AppUser> list() {
        access.requireFunctionality(FunctionalityCodes.MANAGE_USERS);
        Visibility visibility = visibility();
        List<AppUser> visible = users.findAll(Sort.by(Sort.Order.asc("name").ignoreCase())).stream().filter(visibility::sees).toList();
        visible.forEach(this::ensureMarkedSide);
        return visible;
    }

    @Transactional
    public AppUser get(Long id) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_USERS);
        AppUser user = find(id);
        if (!visibility().sees(user)) {
            throw new ForbiddenException("You can only manage users of the side you administer.");
        }
        ensureMarkedSide(user);
        return user;
    }

    /**
     * Traditional account, not tied to an ORBAT node. A home side is optional; without one the account needs
     * its own exclusive theme. With a side, an empty theme means the user inherits that side.
     */
    @Transactional
    public AppUser create(String name, String password, List<Long> roleIds, Long administeredSideId, Long themeId,
            String iconPath) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_USERS);
        String trimmed = name.trim();
        if (ThemeAllotmentService.APEX_NAME.equals(trimmed)) {
            throw new ConflictException("APEX already exists.");
        }
        if (users.findByName(trimmed).isPresent()) {
            throw new ConflictException("A user with this name already exists.");
        }
        Long sideId = administeredSideId;
        if (access.isSideScoped()) {
            Long own = access.administeredSideId();
            if (sideId != null && !own.equals(sideId)) {
                throw new ForbiddenException("You can only create users for the side you administer.");
            }
            sideId = own;
        } else if (sideId != null && !sides.existsById(sideId)) {
            throw new BadRequestException("Side " + sideId + " does not exist.");
        }
        if (themeId != null) {
            allotment.requireAllottableToUser(themeId, null);
        } else if (sideId == null) {
            throw new BadRequestException("A user without a side needs a theme.");
        } else if (sides.findById(sideId).map(side -> side.getThemeId() == null).orElse(true)) {
            throw new BadRequestException("That side has no theme to inherit.");
        }
        List<Long> checked = assignableRoles(roleIds);
        AppUser user = new AppUser();
        user.setName(trimmed);
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setRoleIds(checked);
        user.setActive(true);
        user.setAdministeredSideId(sideId);
        user.setThemeId(themeId);
        user.setIconPath(checkedIcon(iconPath));
        AppUser saved = users.save(user);
        audit.record("CREATE", "AppUser", saved.getId(), "User " + saved.getName() + " created",
                Map.of("administeredSideId", String.valueOf(sideId), "themeId", String.valueOf(themeId)));
        return saved;
    }

    @Transactional
    public AppUser patch(Long id, String name, String password, List<Long> roleIds, Boolean active,
            Long administeredSideId, Long themeId, Boolean clearTheme, String iconPath, Boolean clearIcon) {
        access.requireFunctionality(FunctionalityCodes.MANAGE_USERS);
        UserPrincipal caller = access.requirePrincipal();
        AppUser user = find(id);
        if (!visibility().sees(user)) {
            throw new ForbiddenException("You can only manage users of the side you administer.");
        }
        if (!access.isAdministrator() && access.isAdministrator(user)) {
            throw new ForbiddenException("Only an administrator can change an administrator.");
        }
        Map<String, Object> changed = new LinkedHashMap<>();
        boolean revoke = false;
        if (name != null) {
            String trimmed = name.trim();
            if (trimmed.isEmpty()) {
                throw new BadRequestException("Name cannot be blank.");
            }
            users.findByName(trimmed).filter(other -> !other.getId().equals(id)).ifPresent(other -> {
                throw new ConflictException("A user with this name already exists.");
            });
            user.setName(trimmed);
            changed.put("name", trimmed);
        }
        if (password != null) {
            user.setPasswordHash(passwordEncoder.encode(password));
            changed.put("password", "changed");
            revoke = true;
        }
        if (roleIds != null) {
            List<Long> checked = assignableRoles(roleIds);
            boolean keepsAdmin = checked.contains(adminRoleId());
            if (!keepsAdmin && access.isAdministrator(user)) {
                requireAnotherAdministrator(user);
            }
            user.setRoleIds(checked);
            changed.put("roleIds", checked);
            revoke = true;
        }
        if (active != null && active != user.isActive()) {
            if (user.getStandardNodeId() != null) {
                throw new ConflictException("This account follows the active game. Change it from the playing ORBAT.");
            }
            if (!active) {
                if (caller.userId().equals(id)) {
                    throw new ConflictException("You cannot deactivate your own account.");
                }
                if (access.isAdministrator(user)) {
                    requireAnotherAdministrator(user);
                }
                revoke = true;
            }
            user.setActive(active);
            changed.put("active", active);
        }
        if (user.getStandardNodeId() != null) {
            Long bound = markedSideId(user);
            if (administeredSideId != null && bound != null && !bound.equals(administeredSideId)) {
                throw new ConflictException("This account belongs to the side of its ORBAT node. Unmark the user before changing the side.");
            }
            if (bound != null && !bound.equals(user.getAdministeredSideId())) {
                user.setAdministeredSideId(bound);
                changed.put("administeredSideId", bound);
            }
        } else if (administeredSideId != null) {
            if (!access.isAdministrator()) {
                throw new ForbiddenException("Only an administrator can assign the administered side.");
            }
            if (!sides.existsById(administeredSideId)) {
                throw new BadRequestException("Side " + administeredSideId + " does not exist.");
            }
            user.setAdministeredSideId(administeredSideId);
            changed.put("administeredSideId", administeredSideId);
        }
        if (Boolean.TRUE.equals(clearTheme) && themeId != null) {
            throw new BadRequestException("Clear the theme or allot a new one.");
        }
        if (Boolean.TRUE.equals(clearTheme)) {
            allotment.clearOverride(user);
            changed.put("themeId", null);
        } else if (themeId != null) {
            allotment.requireAllottableToUser(themeId, user.getId());
            user.setThemeId(themeId);
            changed.put("themeId", themeId);
        }
        applyIcon(user, iconPath, clearIcon, changed);
        AppUser saved = users.save(user);
        if (revoke) {
            revokeSessions(saved.getId());
        }
        audit.record("UPDATE", "AppUser", saved.getId(), "User " + saved.getName() + " updated", changed);
        return saved;
    }

    @Transactional
    public AppUser chooseTheme(Long themeId) {
        access.requireFunctionality(FunctionalityCodes.CHOOSE_THEME);
        AppUser user = find(access.requirePrincipal().userId());
        if (!allotment.isApex(user)) {
            throw new ForbiddenException("Only APEX chooses the login theme. Other accounts inherit a side theme or receive an override from user management.");
        }
        allotment.requireAllottableToUser(themeId, user.getId());
        user.setThemeId(themeId);
        AppUser saved = users.save(user);
        audit.record("UPDATE", "AppUser", saved.getId(), "User " + saved.getName() + " chose a theme",
                Map.of("themeId", themeId));
        return saved;
    }

    @Transactional
    public AppUser markFromNode(Long standardOrbatId, String standardNodeId, String name, String password,
            List<Long> roleIds, Long themeId, String iconPath) {
        access.requireFunctionality(FunctionalityCodes.MARK_AS_USER);
        StandardOrbat orbat = standardOrbats.findById(standardOrbatId)
                .orElseThrow(() -> new NotFoundException("Standard ORBAT not found."));
        access.requireSideScope(orbat.getSideId());
        boolean nodeExists = OrbatSupport.nodesOf(orbat.getOrbatJson()).stream()
                .anyMatch(node -> standardNodeId.equals(node.get("id")));
        if (!nodeExists) {
            throw new NotFoundException("The node does not exist in this ORBAT.");
        }
        for (AppUser linked : users.findByStandardNodeIdIsNotNull()) {
            if (standardNodeId.equals(linked.getStandardNodeId())) {
                throw new ConflictException("The node is already marked as user " + linked.getName() + ".");
            }
        }
        String trimmed = name.trim();
        if (ThemeAllotmentService.APEX_NAME.equals(trimmed) || users.findByName(trimmed).isPresent()) {
            throw new ConflictException("A user with this name already exists.");
        }
        if (themeId != null) {
            allotment.requireAllottableToUser(themeId, null);
        }
        List<Long> checked = assignableRoles(roleIds);
        AppUser user = new AppUser();
        user.setName(trimmed);
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setRoleIds(checked);
        user.setActive(false);
        user.setStandardOrbatId(standardOrbatId);
        user.setStandardNodeId(standardNodeId);
        user.setAdministeredSideId(orbat.getSideId());
        user.setThemeId(themeId);
        user.setIconPath(checkedIcon(iconPath));
        AppUser saved = users.save(user);
        audit.record("MARK_USER", "AppUser", saved.getId(), "Node " + standardNodeId + " marked as user " + trimmed,
                Map.of("standardOrbatId", standardOrbatId, "standardNodeId", standardNodeId,
                        "administeredSideId", String.valueOf(orbat.getSideId()), "roleIds", checked));
        activation.reconcile();
        return saved;
    }

    @Transactional(readOnly = true)
    public List<AppUser> listMarked(Long standardOrbatId) {
        markedOrbat(standardOrbatId);
        return users.findByStandardOrbatIdOrderByNameAsc(standardOrbatId);
    }

    @Transactional(readOnly = true)
    public AppUser marked(Long standardOrbatId, String standardNodeId) {
        markedOrbat(standardOrbatId);
        return users.findByStandardOrbatIdAndStandardNodeId(standardOrbatId, standardNodeId)
                .orElseThrow(() -> new NotFoundException("This node is not marked as a user."));
    }

    /**
     * Changes the account bound to a standard node. The node binding and the exercise active flag stay put.
     * An empty password keeps the current one.
     */
    @Transactional
    public AppUser updateMarked(Long standardOrbatId, String standardNodeId, String name, String password,
            List<Long> roleIds, Long themeId, Boolean clearTheme, String iconPath, Boolean clearIcon) {
        StandardOrbat orbat = markedOrbat(standardOrbatId);
        AppUser user = users.findByStandardOrbatIdAndStandardNodeId(standardOrbatId, standardNodeId)
                .orElseThrow(() -> new NotFoundException("This node is not marked as a user."));
        if (Boolean.TRUE.equals(clearTheme) && themeId != null) {
            throw new BadRequestException("Clear the theme or allot a new one.");
        }
        String trimmed = name.trim();
        if (trimmed.isEmpty()) {
            throw new BadRequestException("Name cannot be blank.");
        }
        if (ThemeAllotmentService.APEX_NAME.equals(trimmed) || users.findByName(trimmed)
                .filter(other -> !other.getId().equals(user.getId())).isPresent()) {
            throw new ConflictException("A user with this name already exists.");
        }
        boolean revoke = false;
        user.setName(trimmed);
        if (orbat.getSideId() != null) {
            user.setAdministeredSideId(orbat.getSideId());
        }
        if (password != null && !password.isBlank()) {
            user.setPasswordHash(passwordEncoder.encode(password));
            revoke = true;
        }
        List<Long> checked = assignableRoles(roleIds);
        List<Long> previousRoles = user.getRoleIds() == null ? List.of() : user.getRoleIds();
        if (!new java.util.HashSet<>(previousRoles).equals(new java.util.HashSet<>(checked))) {
            revoke = true;
        }
        user.setRoleIds(checked);
        if (Boolean.TRUE.equals(clearTheme)) {
            allotment.clearOverride(user);
        } else if (themeId != null) {
            allotment.requireAllottableToUser(themeId, user.getId());
            user.setThemeId(themeId);
        }
        applyIcon(user, iconPath, clearIcon, null);
        AppUser saved = users.save(user);
        if (revoke) {
            revokeSessions(saved.getId());
        }
        audit.record("UPDATE", "AppUser", saved.getId(), "Marked user " + saved.getName() + " updated",
                Map.of("standardOrbatId", standardOrbatId, "standardNodeId", standardNodeId, "roleIds", checked));
        return saved;
    }

    private StandardOrbat markedOrbat(Long standardOrbatId) {
        access.requireFunctionality(FunctionalityCodes.MARK_AS_USER);
        StandardOrbat orbat = standardOrbats.findById(standardOrbatId)
                .orElseThrow(() -> new NotFoundException("Standard ORBAT not found."));
        access.requireSideScope(orbat.getSideId());
        return orbat;
    }

    private AppUser find(Long id) {
        return users.findById(id).orElseThrow(() -> new NotFoundException("User not found."));
    }

    /** A blank path means no avatar. A chosen path must be a symbol already in the asset store. */
    private String checkedIcon(String iconPath) {
        if (iconPath == null || iconPath.isBlank()) {
            return null;
        }
        String path = iconPath.trim();
        try {
            icons.read(path);
        } catch (RuntimeException exception) {
            throw new BadRequestException("Choose a symbol from asset management.");
        }
        return path;
    }

    private void applyIcon(AppUser user, String iconPath, Boolean clearIcon, Map<String, Object> changed) {
        if (Boolean.TRUE.equals(clearIcon) && iconPath != null && !iconPath.isBlank()) {
            throw new BadRequestException("Clear the symbol or choose a new one.");
        }
        if (Boolean.TRUE.equals(clearIcon)) {
            user.setIconPath(null);
            if (changed != null) {
                changed.put("iconPath", null);
            }
            return;
        }
        if (iconPath != null) {
            String next = checkedIcon(iconPath);
            user.setIconPath(next);
            if (changed != null) {
                changed.put("iconPath", next);
            }
        }
    }

    /** A marked account administers the side of its standard ORBAT, until the node is unmarked. */
    public void ensureMarkedSide(AppUser user) {
        Long sideId = markedSideId(user);
        if (sideId == null || sideId.equals(user.getAdministeredSideId())) {
            return;
        }
        user.setAdministeredSideId(sideId);
        users.save(user);
    }

    private Long markedSideId(AppUser user) {
        if (user.getStandardNodeId() == null || user.getStandardOrbatId() == null) {
            return null;
        }
        return standardOrbats.findById(user.getStandardOrbatId()).map(StandardOrbat::getSideId).orElse(null);
    }

    /**
     * Roles must exist. Anyone but an administrator is also barred from handing out the administrator role
     * or any functionality they do not hold themselves.
     */
    private List<Long> assignableRoles(List<Long> roleIds) {
        Set<Long> unique = new LinkedHashSet<>(roleIds == null ? List.of() : roleIds);
        if (unique.isEmpty() || unique.contains(null)) {
            throw new BadRequestException("At least one valid role is required.");
        }
        List<RoleEntity> found = roles.findAllById(unique);
        if (found.size() != unique.size()) {
            throw new BadRequestException("One or more roleIds do not exist.");
        }
        if (!access.isAdministrator()) {
            UserPrincipal caller = access.requirePrincipal();
            for (RoleEntity role : found) {
                if (RoleCodes.ADMINISTRATOR.equals(role.getCode())) {
                    throw new ForbiddenException("Only an administrator can assign the administrator role.");
                }
                if (RoleCodes.SIDE_ADMINISTRATOR.equals(role.getCode())) {
                    throw new ForbiddenException("Only an administrator can assign the Side Apex role.");
                }
                List<Long> functionalityIds = role.getFunctionalityIds() == null ? List.of() : role.getFunctionalityIds();
                for (Functionality functionality : functionalities.findAllById(functionalityIds)) {
                    if (!caller.hasFunctionality(functionality.getCode())) {
                        throw new ForbiddenException("You cannot assign a role with functionalities you do not hold.");
                    }
                }
            }
        }
        return new ArrayList<>(unique);
    }

    private Long adminRoleId() {
        return roles.findByCode(RoleCodes.ADMINISTRATOR).map(RoleEntity::getId).orElse(-1L);
    }

    private void requireAnotherAdministrator(AppUser leaving) {
        Long adminRole = adminRoleId();
        boolean other = users.findAll().stream()
                .anyMatch(user -> !user.getId().equals(leaving.getId()) && user.isActive()
                        && user.getRoleIds() != null && user.getRoleIds().contains(adminRole));
        if (!other) {
            throw new ConflictException("At least one active administrator must remain.");
        }
    }

    private void revokeSessions(Long userId) {
        Instant now = Instant.now();
        boolean any = false;
        for (UserSession session : sessions.findByUserId(userId)) {
            if (session.getRevokedAt() == null) {
                session.setRevokedAt(now);
                sessions.save(session);
                any = true;
            }
        }
        if (any) {
            realtime.emit(RealtimeEventTypes.SESSION_REVOKED, "AppUser", userId, null, null, null,
                    "Your session was ended.", Map.of(), Audience.user(userId));
        }
    }

    private Visibility visibility() {
        if (!access.isSideScoped()) {
            return user -> true;
        }
        Long own = access.administeredSideId();
        Map<Long, Long> orbatSides = new HashMap<>();
        standardOrbats.findAll().forEach(orbat -> orbatSides.put(orbat.getId(), orbat.getSideId()));
        return user -> own != null && (own.equals(user.getAdministeredSideId())
                || (user.getStandardOrbatId() != null && own.equals(orbatSides.get(user.getStandardOrbatId()))));
    }

    private interface Visibility {
        boolean sees(AppUser user);
    }
}
