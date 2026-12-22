package com.gis.warplan.service.geoserver;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Thin GeoServer REST client. All calls use Basic Auth; passwords never leave the server.
 */
@Component
public class GeoServerRestClient {

    private static final Duration TIMEOUT = Duration.ofSeconds(60);
    private static final Duration UPLOAD_TIMEOUT = Duration.ofMinutes(30);

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final ObjectMapper mapper;

    public GeoServerRestClient(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public record Connection(String restUrl, String username, String password) {
        String authHeader() {
            String token = Base64.getEncoder()
                    .encodeToString((nullToEmpty(username) + ":" + nullToEmpty(password)).getBytes(StandardCharsets.UTF_8));
            return "Basic " + token;
        }

        String base() {
            String url = restUrl == null ? "" : restUrl.trim();
            while (url.endsWith("/")) {
                url = url.substring(0, url.length() - 1);
            }
            return url;
        }
    }

    public Map<String, Object> aboutVersion(Connection connection) {
        JsonNode node = getJson(connection, "/about/version");
        return mapper.convertValue(node, Map.class);
    }

    public List<String> listWorkspaces(Connection connection) {
        JsonNode root = getJson(connection, "/workspaces.json");
        return names(root.path("workspaces").path("workspace"), "name");
    }

    public void ensureWorkspace(Connection connection, String workspace) {
        if (workspace == null || workspace.isBlank()) {
            throw new GeoServerException("Workspace is required.", 400);
        }
        if (listWorkspaces(connection).stream().anyMatch(workspace::equalsIgnoreCase)) {
            return;
        }
        String body = "{\"workspace\":{\"name\":\"" + escape(workspace) + "\"}}";
        exchange(connection, "POST", "/workspaces", "application/json", body.getBytes(StandardCharsets.UTF_8), 201);
    }

    public List<String> listLayers(Connection connection) {
        JsonNode root = getJson(connection, "/layers.json");
        return names(root.path("layers").path("layer"), "name");
    }

    public List<String> listStyles(Connection connection) {
        JsonNode root = getJson(connection, "/styles.json");
        return names(root.path("styles").path("style"), "name");
    }

    public List<String> listDatastores(Connection connection, String workspace) {
        JsonNode root = getJson(connection, "/workspaces/" + enc(workspace) + "/datastores.json");
        return names(root.path("dataStores").path("dataStore"), "name");
    }

    public List<String> listLayerGroups(Connection connection) {
        JsonNode root = getJson(connection, "/layergroups.json");
        return names(root.path("layerGroups").path("layerGroup"), "name");
    }

    public List<String> listLayerGroups(Connection connection, String workspace) {
        if (workspace == null || workspace.isBlank()) {
            return listLayerGroups(connection);
        }
        JsonNode root = getJson(connection, "/workspaces/" + enc(workspace) + "/layergroups.json");
        return names(root.path("layerGroups").path("layerGroup"), "name");
    }

    public Map<String, Object> getLayerGroup(Connection connection, String workspace, String name) {
        String path = workspace == null || workspace.isBlank()
                ? "/layergroups/" + enc(name) + ".json"
                : "/workspaces/" + enc(workspace) + "/layergroups/" + enc(name) + ".json";
        JsonNode root = getJson(connection, path);
        JsonNode group = root.path("layerGroup");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("name", text(group, "name"));
        result.put("mode", text(group, "mode"));
        result.put("title", text(group, "title"));
        List<String> layers = new ArrayList<>();
        List<Map<String, String>> publishables = new ArrayList<>();
        List<String> styles = new ArrayList<>();
        JsonNode published = group.path("publishables").path("published");
        if (published.isArray()) {
            for (JsonNode item : published) {
                addPublished(item, layers, publishables);
            }
        } else if (published.isObject()) {
            addPublished(published, layers, publishables);
        }
        JsonNode styleNode = group.path("styles").path("style");
        if (styleNode.isArray()) {
            for (JsonNode item : styleNode) {
                styles.add(item.isTextual() ? item.asText() : text(item, "name"));
            }
        } else if (styleNode.isObject() || styleNode.isTextual()) {
            styles.add(styleNode.isTextual() ? styleNode.asText() : text(styleNode, "name"));
        }
        result.put("layers", layers);
        result.put("publishables", publishables);
        result.put("styles", styles);
        return result;
    }

    private static void addPublished(JsonNode item, List<String> layers, List<Map<String, String>> publishables) {
        String memberName = text(item, "name");
        if (memberName.isBlank()) {
            return;
        }
        String type = text(item, "@type");
        if (type.isBlank()) {
            type = text(item, "type");
        }
        if (type.isBlank()) {
            type = "layer";
        }
        layers.add(memberName);
        Map<String, String> row = new LinkedHashMap<>();
        row.put("name", memberName);
        row.put("type", type);
        publishables.add(row);
    }

    public void putStyleSld(Connection connection, String workspace, String styleName, String sldXml) {
        ensureWorkspace(connection, workspace);
        String existsPath = "/workspaces/" + enc(workspace) + "/styles/" + enc(styleName) + ".json";
        boolean exists = exists(connection, existsPath);
        if (!exists) {
            String create = "{\"style\":{\"name\":\"" + escape(styleName) + "\",\"filename\":\"" + escape(styleName)
                    + ".sld\"}}";
            exchange(connection, "POST", "/workspaces/" + enc(workspace) + "/styles", "application/json",
                    create.getBytes(StandardCharsets.UTF_8), 201);
        }
        exchange(connection, "PUT", "/workspaces/" + enc(workspace) + "/styles/" + enc(styleName),
                "application/vnd.ogc.sld+xml", sldXml.getBytes(StandardCharsets.UTF_8), 200);
    }

    public void setLayerDefaultStyle(Connection connection, String workspace, String layerName, String styleName) {
        String qualified = layerName.contains(":") ? layerName : workspace + ":" + layerName;
        String shortName = qualified.contains(":") ? qualified.substring(qualified.indexOf(':') + 1) : qualified;
        String body = "{\"layer\":{\"defaultStyle\":{\"name\":\"" + escape(styleName) + "\"}}}";
        exchange(connection, "PUT", "/layers/" + enc(qualified) + ".json", "application/json",
                body.getBytes(StandardCharsets.UTF_8), 200);
        // Some GeoServer installs prefer workspace-scoped path
        if (!exists(connection, "/layers/" + enc(qualified) + ".json")) {
            exchange(connection, "PUT", "/workspaces/" + enc(workspace) + "/layers/" + enc(shortName) + ".json",
                    "application/json", body.getBytes(StandardCharsets.UTF_8), 200);
        }
    }

    public void uploadShapefileZip(Connection connection, String workspace, String storeName, Path zipFile,
            boolean configureAll) throws IOException {
        ensureWorkspace(connection, workspace);
        String configure = configureAll ? "all" : "first";
        String path = "/workspaces/" + enc(workspace) + "/datastores/" + enc(storeName) + "/file.shp?configure="
                + configure;
        exchangeFile(connection, "PUT", path, "application/zip", zipFile, 201, 200);
    }

    public void uploadGeoJson(Connection connection, String workspace, String storeName, Path geoJsonFile)
            throws IOException {
        ensureWorkspace(connection, workspace);
        String path = "/workspaces/" + enc(workspace) + "/datastores/" + enc(storeName)
                + "/file.geojson?configure=first";
        exchangeFile(connection, "PUT", path, "application/json", geoJsonFile, 201, 200);
    }

    public void uploadGeoTiff(Connection connection, String workspace, String storeName, Path tiffFile)
            throws IOException {
        ensureWorkspace(connection, workspace);
        String path = "/workspaces/" + enc(workspace) + "/coveragestores/" + enc(storeName)
                + "/file.geotiff?configure=first";
        exchangeFile(connection, "PUT", path, "image/tiff", tiffFile, 201, 200);
    }

    /**
     * Publish a DTED cell (.dt0 / .dt1 / .dt2) via GeoServer coverage store.
     * Requires the DTED coverage format on the GeoServer instance.
     */
    public void uploadDted(Connection connection, String workspace, String storeName, Path dtedFile)
            throws IOException {
        ensureWorkspace(connection, workspace);
        String path = "/workspaces/" + enc(workspace) + "/coveragestores/" + enc(storeName)
                + "/file.dted?configure=first";
        exchangeFile(connection, "PUT", path, "application/octet-stream", dtedFile, 201, 200);
    }

    public void ensurePostgisDatastore(Connection connection, String workspace, String storeName, String host, int port,
            String database, String schema, String user, String password) {
        ensureWorkspace(connection, workspace);
        String body = """
                {"dataStore":{"name":"%s","connectionParameters":{"entry":[
                {"@key":"host","$":"%s"},
                {"@key":"port","$":"%d"},
                {"@key":"database","$":"%s"},
                {"@key":"schema","$":"%s"},
                {"@key":"user","$":"%s"},
                {"@key":"passwd","$":"%s"},
                {"@key":"dbtype","$":"postgis"}
                ]}}}
                """.formatted(escape(storeName), escape(host), port, escape(database), escape(schema == null ? "public" : schema),
                escape(user), escape(password));
        if (listDatastores(connection, workspace).stream().anyMatch(storeName::equalsIgnoreCase)) {
            exchange(connection, "PUT", "/workspaces/" + enc(workspace) + "/datastores/" + enc(storeName),
                    "application/json", body.getBytes(StandardCharsets.UTF_8), 200);
            return;
        }
        exchange(connection, "POST", "/workspaces/" + enc(workspace) + "/datastores", "application/json",
                body.getBytes(StandardCharsets.UTF_8), 201);
    }

    public List<String> listAvailableFeatureTypes(Connection connection, String workspace, String storeName) {
        JsonNode root = getJson(connection, "/workspaces/" + enc(workspace) + "/datastores/" + enc(storeName)
                + "/featuretypes.json?list=available");
        List<String> out = new ArrayList<>();
        JsonNode list = root.path("list").path("string");
        if (list.isArray()) {
            list.forEach(n -> out.add(n.asText()));
        } else if (list.isTextual()) {
            out.add(list.asText());
        }
        out.sort(String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    public void publishFeatureType(Connection connection, String workspace, String storeName, String typeName,
            String srs) {
        String body = "{\"featureType\":{\"name\":\"" + escape(typeName) + "\",\"enabled\":true,\"srs\":\""
                + escape(srs == null || srs.isBlank() ? "EPSG:4326" : srs) + "\"}}";
        exchange(connection, "POST", "/workspaces/" + enc(workspace) + "/datastores/" + enc(storeName) + "/featuretypes",
                "application/json", body.getBytes(StandardCharsets.UTF_8), 201);
    }

    public void createOrUpdateLayerGroup(Connection connection, String workspace, String groupName, List<String> layers,
            List<String> styles) {
        ensureWorkspace(connection, workspace);
        StringBuilder layerXml = new StringBuilder();
        for (String layer : layers) {
            // Prefer unqualified names inside a workspace-scoped layer group.
            String local = layer.contains(":") ? layer.substring(layer.indexOf(':') + 1) : layer;
            layerXml.append("<layer>").append(escapeXml(local)).append("</layer>");
        }
        StringBuilder styleXml = new StringBuilder();
        for (int i = 0; i < layers.size(); i++) {
            String style = styles != null && i < styles.size() && styles.get(i) != null && !styles.get(i).isBlank()
                    ? styles.get(i)
                    : "";
            styleXml.append("<style>").append(escapeXml(style)).append("</style>");
        }
        String path = "/workspaces/" + enc(workspace) + "/layergroups";
        boolean exists = listLayerGroups(connection, workspace).stream().anyMatch(groupName::equalsIgnoreCase);
        if (exists) {
            // GeoServer catalog blows up with "Unable to move X.xml to X.xml" if <name> is sent on PUT.
            String updateXml = "<layerGroup><mode>SINGLE</mode><layers>" + layerXml + "</layers><styles>"
                    + styleXml + "</styles></layerGroup>";
            try {
                exchange(connection, "PUT", path + "/" + enc(groupName), "text/xml",
                        updateXml.getBytes(StandardCharsets.UTF_8), 200);
            } catch (GeoServerException ex) {
                String message = ex.getMessage() == null ? "" : ex.getMessage();
            if (ex.getStatus() == 500 && message.contains("Unable to move")) {
                throw new GeoServerException(
                        "GeoServer already has this group and refused to update its members. The GeoServer group was left unchanged.",
                        409);
            }
            throw ex;
            }
        } else {
            String createXml = "<layerGroup><name>" + escapeXml(groupName) + "</name><mode>SINGLE</mode><layers>"
                    + layerXml + "</layers><styles>" + styleXml + "</styles></layerGroup>";
            exchange(connection, "POST", path, "text/xml", createXml.getBytes(StandardCharsets.UTF_8), 201);
        }
    }

    public boolean layerExists(Connection connection, String qualifiedName) {
        return exists(connection, "/layers/" + enc(qualifiedName) + ".json");
    }

    /** Layer document plus its feature type or coverage. Empty map when GeoServer has no such layer. */
    public Map<String, Object> layerDocument(Connection connection, String qualifiedName) {
        JsonNode layer = getJson(connection, "/layers/" + enc(qualifiedName) + ".json").path("layer");
        if (!layer.isObject()) {
            throw new GeoServerException("GeoServer has no layer " + qualifiedName + ".", 404);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("name", text(layer, "name"));
        result.put("type", text(layer, "type"));
        result.put("defaultStyle", text(layer.path("defaultStyle"), "name"));
        List<String> styleNames = new ArrayList<>();
        JsonNode styles = layer.path("styles").path("style");
        if (styles.isArray()) {
            for (JsonNode style : styles) {
                String name = style.isTextual() ? style.asText() : text(style, "name");
                if (!name.isBlank()) {
                    styleNames.add(name);
                }
            }
        } else if (styles.isObject()) {
            String name = text(styles, "name");
            if (!name.isBlank()) {
                styleNames.add(name);
            }
        }
        result.put("styles", styleNames);
        String resourcePath = resourceJsonPath(connection, qualifiedName);
        JsonNode resource = getJson(connection, resourcePath);
        boolean coverage = resourcePath.contains("/coverages/");
        JsonNode body = coverage ? resource.path("coverage") : resource.path("featureType");
        result.put("coverage", coverage);
        result.put("title", text(body, "title"));
        result.put("abstract", text(body, "abstract"));
        result.put("nativeCrs", firstText(body, "srs", "nativeCRS"));
        JsonNode box = body.path("latLonBoundingBox");
        if (box.isObject() && box.path("minx").isNumber()) {
            result.put("west", box.path("minx").asDouble());
            result.put("south", box.path("miny").asDouble());
            result.put("east", box.path("maxx").asDouble());
            result.put("north", box.path("maxy").asDouble());
        }
        List<Map<String, String>> attributes = new ArrayList<>();
        JsonNode attributeNode = body.path("attributes").path("attribute");
        if (attributeNode.isArray()) {
            for (JsonNode attribute : attributeNode) {
                Map<String, String> row = new LinkedHashMap<>();
                row.put("name", text(attribute, "name"));
                row.put("type", text(attribute, "binding"));
                attributes.add(row);
            }
        } else if (attributeNode.isObject()) {
            Map<String, String> row = new LinkedHashMap<>();
            row.put("name", text(attributeNode, "name"));
            row.put("type", text(attributeNode, "binding"));
            attributes.add(row);
        }
        JsonNode dimensions = body.path("dimensions").path("coverageDimension");
        if (dimensions.isArray()) {
            for (JsonNode dimension : dimensions) {
                Map<String, String> row = new LinkedHashMap<>();
                row.put("name", text(dimension, "name"));
                row.put("type", text(dimension.path("dimensionType"), "name"));
                attributes.add(row);
            }
        }
        result.put("attributes", attributes);
        JsonNode grid = body.path("grid");
        if (grid.isObject()) {
            JsonNode low = grid.path("range").path("low");
            JsonNode high = grid.path("range").path("high");
            JsonNode transform = grid.path("transform");
            if (low.isTextual() || low.isArray()) {
                // Resolution is taken from the transform scale when GeoServer reports it.
            }
            if (transform.isObject() && transform.path("scaleX").isNumber()) {
                result.put("scaleX", Math.abs(transform.path("scaleX").asDouble()));
                result.put("scaleY", Math.abs(transform.path("scaleY").asDouble()));
            }
            result.put("gridLow", low.toString());
            result.put("gridHigh", high.toString());
        }
        return result;
    }

    public List<String> listFeatureTypes(Connection connection, String workspace, String storeName) {
        JsonNode root = getJson(connection, "/workspaces/" + enc(workspace) + "/datastores/" + enc(storeName)
                + "/featuretypes.json");
        return names(root.path("featureTypes").path("featureType"), "name");
    }

    public void renameFeatureType(Connection connection, String workspace, String storeName, String currentName,
            String targetName) {
        String body = "{\"featureType\":{\"name\":\"" + escape(targetName) + "\"}}";
        exchange(connection, "PUT", "/workspaces/" + enc(workspace) + "/datastores/" + enc(storeName) + "/featuretypes/"
                + enc(currentName), "application/json", body.getBytes(StandardCharsets.UTF_8), 200);
    }

    /** True when GeoServer stores this layer as a raster coverage rather than a vector feature type. */
    public boolean isCoverage(Connection connection, String qualifiedName) {
        String path = resourceJsonPath(connection, qualifiedName);
        return path.contains("/coverages/");
    }

    /**
     * Lat/lon box from the layer's feature type or coverage. Empty when GeoServer has none.
     */
    public double[] latLonBounds(Connection connection, String qualifiedName) {
        String path = resourceJsonPath(connection, qualifiedName);
        JsonNode body = getJson(connection, path);
        JsonNode box = body.path("featureType").path("latLonBoundingBox");
        if (!box.isObject()) {
            box = body.path("coverage").path("latLonBoundingBox");
        }
        if (!box.isObject() || box.path("minx").isMissingNode()) {
            throw new GeoServerException("GeoServer did not return an extent for " + qualifiedName + ".", 404);
        }
        return new double[] {
                box.path("minx").asDouble(),
                box.path("miny").asDouble(),
                box.path("maxx").asDouble(),
                box.path("maxy").asDouble()
        };
    }

    /**
     * One place where a vector feature sits. Used for footprint marks when zoomed out.
     */
    public record FeaturePlace(double lon, double lat, double west, double south, double east, double north) {
    }

    /**
     * Sample feature places from WFS GeoJSON. Raster layers or empty responses return an empty list.
     * Dense layers are thinned to {@code maxMarks} so the map stays readable.
     */
    public List<FeaturePlace> featurePlaces(Connection connection, String wfsUrl, String typeName, int fetchLimit,
            int maxMarks) {
        if (wfsUrl == null || wfsUrl.isBlank() || typeName == null || typeName.isBlank()) {
            return List.of();
        }
        int limit = Math.max(1, Math.min(fetchLimit, 1000));
        int keep = Math.max(1, Math.min(maxMarks, 200));
        String base = wfsUrl.trim();
        String join = base.contains("?") ? "&" : "?";
        String url = base + join + "service=WFS&version=1.1.0&request=GetFeature&typeName=" + enc(typeName.trim())
                + "&outputFormat=" + enc("application/json") + "&srsName=EPSG:4326&maxFeatures=" + limit;
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url)).timeout(TIMEOUT)
                    .header("Accept", "application/json").GET();
            if (connection != null && connection.username() != null && !connection.username().isBlank()) {
                builder.header("Authorization", connection.authHeader());
            }
            HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                return List.of();
            }
            JsonNode root = mapper.readTree(response.body() == null ? "{}" : response.body());
            JsonNode features = root.path("features");
            if (!features.isArray() || features.isEmpty()) {
                return List.of();
            }
            List<FeaturePlace> places = new ArrayList<>();
            for (JsonNode feature : features) {
                FeaturePlace place = placeFromFeature(feature);
                if (place != null) {
                    places.add(place);
                }
            }
            return thinPlaces(places, keep);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return List.of();
        } catch (Exception ex) {
            return List.of();
        }
    }

