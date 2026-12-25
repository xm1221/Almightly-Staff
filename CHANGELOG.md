# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## 0.0.6.12

### Added

- Shared `PatternTooltipRenderer` for ASCode pattern hover cards showing enlarged pattern preview, localized name, stack signature (`in -> out`), and Patchouli manual description across both `IotaTextEditorView` and `PatternCatalogPanel`.
- Server-side `ScrungledPatternsSave` resolution packets (`MsgStaffResolvePatternsC2S` / `MsgStaffResolvePatternsS2C`) so great spells (per-world patterns) drawn with the correct stroke order on staff pages display their name and manual description directly without requiring `hexparse` or leaking undiscovered patterns.

### Fixed

- `StaffBookData` now also indexes `hexcasting:manual_pattern` pages (covering `mask`, `number`, and `const/vec/*`), maps `const/vec/[pn][xyz]` to `const/vec/[xyz]`, refreshes on language switch, preserves paragraph/list breaks in `clean()`, and fixes `Entry.args()` returning `"->"` when both sides are empty.
- `StaffHex.resolveForDisplay()` matches normal patterns ignoring start direction, skips dummy per-world prototypes, and resolves `SpecialHandler` actions; `renderPattern()` now pops the `PoseStack` in a `finally` block.

## 0.0.6.11

### Fixed

- Prevented async `HexParseEditorPanel` blur writebacks from overwriting swapped pages when dragging to reorder pages in IDE mode (`syncEpoch` request guard and server-side `revision` validation, #4).
- Allowed missing textures in `doc/hexdoc.toml` for atlas-based item models (`almightly_staff_staff`, `almightly_staff_chalice`, `almightly_staff_sword`).

## 0.0.6.1

### Added

- Client appearance config (`AlmightlyStaffClientConfig`) and configuration screen (`StaffClientConfigScreen`) with Mod Menu integration on Fabric and Forge config screen registration.
- Six IDE color themes (Amethyst, Obsidian, Midnight, Emerald, Crimson, Parchment) with live preview, configurable floating-window snap distance, and border thickness.
- Automated GitHub Release and Modrinth publishing workflow.
