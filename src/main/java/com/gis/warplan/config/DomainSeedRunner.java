package com.gis.warplan.config;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gis.warplan.domain.AppUser;
import com.gis.warplan.domain.Functionality;
import com.gis.warplan.domain.MoonPhase;
import com.gis.warplan.domain.FunctionalityCodes;
import com.gis.warplan.domain.RoleCodes;
import com.gis.warplan.domain.RoleEntity;
import com.gis.warplan.domain.Theme;
import com.gis.warplan.domain.enums.EnumEntities;
import com.gis.warplan.repository.AppUserRepository;
import com.gis.warplan.repository.FunctionalityRepository;
import com.gis.warplan.repository.MoonPhaseRepository;
import com.gis.warplan.repository.RoleRepository;
import com.gis.warplan.repository.ServiceEnumRepository;
import com.gis.warplan.repository.SideRepository;
import com.gis.warplan.repository.ThemeRepository;
import com.gis.warplan.service.IconService;

/**
 * Idempotent seed of themes, functionalities, roles, APEX and starter icons.
 * Map catalog (servers, layers, groups, view defaults) is never seeded — operators
 * configure GeoServer connections and layers after install. Existing theme rows are
 * never overwritten so user edits to configJson stay intact.
 * The ADMINISTRATOR role always receives every functionality.
 */
@Component
@Order(10)
public class DomainSeedRunner implements ApplicationRunner {

    static final String LEGACY_DEFAULT_THEME = "Default";
    static final String DEFAULT_THEME_NAME = "Blue";
    static final String APEX_USER = "APEX";
    static final String APEX_PASSWORD = "123";

    /** Pre-VIBGYOR catalog names. Unused rows are removed so the seed catalog can replace them. */
    private static final java.util.Set<String> LEGACY_CATALOG_THEMES = java.util.Set.of(
            "Pine, night", "Pine, day",
            "Amber, night", "Amber, day",
            "Cobalt, night", "Cobalt, day",
            "Copper, night", "Copper, day",
            "Crimson, night", "Crimson, day",
            "Graphite, night", "Graphite, day",
            "High contrast, night", "High contrast, day",
            "Iris, night", "Iris, day",
            "Lagoon, night", "Lagoon, day",
            "Moss, night", "Moss, day");

    private static final Logger log = LogManager.getLogger(DomainSeedRunner.class);

    private static final Map<String, String> FUNCTIONALITY_NAMES = Map.ofEntries(
            Map.entry(FunctionalityCodes.MAP_VIEW, "Map view"),
            Map.entry(FunctionalityCodes.MANAGE_MAP, "Manage map"),
            Map.entry(FunctionalityCodes.MANAGE_THEMES, "Manage themes"),
            Map.entry(FunctionalityCodes.MANAGE_SIDES, "Manage sides"),
            Map.entry(FunctionalityCodes.MANAGE_NODE_TYPES, "Manage node types"),
            Map.entry(FunctionalityCodes.MANAGE_ENUMS, "Manage enums"),
            Map.entry(FunctionalityCodes.MANAGE_ROLES, "Manage roles"),
            Map.entry(FunctionalityCodes.MANAGE_USERS, "Manage users"),
            Map.entry(FunctionalityCodes.MARK_AS_USER, "Mark as user"),
            Map.entry(FunctionalityCodes.MANAGE_STANDARD_ORBAT, "Manage standard ORBAT"),
            Map.entry(FunctionalityCodes.VIEW_ORBAT, "View ORBAT"),
            Map.entry(FunctionalityCodes.MANAGE_AIR, "Manage air"),
            Map.entry(FunctionalityCodes.MANAGE_LAND, "Manage land"),
            Map.entry(FunctionalityCodes.MANAGE_NAVAL, "Manage naval"),
            Map.entry(FunctionalityCodes.MANAGE_LRV, "Manage LRV"),
            Map.entry(FunctionalityCodes.MANAGE_RADAR, "Manage radar"),
            Map.entry(FunctionalityCodes.MANAGE_SAGW, "Manage SAGW"),
            Map.entry(FunctionalityCodes.MANAGE_UAV, "Manage UAV"),
            Map.entry(FunctionalityCodes.MANAGE_UCAV, "Manage UCAV"),
            Map.entry(FunctionalityCodes.MANAGE_PLAYING_ORBAT, "Manage playing ORBAT"),
            Map.entry(FunctionalityCodes.MANAGE_ALLIANCE, "Manage alliance"),
            Map.entry(FunctionalityCodes.MANAGE_SCENARIO, "Manage scenario"),
            Map.entry(FunctionalityCodes.MANAGE_GAME, "Manage game"),
            Map.entry(FunctionalityCodes.MANAGE_RM_DIRECTIVES, "Manage RM executive directives"),
            Map.entry(FunctionalityCodes.MANAGE_NATIONAL_AIM, "Manage national and military aim"),
            Map.entry(FunctionalityCodes.MANAGE_COSC_INSTRUCTIONS, "Manage COSC instructions"),
            Map.entry(FunctionalityCodes.VIEW_COSC_INSTRUCTIONS, "View COSC instructions"),
            Map.entry(FunctionalityCodes.MANAGE_THEATRE_INSTRUCTIONS, "Manage theatre instructions"),
            Map.entry(FunctionalityCodes.VIEW_SCENARIO, "View scenario"),
            Map.entry(FunctionalityCodes.VIEW_RM_DIRECTIVES, "View RM executive directives"),
            Map.entry(FunctionalityCodes.VIEW_NATIONAL_AIM, "View national and military aim"),
            Map.entry(FunctionalityCodes.MANAGE_VA_VP, "Manage VA/VP"),
            Map.entry(FunctionalityCodes.VIEW_VA_VP, "View VA/VP"),
            Map.entry(FunctionalityCodes.MANAGE_ICONS, "Manage assets"),
            Map.entry(FunctionalityCodes.VIEW_AUDIT, "View audit"),
            Map.entry(FunctionalityCodes.CHOOSE_THEME, "Choose theme"));