    private static FeaturePlace placeFromFeature(JsonNode feature) {
        if (feature == null || !feature.isObject()) {
            return null;
        }
        double[] box = bboxFromNode(feature.path("bbox"));
        if (box == null) {
            box = bboxFromGeometry(feature.path("geometry"));
        }
        if (box == null) {
            return null;
        }
        double west = box[0];
        double south = box[1];
        double east = box[2];
        double north = box[3];
        if (!(west <= east) || !(south <= north)) {
            return null;
        }
        return new FeaturePlace((west + east) / 2.0, (south + north) / 2.0, west, south, east, north);
    }

    private static double[] bboxFromNode(JsonNode bbox) {
        if (bbox == null || !bbox.isArray() || bbox.size() < 4) {
            return null;
        }
        double a = bbox.get(0).asDouble(Double.NaN);
        double b = bbox.get(1).asDouble(Double.NaN);
        double c = bbox.get(2).asDouble(Double.NaN);
        double d = bbox.get(3).asDouble(Double.NaN);
        if (!Double.isFinite(a) || !Double.isFinite(b) || !Double.isFinite(c) || !Double.isFinite(d)) {
            return null;
        }
        return new double[] { Math.min(a, c), Math.min(b, d), Math.max(a, c), Math.max(b, d) };
    }

