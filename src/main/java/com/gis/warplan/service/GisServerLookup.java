package com.gis.warplan.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.gis.warplan.domain.GisServer;
import com.gis.warplan.repository.GisServerRepository;
import com.gis.warplan.web.NotFoundException;

@Service
public class GisServerLookup {

    private final GisServerRepository servers;

    public GisServerLookup(GisServerRepository servers) {
        this.servers = servers;
    }

    @Transactional(readOnly = true)
    public GisServer server(Long id) {
        return servers.findById(id).orElseThrow(() -> new NotFoundException("GIS server not found."));
    }
}
