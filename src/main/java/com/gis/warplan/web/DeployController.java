package com.gis.warplan.web;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.gis.warplan.service.DeployCoverageService;
import com.gis.warplan.service.DeployCoverageService.CoverageRequest;

@RestController
@RequestMapping("/api/v1/deploy")
public class DeployController {

    private final DeployCoverageService coverage;

    public DeployController(DeployCoverageService coverage) {
        this.coverage = coverage;
    }

    @GetMapping("/catalogues")
    public Map<String, Object> catalogues(@RequestParam("sideId") Long sideId) {
        return coverage.catalogues(sideId);
    }

    @PostMapping("/coverage")
    public Map<String, Object> coverage(@RequestBody CoverageRequest request) {
        return coverage.preview(request);
    }
}