    private static double[] bboxFromGeometry(JsonNode geometry) {
        if (geometry == null || !geometry.isObject()) {
            return null;
        }
        String type = text(geometry, "type");
        JsonNode coordinates = geometry.path("coordinates");
        if ("GeometryCollection".equalsIgnoreCase(type)) {
            double[] union = null;
            for (JsonNode part : geometry.path("geometries")) {
                union = unionBox(union, bboxFromGeometry(part));
            }
            return union;
        }
        return bboxFromCoordinates(coordinates);
    }

    private static double[] bboxFromCoordinates(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        if (node.isNumber()) {
            return null;
        }
        if (node.isArray() && node.size() >= 2 && node.get(0).isNumber() && node.get(1).isNumber()) {
            double lon = node.get(0).asDouble();
            double lat = node.get(1).asDouble();
            if (!Double.isFinite(lon) || !Double.isFinite(lat)) {
                return null;
            }
            return new double[] { lon, lat, lon, lat };
        }
        if (!node.isArray()) {
            return null;
        }
        double[] union = null;
        for (JsonNode child : node) {
            union = unionBox(union, bboxFromCoordinates(child));
        }
        return union;
    }

    private static double[] unionBox(double[] a, double[] b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        return new double[] {
                Math.min(a[0], b[0]), Math.min(a[1], b[1]), Math.max(a[2], b[2]), Math.max(a[3], b[3])
        };
    }

