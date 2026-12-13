package com.gis.warplan.realtime;

import java.security.Principal;

import com.gis.warplan.security.UserPrincipal;

public record StompUser(UserPrincipal principal) implements Principal {

    @Override
    public String getName() {
        return String.valueOf(principal.userId());
    }
}