    private final ThemeRepository themes;
    private final FunctionalityRepository functionalities;
    private final RoleRepository roles;
    private final AppUserRepository users;
    private final SideRepository sides;
    private final PasswordEncoder passwordEncoder;
    private final IconService icons;
    private final MoonPhaseRepository moonPhases;
    private final ServiceEnumRepository serviceEnums;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transaction;

    public DomainSeedRunner(ThemeRepository themes, FunctionalityRepository functionalities, RoleRepository roles,
            AppUserRepository users, SideRepository sides, PasswordEncoder passwordEncoder, IconService icons,
            MoonPhaseRepository moonPhases, ServiceEnumRepository serviceEnums, ObjectMapper objectMapper,
            TransactionTemplate transaction) {
        this.themes = themes;
        this.functionalities = functionalities;
        this.roles = roles;
        this.users = users;
        this.sides = sides;
        this.passwordEncoder = passwordEncoder;
        this.icons = icons;
        this.moonPhases = moonPhases;
        this.serviceEnums = serviceEnums;
        this.objectMapper = objectMapper;
        this.transaction = transaction;
    }

    @Override
    public void run(ApplicationArguments args) {
        transaction.executeWithoutResult(status -> seed());
        icons.seedDefaults();
        log.info("Domain seed complete");
    }

    private void seed() {
        seedThemes();
        List<Long> allFunctionalityIds = seedFunctionalities();
        Map<String, Long> functionalityIds = functionalityIdsByCode();
        RoleEntity administrator = seedRole(RoleCodes.ADMINISTRATOR, "Administrator", allFunctionalityIds, true);
        seedRole(RoleCodes.SIDE_ADMINISTRATOR, "Side Apex", ids(functionalityIds,
                FunctionalityCodes.MAP_VIEW,
                FunctionalityCodes.MANAGE_SIDES,
                FunctionalityCodes.MANAGE_USERS,
                FunctionalityCodes.MARK_AS_USER,
                FunctionalityCodes.MANAGE_STANDARD_ORBAT,
                FunctionalityCodes.VIEW_ORBAT,
                FunctionalityCodes.MANAGE_AIR,
                FunctionalityCodes.MANAGE_LAND,
                FunctionalityCodes.MANAGE_NAVAL,
                FunctionalityCodes.MANAGE_LRV,
                FunctionalityCodes.MANAGE_RADAR,
                FunctionalityCodes.MANAGE_SAGW,
                FunctionalityCodes.MANAGE_UAV,
                FunctionalityCodes.MANAGE_UCAV,
                FunctionalityCodes.MANAGE_ENUMS,
                FunctionalityCodes.MANAGE_PLAYING_ORBAT,
                FunctionalityCodes.MANAGE_ALLIANCE,
                FunctionalityCodes.MANAGE_RM_DIRECTIVES,
                FunctionalityCodes.MANAGE_NATIONAL_AIM,
                FunctionalityCodes.MANAGE_VA_VP,
                FunctionalityCodes.CHOOSE_THEME), true);
        seedRole(RoleCodes.COSC, "COSC", ids(functionalityIds,
                FunctionalityCodes.MAP_VIEW,
                FunctionalityCodes.CHOOSE_THEME,
                FunctionalityCodes.VIEW_SCENARIO,
                FunctionalityCodes.VIEW_RM_DIRECTIVES,
                FunctionalityCodes.VIEW_NATIONAL_AIM,
                FunctionalityCodes.MANAGE_COSC_INSTRUCTIONS,
                FunctionalityCodes.MANAGE_VA_VP,
                FunctionalityCodes.VIEW_ORBAT), true);
        seedRole(RoleCodes.THEATRE_COMMANDER, "Theatre Commander", ids(functionalityIds,
                FunctionalityCodes.MAP_VIEW,
                FunctionalityCodes.CHOOSE_THEME,
                FunctionalityCodes.VIEW_SCENARIO,
                FunctionalityCodes.VIEW_RM_DIRECTIVES,
                FunctionalityCodes.VIEW_NATIONAL_AIM,
                FunctionalityCodes.VIEW_COSC_INSTRUCTIONS,
                FunctionalityCodes.MANAGE_THEATRE_INSTRUCTIONS,
                FunctionalityCodes.MANAGE_VA_VP,
                FunctionalityCodes.VIEW_ORBAT), true);
        ensureViewOrbatOnAllRoles(functionalityIds);
        seedApex(administrator);
        seedMoonPhases();
        seedServices();
    }

