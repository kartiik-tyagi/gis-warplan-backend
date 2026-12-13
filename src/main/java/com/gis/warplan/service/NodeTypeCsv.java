package com.gis.warplan.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gis.warplan.domain.NodeType;
import com.gis.warplan.web.BadRequestException;

/**
 * Round-trip CSV for node types. Columns:
 * {@code code,name,description,icon_path,root,parents,fields_json}.
 * Parents are pipe-separated codes. {@code fields_json} is the attribute list
 * {@link NodeTypeRules} already stores. Import is add-and-update only.
 */
public final class NodeTypeCsv {

    public static final List<String> HEADER = List.of(
            "code", "name", "description", "icon_path", "root", "parents", "fields_json");
    public static final int MAX_ROWS = 500;
    private static final int MAX_ERRORS = 48;
    private static final Pattern CODE = Pattern.compile("^[A-Z][A-Z0-9_]*$");
    private static final TypeReference<List<Map<String, Object>>> FIELD_LIST = new TypeReference<>() {
    };

    private NodeTypeCsv() {
    }

    public record Row(int number, String code, String name, String description, String iconPath, boolean root,
            List<String> parents, List<Map<String, Object>> fields, Map<String, Object> properties) {
    }

    public static String write(List<NodeType> types, ObjectMapper json) {
        StringBuilder out = new StringBuilder();
        out.append(String.join(",", HEADER)).append('\n');
        for (NodeType type : types) {
            Map<String, Object> properties = type.getProperties() == null ? Map.of() : type.getProperties();
            String parents = "";
            if (properties.get("parents") instanceof List<?> list) {
                List<String> codes = new ArrayList<>();
                for (Object item : list) {
                    if (item != null && !String.valueOf(item).isBlank()) {
                        codes.add(String.valueOf(item).trim());
                    }
                }
                parents = String.join("|", codes);
            }
            String fields = "[]";
            if (properties.get("fields") instanceof List<?> list) {
                try {
                    fields = json.writeValueAsString(list);
                } catch (JsonProcessingException exception) {
                    fields = "[]";
                }
            }
            out.append(cell(type.getCode()));
            out.append(',').append(cell(type.getName()));
            out.append(',').append(cell(type.getDescription()));
            out.append(',').append(cell(type.getIconPath()));
            out.append(',').append(Boolean.TRUE.equals(properties.get("root")) ? "true" : "false");
            out.append(',').append(cell(parents));
            out.append(',').append(cell(fields));
            out.append('\n');
        }
        return out.toString();
    }

    /**
     * Parses and checks the file. {@code extraCodes} are types already in the database, so a parent
     * may be either in this file or already stored. Nothing is written.
     */
    public static List<Row> read(String text, Set<String> extraCodes, ObjectMapper json) {
        if (text == null || text.isBlank()) {
            throw new BadRequestException("The CSV file is empty.", Map.of("file", "Choose a CSV file with a header and at least one row."));
        }
        String source = text.charAt(0) == '\uFEFF' ? text.substring(1) : text;
        List<List<String>> records = split(source);
        if (records.isEmpty()) {
            throw new BadRequestException("The CSV file is empty.", Map.of("file", "Choose a CSV file with a header and at least one row."));
        }
        Map<String, String> errors = new LinkedHashMap<>();
        checkHeader(records.get(0), errors);
        if (!errors.isEmpty()) {
            throw new BadRequestException("The node type CSV is not valid.", errors);
        }
        List<List<String>> body = new ArrayList<>();
        for (int index = 1; index < records.size(); index++) {
            List<String> record = records.get(index);
            if (record.size() == 1 && record.get(0).isBlank()) {
                continue;
            }
            body.add(record);
        }
        if (body.isEmpty()) {
            throw new BadRequestException("The CSV file has no node types.", Map.of("file", "Add at least one node type under the header."));
        }
        if (body.size() > MAX_ROWS) {
            throw new BadRequestException("The CSV file is too large.",
                    Map.of("file", "A file can hold at most " + MAX_ROWS + " node types."));
        }
        Set<String> fileCodes = new java.util.LinkedHashSet<>();
        List<Draft> drafts = new ArrayList<>();
        for (int index = 0; index < body.size(); index++) {
            drafts.add(draft(index + 1, body.get(index), fileCodes, json, errors));
        }
        Set<String> known = new java.util.LinkedHashSet<>();
        if (extraCodes != null) {
            for (String code : extraCodes) {
                if (code != null && !code.isBlank()) {
                    known.add(code.trim().toUpperCase(Locale.ROOT));
                }
            }
        }
        known.addAll(fileCodes);
        List<Row> rows = new ArrayList<>();
        for (Draft draft : drafts) {
            if (draft == null) {
                continue;
            }
            Map<String, Object> incoming = new LinkedHashMap<>();
            incoming.put("root", draft.root);
            incoming.put("parents", draft.parents);
            incoming.put("fields", draft.fields);
            try {
                Map<String, Object> stored = NodeTypeRules.normalize(incoming, draft.code, known);
                rows.add(new Row(draft.number, draft.code, draft.name, draft.description, draft.iconPath, draft.root,
                        parentsOf(stored), fieldsOf(stored), stored));
            } catch (BadRequestException exception) {
                prefix(errors, draft.number, exception.getFieldErrors());
            }
        }
        if (!errors.isEmpty()) {
            throw new BadRequestException("The node type CSV is not valid.", errors);
        }
        return rows;
    }

