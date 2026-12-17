# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [v2.0.6] - 2026-12-17

### Fixed
- Captured texts are cleared after a successful upload instead of being resent every five
  minutes, and local capture skips unsafe lines, backs off on write failures and recovers
  cleanly across restarts.
- Legacy configuration migration now maps the original dialogue and menu option keys
  correctly.
- Menu translation tracks option and target independently, restores regex-translated options,
  and no longer touches entries during `MenuOpened`.
- Dictionary loading publishes an immutable snapshot atomically, rejects empty or malformed
  downloads, and preserves pattern order.
- Dialogue, option, continue-button and journal translations are restored on language,
  config and shutdown changes; capture is disabled while dictionaries are not loaded.
- Diary fragments keep translated requirements, align shared words and avoid conflicting
  fragments.
- Local capture, menu target suffixes and widget text wrapping handle edge cases safely.

### Added
- Independent online-download toggle for dialogue translations.
- Regression tests for config migration, API collection/flush, menu state, diary fragments,
  capture safety, pattern validation and wrapping.

## [v2.0.5] - 2026-11-24

### Fixed
- Normalise legacy `[JUGADOR_NOMBRE]` dialogue placeholders so the player's name is shown
  instead of the raw placeholder.
- Translate the dialogue "Click here to continue" button.
- Correct mixed-language legacy dialogue, including Vanescula Drakan's negotiation line.
- Translate split diary tasks whose requirement block is in a different widget container.

## [v2.0.4] - 2026-11-22

### Fixed
- Achievement diaries now keep the game's original widget layout. Requirement lines no
  longer duplicate, overlap, or leave stale widgets behind; only their text is translated.
- Diary tasks are translated together with RuneLite's requirement block, so incomplete task
  translations can no longer hide the requirements.
- Long diary tasks whose requirements RuneLite renders as a separate widget are translated
  once that native requirement line is present.
- Rebuilt diary task translations from the authoritative task list, removing stale split-line
  fragments and duplicate entries that caused overlapping text, especially in Varrock.
- Added the remaining achievement diary task translations, so every diary task now has a
  complete entry with its requirements.
- Translate long diary tasks that RuneLite splits across several widgets without putting
  conflicting fragment entries back into the dictionary.

## [v2.0.3] - 2026-11-17

### Added
- Dialogue translations now load from the curated translations repository, with the legacy
  dictionary kept as a fallback.

### Fixed
- Keep original English dialogue available to plugins that parse it, fixing the missing
  Mahogany Homes contract overlay while dialogue translation is enabled.

## [v2.0.2] - 2026-11-16

### Added
- Plugin icon.

## [v2.0.1] - 2026-11-16

### Fixed
- Decode legacy escaped tags in dialogue entries.
- Restore the HiScore Lookup menu option after translation.

## [v2.0.0] - 2026-11-01

First release as an independent plugin, **Translator Enhanced**, based on Translator 1.4.0
by iolave.

### Added
- Reviewed Spanish dictionary for quest journals, achievement diaries and combat
  achievements (nearly a thousand entries), bundled with the plugin and downloadable at
  runtime.
- Per-language journals dictionary and queue: every supported language grows with the same
  collection server, and the translated state is tracked per language.
- Diary requirements are preserved and the journal list is re-laid out: long tasks wrap, the
  empty requirement widgets collapse and the scroll reaches the last tier.
- The dictionary is downloaded on start from the project repository, so translation updates
  no longer need a plugin release.
- scripts/translate-worker.mjs: LLM first pass with the project rules, reviewed examples
  and mechanical validation of tags, numbers and placeholders.
- scripts/merge-translations.mjs and server/: a collection service that aggregates the
  texts every client sees and marks them as translated once handled.
- .github/workflows/translate.yml: scheduled or manual run that opens a pull request.
- Tests for the dictionary, the parsers, the menu target, the text wrapping and the
  annotated lookup.
- Quest Helper integration (off by default): the conversation is translated, but the
  dialogue options stay in English so Quest Helper can still choose the correct answer.

### Changed
- Menus are translated at render time (MenuOpened / BeforeMenuRender) instead of
  MenuEntryAdded, so Menu Entry Swapper keeps its ordering.
- Dialogue, journal and combat achievement text is translated before it is drawn, so the
  screens no longer show English for a moment when they open.
- Journal texts are matched ignoring colour tags and line breaks, so a task keeps its
  translation when the game rewraps it.
- Config group is translator-enhanced; Java 11; logging follows the RuneLite guidelines.

### Fixed
- Diary requirements no longer disappear or duplicate, and the spacing is even down to the
  last tier.
- Place names such as Grand Exchange stay in English.

### Removed
- Real-time machine translation (api.datpmt.com, Google fallback), chat message
  translation and the options that enabled them.
- The interface inspector and the debug options that relied on reflection.

## [v1.3.0] - 2026-01-20

### Added
- Dialogue translation can now be disabled.
- Translation files are now loaded dynamically from [iolave/osrs-translations](https://github.com/iolave/osrs-translations).
- Added real time translation for chat box messages and quest guide journal.

### Changed
- Renamed `SelectLanguage` enum to `Language`.
- TranslatorAPI now uses the `/api/v1/data-collection` endpoint to collect dialogues.
- Translation maps were consolidated into a single map to allow easier implementation of new translation maps.
- Menu entries are now translated when added to the stack rather than when the menu is opened.
- Plugin confiuration now have sections.

### Fixed
- Dialogues after the first one are now collected correctly.
- Collected dialogues with player name are now collected with the name repalced by `[PLAYER_NAME]`.

## [v1.2.0] - 2026-01-14

### Added
- Added Portuguese support.
- Portuguese translation for dialogues, items, NPCs, and objects.

### Changed
- Reduced Finnish translation file sizes.

### Fixed
- Incorrect schedule time on plugin change.

### Removed
- Removed unused resource files.

## [v1.1.0] - 2026-01-07

### Added
- Added an option to enable/disable dialogue options translation.
- Added opt-in data collection via runelite-translator-api.
- Added spanish support.
- Data collection is now opt-in.

### Removed
- Removed sys outs.

## [v1.0.0] - 2025-12-03

### Added

- dialouge translation with support for finnish and spanish.
