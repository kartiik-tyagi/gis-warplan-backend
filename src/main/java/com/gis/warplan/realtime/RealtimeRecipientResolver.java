package com.gis.warplan.realtime;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.gis.warplan.domain.AppUser;
import com.gis.warplan.domain.FunctionalityCodes;
import com.gis.warplan.domain.PlayingOrbat;
import com.gis.warplan.domain.UserSession;
import com.gis.warplan.repository.AppUserRepository;
import com.gis.warplan.repository.PlayingOrbatRepository;
import com.gis.warplan.repository.UserSessionRepository;
import com.gis.warplan.service.AccessService;

@Service
public class RealtimeRecipientResolver {

    private static final List<String> STANDARD_ORBAT_CODES;

    static {
        List<String> codes = new ArrayList<>();
        codes.add(FunctionalityCodes.MANAGE_STANDARD_ORBAT);
        codes.add(FunctionalityCodes.MARK_AS_USER);
        codes.add(FunctionalityCodes.MANAGE_PLAYING_ORBAT);
        codes.add(FunctionalityCodes.MANAGE_ALLIANCE);
        codes.add(FunctionalityCodes.MANAGE_USERS);
        codes.addAll(FunctionalityCodes.STANDARD_DATA_BOOKS);
        STANDARD_ORBAT_CODES = List.copyOf(codes);
    }

    private final UserSessionRepository sessions;
    private final AppUserRepository users;
    private final PlayingOrbatRepository playingOrbats;
    private final AccessService access;

    public RealtimeRecipientResolver(UserSessionRepository sessions, AppUserRepository users,
            PlayingOrbatRepository playingOrbats, AccessService access) {
        this.sessions = sessions;
        this.users = users;
        this.playingOrbats = playingOrbats;
        this.access = access;
    }

    @Transactional(readOnly = true)
    public Set<Long> recipients(DomainEvent event) {
        Audience audience = event.audience();
        if (audience == null) {
            return Set.of();
        }
        return switch (audience.kind()) {
            case USER_IDS -> new LinkedHashSet<>(audience.userIds() == null ? List.of() : audience.userIds());
            case ALL_AUTHENTICATED -> activeUserIds();
            case PLAYING_ORBAT -> playingOrbatViewers(audience.playingOrbatId(), audience.sideId());
            case SITUATION -> situationViewers(audience.playingOrbatId());
            case STANDARD_ORBAT -> standardOrbatViewers(audience.sideId());
            case MAP -> usersWithAny(FunctionalityCodes.MAP_VIEW, FunctionalityCodes.MANAGE_MAP);
            case PUBLISH -> usersWithAny(FunctionalityCodes.MANAGE_MAP);
        };
    }

    private Set<Long> playingOrbatViewers(Long playingOrbatId, Long sideId) {
        Set<Long> ids = new LinkedHashSet<>();
        Long resolvedSide = sideId;
        if (resolvedSide == null && playingOrbatId != null) {
            resolvedSide = playingOrbats.findById(playingOrbatId).map(PlayingOrbat::getSideId).orElse(null);
        }
        for (Long userId : activeUserIds()) {
            AppUser user = users.findById(userId).orElse(null);
            if (user == null) {
                continue;
            }
            if (access.isAdministrator(user)) {
                ids.add(userId);
                continue;
            }
            List<String> codes = access.resolveFunctionalityCodes(user);
            if (codes.contains(FunctionalityCodes.MANAGE_PLAYING_ORBAT)
                    || codes.contains(FunctionalityCodes.MANAGE_ALLIANCE)) {
                if (access.isSideApex(user)) {
                    Long administered = user.getAdministeredSideId();
                    if (administered != null && administered.equals(resolvedSide)) {
                        ids.add(userId);
                    }
                } else {
                    ids.add(userId);
                }
                continue;
            }
            if (playingOrbatId != null && playingOrbatId.equals(user.getPlayingOrbatId())) {
                ids.add(userId);
            }
        }
        return ids;
    }

    private Set<Long> situationViewers(Long playingOrbatId) {
        Set<Long> ids = new LinkedHashSet<>();
        for (Long userId : activeUserIds()) {
            AppUser user = users.findById(userId).orElse(null);
            if (user == null) {
                continue;
            }
            if (access.isAdministrator(user)) {
                ids.add(userId);
                continue;
            }
            if (playingOrbatId != null && playingOrbatId.equals(user.getPlayingOrbatId())) {
                ids.add(userId);
            }
        }
        return ids;
    }

    private Set<Long> standardOrbatViewers(Long sideId) {
        Set<Long> ids = new LinkedHashSet<>();
        for (Long userId : activeUserIds()) {
            AppUser user = users.findById(userId).orElse(null);
            if (user == null) {
                continue;
            }
            if (access.isAdministrator(user)) {
                ids.add(userId);
                continue;
            }
            if (access.isSideApex(user) && (sideId == null || !sideId.equals(user.getAdministeredSideId()))) {
                continue;
            }
            List<String> codes = access.resolveFunctionalityCodes(user);
            boolean allowed = false;
            for (String code : STANDARD_ORBAT_CODES) {
                if (codes.contains(code)) {
                    allowed = true;
                    break;
                }
            }
            if (allowed) {
                ids.add(userId);
            }
        }
        return ids;
    }

    private Set<Long> usersWithAny(String... functionalities) {
        Set<Long> ids = new LinkedHashSet<>();
        for (Long userId : activeUserIds()) {
            AppUser user = users.findById(userId).orElse(null);
            if (user == null) {
                continue;
            }
            if (access.isAdministrator(user)) {
                ids.add(userId);
                continue;
            }
            List<String> codes = access.resolveFunctionalityCodes(user);
            for (String code : functionalities) {
                if (codes.contains(code)) {
                    ids.add(userId);
                    break;
                }
            }
        }
        return ids;
    }

    private Set<Long> activeUserIds() {
        Instant now = Instant.now();
        Set<Long> ids = new LinkedHashSet<>();
        for (UserSession session : sessions.findByRevokedAtIsNullAndExpiresAtAfter(now)) {
            if (session.getUserId() != null) {
                ids.add(session.getUserId());
            }
        }
        return ids;
    }
}