    /** Keep one place per grid cell when there are too many features to mark individually. */
    static List<FeaturePlace> thinPlaces(List<FeaturePlace> places, int maxMarks) {
        if (places == null || places.isEmpty() || places.size() <= maxMarks) {
            return places == null ? List.of() : places;
        }
        double west = places.get(0).west();
        double south = places.get(0).south();
        double east = places.get(0).east();
        double north = places.get(0).north();
        for (FeaturePlace place : places) {
            west = Math.min(west, place.west());
            south = Math.min(south, place.south());
            east = Math.max(east, place.east());
            north = Math.max(north, place.north());
        }
        int cols = Math.max(1, (int) Math.ceil(Math.sqrt(maxMarks)));
        double width = Math.max(east - west, 1e-9);
        double height = Math.max(north - south, 1e-9);
        Map<String, FeaturePlace> cells = new LinkedHashMap<>();
        for (FeaturePlace place : places) {
            int col = Math.min(cols - 1, (int) ((place.lon() - west) / width * cols));
            int row = Math.min(cols - 1, (int) ((place.lat() - south) / height * cols));
            String key = col + ":" + row;
            FeaturePlace existing = cells.get(key);
            if (existing == null) {
                cells.put(key, place);
            } else {
                cells.put(key, new FeaturePlace(
                        (existing.lon() + place.lon()) / 2.0,
                        (existing.lat() + place.lat()) / 2.0,
                        Math.min(existing.west(), place.west()),
                        Math.min(existing.south(), place.south()),
                        Math.max(existing.east(), place.east()),
                        Math.max(existing.north(), place.north())));
            }
        }
        return new ArrayList<>(cells.values());
    }