    /**
     * Seeds the force services Air / Land / Naval into {@code enum_services} if missing (matched by
     * label, case-insensitive). Node-type and unit-level service scopes reference these by id.
     * Operators may add or rename services under Enum Management; existing rows are left untouched.
     */
    private void seedServices() {
        List<EnumEntities.Service> existing = serviceEnums.findAll();
        for (String label : List.of("Air", "Land", "Naval")) {
            boolean present = existing.stream()
                    .anyMatch(row -> row.getLabel() != null && row.getLabel().trim().equalsIgnoreCase(label));
            if (present) {
                continue;
            }
            EnumEntities.Service service = new EnumEntities.Service();
            service.setLabel(label);
            service.setActive(true);
            serviceEnums.save(service);
            log.info("Seeded service {}", label);
        }
    }

    /** Every role can open ORBAT read-only; manage rights stay on Side Apex / Administrator. */
    private void ensureViewOrbatOnAllRoles(Map<String, Long> functionalityIds) {
        Long viewId = functionalityIds.get(FunctionalityCodes.VIEW_ORBAT);
        if (viewId == null) {
            return;
        }
        for (RoleEntity role : roles.findAll()) {
            List<Long> ids = role.getFunctionalityIds() == null
                    ? new ArrayList<>()
                    : new ArrayList<>(role.getFunctionalityIds());
            if (ids.contains(viewId)) {
                continue;
            }
            ids.add(viewId);
            role.setFunctionalityIds(ids);
            roles.save(role);
            log.info("Added VIEW_ORBAT to role {}", role.getCode());
        }
    }

    private void seedMoonPhases() {
        for (var phase : MoonPhaseSeed.rows()) {
            MoonPhase existing = moonPhases.findById(phase.getCode()).orElse(null);
            if (existing == null) {
                moonPhases.save(phase);
                log.info("Seeded moon phase {}", phase.getCode());
                continue;
            }
            String icon = existing.getIcon();
            if (icon == null || icon.isBlank() || icon.startsWith("<")) {
                existing.setIcon(phase.getIcon());
                moonPhases.save(existing);
                log.info("Pointed moon phase {} at icon {}", phase.getCode(), phase.getIcon());
            }
        }
    }

