package com.gis.warplan.service.geoserver;

import java.net.URI;
import java.util.Locale;

import com.gis.warplan.domain.GisServer;

/**
 * Builds the WMS, WMTS, WFS, and WCS addresses that can serve one layer.
 * A global GeoServer address serves qualified names from every workspace.
 * A workspace address serves only that workspace.
 */
public final class GeoServerServiceAddresses {

    private GeoServerServiceAddresses() {
    }

    public record Resolved(String wmsUrl, String wmtsUrl, String wfsUrl, String wcsUrl, String layerName,
            String workspace) {
    }

    public static Resolved resolve(GisServer server, String qualifiedName) {
        String name = qualifiedName == null ? "" : qualifiedName.trim();
        String workspace = workspaceOf(name);
        String base = geoserverBase(server);
        String wms = serviceUrl(server == null ? null : server.getWmsUrl(), base, workspace, "wms");
        String wmts = wmtsUrl(server, base);
        String wfs = serviceUrl(server == null ? null : server.getWfsUrl(), base, workspace, "wfs");
        String wcs = wcsUrl(wms, base);
        return new Resolved(wms, wmts, wfs, wcs, name, workspace);
    }

    public static String workspaceOf(String qualifiedName) {
        if (qualifiedName == null) {
            return null;
        }
        int split = qualifiedName.indexOf(':');
        if (split <= 0) {
            return null;
        }
        return qualifiedName.substring(0, split);
    }

    public static String shortName(String qualifiedName) {
        if (qualifiedName == null) {
            return "";
        }
        int split = qualifiedName.indexOf(':');
        return split >= 0 ? qualifiedName.substring(split + 1) : qualifiedName;
    }

    static String geoserverBase(GisServer server) {
        if (server == null) {
            return "";
        }
        for (String candidate : new String[] { server.getWmsUrl(), server.getRestUrl(), server.getWfsUrl(),
                server.getWmtsUrl() }) {
            String base = baseOf(candidate);
            if (!base.isBlank()) {
                return base;
            }
        }
        return "";
    }

    static String baseOf(String url) {
        if (url == null || url.isBlank()) {
            return "";
        }
        String trimmed = url.trim();
        int query = trimmed.indexOf('?');
        if (query >= 0) {
            trimmed = trimmed.substring(0, query);
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        int geoserver = lower.indexOf("/geoserver");
        if (geoserver >= 0) {
            return trimmed.substring(0, geoserver + "/geoserver".length());
        }
        return "";
    }

    private static String serviceUrl(String configured, String base, String workspace, String service) {
        String global = base.isBlank() ? stripQuery(configured) : base + "/" + service;
        if (configured == null || configured.isBlank()) {
            return global;
        }
        String configuredWorkspace = workspaceInUrl(configured, service);
        if (configuredWorkspace == null) {
            return stripQuery(configured);
        }
        if (workspace != null && configuredWorkspace.equalsIgnoreCase(workspace)) {
            return stripQuery(configured);
        }
        return global.isBlank() ? stripQuery(configured) : global;
    }

    private static String wmtsUrl(GisServer server, String base) {
        String configured = server == null ? null : server.getWmtsUrl();
        if (configured != null && !configured.isBlank()) {
            String workspace = workspaceInUrl(configured, "wmts");
            if (workspace == null) {
                return stripQuery(configured);
            }
        }
        if (!base.isBlank()) {
            return base + "/gwc/service/wmts";
        }
        return configured == null ? "" : stripQuery(configured);
    }

    private static String wcsUrl(String wmsUrl, String base) {
        if (wmsUrl != null && !wmsUrl.isBlank()) {
            String lower = wmsUrl.toLowerCase(Locale.ROOT);
            int wms = lower.lastIndexOf("/wms");
            if (wms >= 0) {
                return wmsUrl.substring(0, wms) + "/wcs" + wmsUrl.substring(wms + 4);
            }
        }
        return base.isBlank() ? "" : base + "/wcs";
    }

    /** Workspace segment in /geoserver/{workspace}/wms, or null for a global service. */
    static String workspaceInUrl(String url, String service) {
        if (url == null || url.isBlank()) {
            return null;
        }
        try {
            String path = URI.create(stripQuery(url)).getPath();
            if (path == null) {
                return null;
            }
            String[] parts = path.split("/");
            for (int i = 0; i < parts.length - 1; i++) {
                if ("geoserver".equalsIgnoreCase(parts[i]) && i + 2 < parts.length
                        && service.equalsIgnoreCase(parts[i + 2])) {
                    String workspace = parts[i + 1];
                    if (!workspace.isBlank() && !"gwc".equalsIgnoreCase(workspace) && !"ows".equalsIgnoreCase(workspace)) {
                        return workspace;
                    }
                }
            }
        } catch (IllegalArgumentException ignored) {
            return null;
        }
        return null;
    }

    private static String stripQuery(String url) {
        if (url == null) {
            return "";
        }
        String trimmed = url.trim();
        int query = trimmed.indexOf('?');
        return query >= 0 ? trimmed.substring(0, query) : trimmed;
    }
}