    /**
     * GeoServer keeps two boxes: native (the layer CRS) and lat/lon (EPSG:4326).
     * SKIP leaves them alone. DATA asks GeoServer to measure the file.
     * CRS fills the declared CRS area. MANUAL writes the numbers the user typed.
     */
    public void applyBoundingBoxes(Connection connection, String qualifiedName, String policy, String crs,
            ManualBounds manual) {
        String mode = policy == null ? "SKIP" : policy.trim().toUpperCase(Locale.ROOT);
        if (mode.isBlank() || "SKIP".equals(mode)) {
            return;
        }
        String resource = resourceJsonPath(connection, qualifiedName);
        boolean coverage = resource.contains("/coverages/");
        String bare = resource.endsWith(".json") ? resource.substring(0, resource.length() - ".json".length()) : resource;
        String kind = coverage ? "coverage" : "featureType";
        if ("DATA".equals(mode)) {
            String body = "{\"" + kind + "\":{\"enabled\":true}}";
            exchange(connection, "PUT", bare + "?recalculate=nativebbox,latlonbbox", "application/json",
                    body.getBytes(StandardCharsets.UTF_8), 200, 201);
            return;
        }
        if ("CRS".equals(mode)) {
            double[] box = crsEnvelope(crs);
            if (box == null) {
                throw new GeoServerException(
                        "Bounding boxes are set to From CRS bounds, but Default CRS is not EPSG:4326 or EPSG:3857. "
                                + "Set Default CRS to one of those, choose Enter values, or choose Skip.",
                        400);
            }
            writeBoxes(connection, bare, kind, crs.trim().toUpperCase(Locale.ROOT), box[0], box[1], box[2], box[3],
                    -180, -90, 180, 90);
            return;
        }
        if ("MANUAL".equals(mode)) {
            if (manual == null) {
                throw new GeoServerException(
                        "Bounding boxes are set to Enter values, but the eight numbers were not sent.", 400);
            }
            String code = crs == null || crs.isBlank() ? "EPSG:4326" : crs.trim().toUpperCase(Locale.ROOT);
            writeBoxes(connection, bare, kind, code, manual.nativeMinx(), manual.nativeMiny(), manual.nativeMaxx(),
                    manual.nativeMaxy(), manual.latMinx(), manual.latMiny(), manual.latMaxx(), manual.latMaxy());
            return;
        }
        throw new GeoServerException("Unknown bounding box option: " + policy, 400);
    }

