package com.gis.warplan.service;

import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.gis.warplan.domain.AppUser;
import com.gis.warplan.domain.FunctionalityCodes;
import com.gis.warplan.repository.AppUserRepository;
import com.gis.warplan.web.NotFoundException;

/** Narrow exercise document lists for view-only roles (e.g. COSC). */
@Service
public class ExerciseReadScopeService {

    private final AccessService access;
    private final AppUserRepository users;
    private final TheatreScopeService theatres;

    public ExerciseReadScopeService(AccessService access, AppUserRepository users, TheatreScopeService theatres) {
        this.access = access;
        this.users = users;
        this.theatres = theatres;
    }

    /**
     * When present, RM directives and national aims should be limited to this country side.
     * Empty means no extra filter (managers and administrators).
     */
    @Transactional(readOnly = true)
    public Optional<Long> sideFilterForReads() {
        if (access.isAdministrator()) {
            return Optional.empty();
        }
        if (access.hasFunctionality(FunctionalityCodes.MANAGE_RM_DIRECTIVES)
                || access.hasFunctionality(FunctionalityCodes.MANAGE_NATIONAL_AIM)) {
            if (access.isSideScoped()) {
                return Optional.ofNullable(access.administeredSideId());
            }
            return Optional.empty();
        }
        if (access.hasFunctionality(FunctionalityCodes.VIEW_RM_DIRECTIVES)
                || access.hasFunctionality(FunctionalityCodes.VIEW_NATIONAL_AIM)) {
            Long userId = access.requirePrincipal().userId();
            AppUser user = users.findById(userId).orElseThrow(() -> new NotFoundException("User not found."));
            return Optional.ofNullable(theatres.homeSideOfMarkedSeat(user));
        }
        return Optional.empty();
    }
}