    private static void checkHeader(List<String> header, Map<String, String> errors) {
        if (header.size() != HEADER.size()) {
            put(errors, "header", "Use the columns " + String.join(", ", HEADER) + ".");
            return;
        }
        for (int index = 0; index < HEADER.size(); index++) {
            String found = header.get(index) == null ? "" : header.get(index).trim().toLowerCase(Locale.ROOT);
            if (!HEADER.get(index).equals(found)) {
                put(errors, "header", "Use the columns " + String.join(", ", HEADER) + ".");
                return;
            }
        }
    }

    private static Draft draft(int number, List<String> cells, Set<String> fileCodes, ObjectMapper json,
            Map<String, String> errors) {
        if (cells.size() != HEADER.size()) {
            put(errors, "rows[" + number + "]", "This row needs " + HEADER.size() + " columns.");
            return null;
        }
        String code = cells.get(0).trim().toUpperCase(Locale.ROOT);
        String name = cells.get(1).trim().replaceAll("\\s+", " ");
        String description = cells.get(2).trim();
        String icon = cells.get(3).trim();
        String rootRaw = cells.get(4).trim().toLowerCase(Locale.ROOT);
        boolean ok = true;
        if (code.isEmpty() || code.length() > 60 || !CODE.matcher(code).matches()) {
            put(errors, "rows[" + number + "].code", "Use a letter, then letters, numbers, or underscores.");
            ok = false;
        } else if (!fileCodes.add(code)) {
            put(errors, "rows[" + number + "].code", "This code is listed more than once in the file.");
            ok = false;
        }
        if (name.isEmpty()) {
            put(errors, "rows[" + number + "].name", "Enter a name.");
            ok = false;
        } else if (name.length() > 120) {
            put(errors, "rows[" + number + "].name", "Name must be 120 characters or fewer.");
            ok = false;
        }
        if (description.length() > 500) {
            put(errors, "rows[" + number + "].description", "Description must be 500 characters or fewer.");
            ok = false;
        }
        if (icon.length() > 300) {
            put(errors, "rows[" + number + "].icon_path", "Icon path must be 300 characters or fewer.");
            ok = false;
        }
        boolean root = false;
        if (!"true".equals(rootRaw) && !"false".equals(rootRaw)) {
            put(errors, "rows[" + number + "].root", "Use true or false.");
            ok = false;
        } else {
            root = "true".equals(rootRaw);
        }
        List<String> parents = splitParents(cells.get(5));
        List<Map<String, Object>> fields = readFields(number, cells.get(6), json, errors);
        if (fields == null) {
            ok = false;
            fields = List.of();
        }
        if (!ok) {
            return null;
        }
        return new Draft(number, code, name, description.isEmpty() ? null : description, icon.isEmpty() ? null : icon,
                root, parents, fields);
    }