    /**
     * The native and lat/lon numbers GeoServer has stored for this layer.
     */
    public String describeBounds(Connection connection, String qualifiedName) {
        String path = resourceJsonPath(connection, qualifiedName);
        JsonNode body = getJson(connection, path);
        JsonNode root = body.path("featureType");
        if (!root.isObject()) {
            root = body.path("coverage");
        }
        JsonNode nativeBox = root.path("nativeBoundingBox");
        JsonNode lat = root.path("latLonBoundingBox");
        if ((!nativeBox.isObject() || nativeBox.path("minx").isMissingNode())
                && (!lat.isObject() || lat.path("minx").isMissingNode())) {
            throw new GeoServerException("GeoServer did not return a bounding box for " + qualifiedName + ".", 404);
        }
        return "Native " + formatBox(nativeBox) + ". Lat/lon " + formatBox(lat) + ".";
    }

    private void writeBoxes(Connection connection, String bare, String kind, String nativeCrs, double nativeMinx,
            double nativeMiny, double nativeMaxx, double nativeMaxy, double latMinx, double latMiny, double latMaxx,
            double latMaxy) {
        String body = "{\"" + kind + "\":{\"srs\":\"" + escape(nativeCrs) + "\","
                + "\"nativeBoundingBox\":{\"minx\":" + plain(nativeMinx) + ",\"miny\":" + plain(nativeMiny)
                + ",\"maxx\":" + plain(nativeMaxx) + ",\"maxy\":" + plain(nativeMaxy) + ",\"crs\":\""
                + escape(nativeCrs) + "\"},"
                + "\"latLonBoundingBox\":{\"minx\":" + plain(latMinx) + ",\"miny\":" + plain(latMiny)
                + ",\"maxx\":" + plain(latMaxx) + ",\"maxy\":" + plain(latMaxy) + ",\"crs\":\"EPSG:4326\"}}}";
        exchange(connection, "PUT", bare, "application/json", body.getBytes(StandardCharsets.UTF_8), 200, 201);
    }

