# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## 0.0.6.11

### Fixed

- Prevented async `HexParseEditorPanel` blur writebacks from overwriting swapped pages when dragging to reorder pages in IDE mode (`syncEpoch` request guard and server-side `revision` validation, #4).
- Allowed missing textures in `doc/hexdoc.toml` for atlas-based item models (`almightly_staff_staff`, `almightly_staff_chalice`, `almightly_staff_sword`).

## 0.0.6.1

### Added

- Client appearance config (`AlmightlyStaffClientConfig`) and configuration screen (`StaffClientConfigScreen`) with Mod Menu integration on Fabric and Forge config screen registration.
- Six IDE color themes (Amethyst, Obsidian, Midnight, Emerald, Crimson, Parchment) with live preview, configurable floating-window snap distance, and border thickness.
- Automated GitHub Release and Modrinth publishing workflow.
