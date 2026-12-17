# Admin console components

Use AdminSection for a System page with one heading, a concise description, and optional page actions. When migrating a page, remove the corresponding fallback heading from SystemView. Keep the existing feature class on the section so feature-specific layout stays scoped.

Use AdminTable for a complete client-side list. Server-paginated results need server-side search and ordering instead. Supply a stable rowKey, localized accessible label, localized empty message, and a unique preferenceKey per list. The component stores only hidden column keys in browser storage. Keep the identity column first, give optional columns stable string keys and localized titles, and leave the actions column title empty. Include a keyboard-accessible control for every row action. Define searchText explicitly and provide typed comparators for sortable columns.

On small screens, verify the entire record, sort controls, and editing action are reachable at 390 CSS pixels. Exercise empty, loaded, filtered, failed, and refreshed states. Check both color schemes. Keep confirmation and preview state scoped to a single selected record. Recheck the record on the server when applying changes.

Examples live in PlatformSchedulesPanel and PlatformChangeSetsPanel. Run the AdminTable unit tests and the admin-sections Playwright spec when changing these conventions.