    public record ManualBounds(double nativeMinx, double nativeMiny, double nativeMaxx, double nativeMaxy,
            double latMinx, double latMiny, double latMaxx, double latMaxy) {
    }

    private String resourceJsonPath(Connection connection, String qualifiedName) {
        JsonNode layer = getJson(connection, "/layers/" + enc(qualifiedName) + ".json").path("layer");
        String href = text(layer.path("resource"), "href");
        if (href.isBlank()) {
            throw new GeoServerException("GeoServer has no resource for " + qualifiedName + ".", 404);
        }
        String path = href;
        int rest = href.indexOf("/rest/");
        if (rest >= 0) {
            path = href.substring(rest + "/rest".length());
        }
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        return path;
    }

    private static double[] crsEnvelope(String crs) {
        if (crs == null || crs.isBlank()) {
            return null;
        }
        String code = crs.trim().toUpperCase(Locale.ROOT);
        if ("EPSG:4326".equals(code) || "EPSG:4269".equals(code)) {
            return new double[] { -180, -90, 180, 90 };
        }
        if ("EPSG:3857".equals(code) || "EPSG:900913".equals(code)) {
            return new double[] { -20037508.342789244, -20037508.342789244, 20037508.342789244, 20037508.342789244 };
        }
        return null;
    }