    private static List<String> splitParents(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<String> parents = new ArrayList<>();
        for (String part : raw.split("\\|", -1)) {
            String code = part.trim();
            if (!code.isEmpty()) {
                parents.add(code);
            }
        }
        return parents;
    }

    private static List<Map<String, Object>> readFields(int number, String raw, ObjectMapper json, Map<String, String> errors) {
        String text = raw == null || raw.isBlank() ? "[]" : raw.trim();
        try {
            Object parsed = json.readValue(text, Object.class);
            if (!(parsed instanceof List<?>)) {
                put(errors, "rows[" + number + "].fields_json", "Attributes must be a JSON list.");
                return null;
            }
            return json.convertValue(parsed, FIELD_LIST);
        } catch (IllegalArgumentException | JsonProcessingException exception) {
            put(errors, "rows[" + number + "].fields_json", "Attributes must be a JSON list.");
            return null;
        }
    }

    private static List<String> parentsOf(Map<String, Object> stored) {
        if (!(stored.get("parents") instanceof List<?> list)) {
            return List.of();
        }
        List<String> parents = new ArrayList<>();
        for (Object item : list) {
            parents.add(String.valueOf(item));
        }
        return parents;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> fieldsOf(Map<String, Object> stored) {
        if (!(stored.get("fields") instanceof List<?> list)) {
            return List.of();
        }
        return (List<Map<String, Object>>) list;
    }

    private static void prefix(Map<String, String> errors, int number, Map<String, String> fieldErrors) {
        if (fieldErrors == null || fieldErrors.isEmpty()) {
            put(errors, "rows[" + number + "]", "This row is not valid.");
            return;
        }
        for (Map.Entry<String, String> entry : fieldErrors.entrySet()) {
            String key = entry.getKey();
            if (key.startsWith("properties.")) {
                key = key.substring("properties.".length());
            }
            if (key.startsWith("fields")) {
                key = "fields_json";
            } else if (key.startsWith("parents")) {
                key = "parents";
            }
            put(errors, "rows[" + number + "]." + key, entry.getValue());
        }
    }

    static List<List<String>> split(String text) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int index = 0; index < text.length(); index++) {
            char character = text.charAt(index);
            if (quoted) {
                if (character == '"') {
                    if (index + 1 < text.length() && text.charAt(index + 1) == '"') {
                        cell.append('"');
                        index++;
                    } else {
                        quoted = false;
                    }
                } else {
                    cell.append(character);
                }
                continue;
            }
            if (character == '"') {
                quoted = true;
            } else if (character == ',') {
                row.add(cell.toString());
                cell.setLength(0);
            } else if (character == '\n') {
                row.add(cell.toString());
                cell.setLength(0);
                rows.add(row);
                row = new ArrayList<>();
            } else if (character != '\r') {
                cell.append(character);
            }
        }
        if (quoted) {
            throw new BadRequestException("The node type CSV is not valid.",
                    Map.of("file", "A quoted value was not closed."));
        }
        if (cell.length() > 0 || !row.isEmpty()) {
            row.add(cell.toString());
            rows.add(row);
        }
        return rows;
    }

    private static String cell(String value) {
        String text = value == null ? "" : value;
        boolean quote = text.indexOf(',') >= 0 || text.indexOf('"') >= 0 || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0;
        if (!quote) {
            return text;
        }
        return '"' + text.replace("\"", "\"\"") + '"';
    }

    private static void put(Map<String, String> errors, String key, String message) {
        if (errors.size() >= MAX_ERRORS && !errors.containsKey(key)) {
            return;
        }
        errors.putIfAbsent(key, message);
    }

    private record Draft(int number, String code, String name, String description, String iconPath, boolean root,
            List<String> parents, List<Map<String, Object>> fields) {
    }
}