    private void seedThemes() {
        List<ThemeSeed> seeds = loadThemeSeeds();
        for (ThemeSeed seed : seeds) {
            if (themes.findByName(seed.name()).isPresent()) {
                continue;
            }
            Theme theme = new Theme();
            theme.setName(seed.name());
            theme.setDescription(seed.description());
            theme.setDefaultTheme(false);
            theme.setConfigJson(seed.configJson());
            themes.save(theme);
            log.info("Seeded theme {}", seed.name());
        }

        themes.findByName(DEFAULT_THEME_NAME).ifPresent(blue -> {
            Theme currentDefault = themes.findFirstByDefaultThemeTrueOrderByIdAsc().orElse(null);
            boolean legacyDefault = currentDefault != null && (LEGACY_CATALOG_THEMES.contains(currentDefault.getName())
                    || LEGACY_DEFAULT_THEME.equals(currentDefault.getName()));
            if (currentDefault == null || legacyDefault) {
                if (currentDefault != null && !currentDefault.getId().equals(blue.getId())) {
                    currentDefault.setDefaultTheme(false);
                    themes.save(currentDefault);
                }
                if (!blue.isDefaultTheme()) {
                    blue.setDefaultTheme(true);
                    themes.save(blue);
                    log.info("Marked {} as default theme", DEFAULT_THEME_NAME);
                }
            }
            users.findByName(APEX_USER).ifPresent(apex -> {
                if (apex.getThemeId() == null) {
                    return;
                }
                Theme held = themes.findById(apex.getThemeId()).orElse(null);
                if (held != null && LEGACY_CATALOG_THEMES.contains(held.getName())) {
                    apex.setThemeId(blue.getId());
                    users.save(apex);
                    log.info("Moved APEX from legacy theme {} to {}", held.getName(), DEFAULT_THEME_NAME);
                }
            });
        });

        removeUnusedLegacyTheme(LEGACY_DEFAULT_THEME);
        for (String name : LEGACY_CATALOG_THEMES) {
            removeUnusedLegacyTheme(name);
        }
    }

    private void removeUnusedLegacyTheme(String name) {
        themes.findByName(name).ifPresent(legacy -> {
            Long id = legacy.getId();
            if (users.countByThemeId(id) == 0 && sides.countByThemeId(id) == 0) {
                themes.delete(legacy);
                log.info("Removed unused legacy theme {}", name);
            }
        });
    }

    private List<ThemeSeed> loadThemeSeeds() {
        try (InputStream in = new ClassPathResource("seed/themes.json").getInputStream()) {
            return objectMapper.readValue(in, new TypeReference<List<ThemeSeed>>() {
            });
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to load seed/themes.json", ex);
        }
    }

    private List<Long> seedFunctionalities() {
        List<Long> ids = new ArrayList<>();
        for (String code : FunctionalityCodes.ALL) {
            Functionality functionality = functionalities.findByCode(code).orElseGet(() -> {
                Functionality created = new Functionality();
                created.setCode(code);
                created.setName(FUNCTIONALITY_NAMES.getOrDefault(code, code));
                return functionalities.save(created);
            });
            String expected = FUNCTIONALITY_NAMES.get(code);
            if (expected != null && !expected.equals(functionality.getName())) {
                functionality.setName(expected);
                functionality = functionalities.save(functionality);
            }
            ids.add(functionality.getId());
        }
        return ids;
    }

    private Map<String, Long> functionalityIdsByCode() {
        Map<String, Long> result = new java.util.HashMap<>();
        functionalities.findAll().forEach(functionality -> result.put(functionality.getCode(), functionality.getId()));
        return result;
    }

    private static List<Long> ids(Map<String, Long> byCode, String... codes) {
        List<Long> ids = new ArrayList<>();
        for (String code : codes) {
            ids.add(byCode.get(code));
        }
        return ids;
    }

    private RoleEntity seedRole(String code, String name, List<Long> functionalityIds, boolean refresh) {
        RoleEntity role = roles.findByCode(code).orElse(null);
        if (role == null) {
            role = new RoleEntity();
            role.setCode(code);
            role.setName(name);
            role.setStandard(true);
            role.setFunctionalityIds(new ArrayList<>(functionalityIds));
            return roles.save(role);
        }
        boolean changed = false;
        if (!role.isStandard()) {
            role.setStandard(true);
            changed = true;
        }
        if (!name.equals(role.getName())) {
            role.setName(name);
            changed = true;
        }
        if (refresh && !functionalityIds.equals(role.getFunctionalityIds())) {
            role.setFunctionalityIds(new ArrayList<>(functionalityIds));
            changed = true;
        }
        return changed ? roles.save(role) : role;
    }

    private void seedApex(RoleEntity administrator) {
        if (users.findByName(APEX_USER).isPresent()) {
            return;
        }
        AppUser apex = new AppUser();
        apex.setName(APEX_USER);
        apex.setPasswordHash(passwordEncoder.encode(APEX_PASSWORD));
        apex.setActive(true);
        apex.setRoleIds(new ArrayList<>(List.of(administrator.getId())));
        users.save(apex);
    }

    public record ThemeSeed(String name, String description, boolean defaultTheme, Map<String, Object> configJson) {
    }
}