    private JsonNode getJson(Connection connection, String path) {
        HttpResponse<String> response = exchange(connection, "GET", path, null, null, 200);
        try {
            return mapper.readTree(response.body() == null ? "{}" : response.body());
        } catch (IOException ex) {
            throw new GeoServerException("GeoServer returned invalid JSON for " + path, 502);
        }
    }

    private boolean exists(Connection connection, String path) {
        try {
            exchange(connection, "GET", path, null, null, 200);
            return true;
        } catch (GeoServerException ex) {
            if (ex.getStatus() == 404) {
                return false;
            }
            throw ex;
        }
    }

    private HttpResponse<String> exchange(Connection connection, String method, String path, String contentType,
            byte[] body, int... okStatuses) {
        HttpRequest.BodyPublisher publisher = body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofByteArray(body);
        return exchange(connection, method, path, contentType, publisher, TIMEOUT, okStatuses);
    }

    private HttpResponse<String> exchangeFile(Connection connection, String method, String path, String contentType,
            Path file, int... okStatuses) throws IOException {
        if (file == null || !Files.exists(file)) {
            throw new GeoServerException("Upload file is missing.", 400);
        }
        return exchange(connection, method, path, contentType, HttpRequest.BodyPublishers.ofFile(file), UPLOAD_TIMEOUT,
                okStatuses);
    }

    private HttpResponse<String> exchange(Connection connection, String method, String path, String contentType,
            HttpRequest.BodyPublisher publisher, Duration timeout, int... okStatuses) {
        if (connection == null || connection.base().isBlank()) {
            throw new GeoServerException("GeoServer REST URL is not configured.", 400);
        }
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(connection.base() + path))
                    .timeout(timeout)
                    .header("Accept", "application/json")
                    .header("Authorization", connection.authHeader())
                    .method(method, publisher);
            if (contentType != null) {
                builder.header("Content-Type", contentType);
            }
            HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            for (int ok : okStatuses) {
                if (status == ok) {
                    return response;
                }
            }
            String detail = response.body();
            if (detail != null && detail.length() > 300) {
                detail = detail.substring(0, 300);
            }
            throw new GeoServerException("GeoServer " + method + " " + path + " failed (" + status + "): "
                    + (detail == null ? "" : detail), status);
        } catch (GeoServerException ex) {
            throw ex;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new GeoServerException("GeoServer request interrupted.", 408);
        } catch (IOException ex) {
            throw new GeoServerException("Could not reach GeoServer: " + ex.getMessage(), 503);
        }
    }

    private static List<String> names(JsonNode node, String field) {
        List<String> out = new ArrayList<>();
        if (node.isArray()) {
            for (JsonNode item : node) {
                String name = text(item, field);
                if (!name.isBlank()) {
                    out.add(name);
                }
            }
        } else if (node.isObject()) {
            String name = text(node, field);
            if (!name.isBlank()) {
                out.add(name);
            }
        }
        out.sort(String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isMissingNode() || value.isNull() ? "" : value.asText("");
    }

    private static String firstText(JsonNode node, String... fields) {
        for (String field : fields) {
            String value = text(node, field);
            if (!value.isBlank()) {
                return value;
            }
        }
        return "";
    }

    private static String formatBox(JsonNode box) {
        if (!box.isObject() || box.path("minx").isMissingNode()) {
            return "not set";
        }
        String crs = text(box, "crs");
        if (crs.isBlank()) {
            crs = text(box.path("crs"), "$");
        }
        String nums = plain(box.path("minx").asDouble()) + ", " + plain(box.path("miny").asDouble()) + ", "
                + plain(box.path("maxx").asDouble()) + ", " + plain(box.path("maxy").asDouble());
        return crs.isBlank() ? nums : nums + " (" + crs + ")";
    }

    private static String plain(double value) {
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String escape(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String escapeXml(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
