package com.gis.warplan.web;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.gis.warplan.service.CatalogueListService;

/** Paged standard-data catalogues. Access matches reading that side's standard ORBAT. */
@RestController
@RequestMapping("/api/v1/sides/{sideId}/catalogues")
public class CatalogueListController {

    private final CatalogueListService catalogues;

    public CatalogueListController(CatalogueListService catalogues) {
        this.catalogues = catalogues;
    }

    @GetMapping("/{book}/{catalogue}")
    public CataloguePageResponse page(
            @PathVariable Long sideId,
            @PathVariable String book,
            @PathVariable String catalogue,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String service,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return catalogues.page(sideId, book, catalogue, q, service, page, size);
    }
}
