# Node type CSV

The application does not seed node types. A fresh database has an empty catalogue. Import a CSV from **Node types** in the admin UI, or create types one by one.

`node-types-standard.csv` is a hand-off sample of the standard ORBAT hierarchy. It is not loaded on startup. Edit it, add rows, then import it. Import adds new codes and updates codes that already exist. It does not delete types that are missing from the file. Delete those from the list.

`SIDE` and `ALLIANCE` can be edited, but their codes cannot be renamed and they cannot be deleted, because standard and alliance ORBAT roots use them. Creating a side still works when `SIDE` is missing; creating its standard ORBAT waits until that type exists. Creating an alliance waits until `ALLIANCE` exists.

## Columns

`code,name,description,icon_path,root,parents,fields_json`

- `code` — letters, numbers, and underscores, starting with a letter. Stored in uppercase.
- `root` — `true` or `false`. A root with no parents can only sit at the top of a tree. A root that names parents may also sit under those types.
- `parents` — parent codes separated by `|`. Empty means any parent (unless the type is a root with no parents).
- `fields_json` — JSON list of attributes: `key`, `label`, `type` (`text`, `number`, or `choice`), `required`, and `options` for a choice.
- `icon_path` — an icon already stored in the application (`square.svg`, `circle.svg`, and `triangle.svg` ship with the app), or blank.

## Standard hierarchy

```
ALLIANCE (root only)
  SIDE (root, or under ALLIANCE)
    THEATRE
      GOC → CORPS → DIVISION
                  → BRIGADE, BATTALION (also under DIVISION)
      AOC → WING → SQUADRON → AIRBASE
      FOC → NAVAL_PORT → NAVAL_SURFACE, NAVAL_SUBMARINE
      NAVAL_AIR → AIRBASE
```
