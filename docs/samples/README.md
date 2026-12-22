# Node type CSV

The application does not seed node types. A fresh database has an empty catalogue. Import a CSV from **Node types** in the admin UI, or create types one by one.

Create **Force service** rows (at least Air, Land, and Naval) and **Unit Level Type** rows in Enum Management before importing this sample. The sample uses those Force service labels and these unit-level names, with max as the shallowest depth and min as the deepest: Alliance 0–0, Side 1–1, Theatre 1–2, Command 2–3, Formation 3–4, Brigade 4–6, Wing 3–4, Squadron 4–5, Airbase 3–6, Naval site 3–4, Vessel 4–5. Depth 0 is allowed on Root Types even when 0 is outside the band.

`node-types-standard.csv` is a hand-off sample of the standard ORBAT hierarchy. It is not loaded on startup. Edit it, add rows, then import it. Import adds new codes and updates codes that already exist. It does not delete types that are missing from the file. Delete those from the list.

`SIDE` and `ALLIANCE` can be edited, but their codes cannot be renamed and they cannot be deleted, because standard and alliance ORBAT roots use them. Creating a side still works when `SIDE` is missing; creating its standard ORBAT waits until that type exists. Creating an alliance waits until `ALLIANCE` exists. Both types must be Root Types. SIDE’s level must allow depth 0 and depth 1 so a country tree can start at 0 and an alliance tree can hang SIDE under ALLIANCE.

## Columns

`code,name,description,icon_path,root,parents,sides,services,level,fields_json,land_unit_resources`

- `code` — letters, numbers, and underscores, starting with a letter. Stored in uppercase.
- `root` — `true` or `false`. Depth 0 is allowed only when Root Type is on.
- `parents` — parent codes separated by `|`. Accepted so this sample still imports. Placement ignores parent codes.
- `sides` — side names separated by `|`. Empty means all sides.
- `services` — Force service labels separated by `|`. Empty means all services. An unknown or inactive label fails the row.
- `level` — Unit Level Type name. Required. Missing or unknown names fail the row.
- `fields_json` — JSON list of attributes: `key`, `label`, `type` (`text`, `number`, or `choice`), `required`, and `options` for a choice.
- `icon_path` — an icon already stored in the application (`square.svg`, `circle.svg`, and `triangle.svg` ship with the app), or blank.
- `land_unit_resources` — optional `true` or `false` for Has Land Unit Resources. Blank, or a file without this column, keeps an existing choice; otherwise an eligible type defaults to checked. Older files without this column still import.

Tree depth starts at 0. Unit-level min is the deepest allowed depth. Max is the shallowest allowed depth. Max empty with min 88 allows depths 1 through 88. If both are set, max must be less than or equal to min.

## Standard hierarchy

```
ALLIANCE (root, depth 0)
  SIDE (root, depth 0; depth 1 under ALLIANCE)
    THEATRE
      GOC → CORPS → DIVISION
                  → BRIGADE, BATTALION (also under DIVISION)
      AOC → WING → SQUADRON → AIRBASE
      FOC → NAVAL_PORT → NAVAL_SURFACE, NAVAL_SUBMARINE
      NAVAL_AIR → AIRBASE
```
