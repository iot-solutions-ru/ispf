### Added

- Preview SQL and tree report drafts without saving, search results and see when a table replaces a template. An export now reuses the same rows if template rendering fails. A missing literal in the rendered bytes no longer triggers a table fallback.
- Tree reports visit visible devices in path order and stop after the first extra row, including nested table rows.
- Plain XLSX exports above 1,000 data rows use compressed temporary files. XLS and XLSX dimensions are checked before creating the workbook.
- Strict templates validate Band1 fields on upload, definition save and export. Excel and PDF errors stop export without table fallback. Migration V108 preserves normal mode for existing templates.
- Save filtered rows across all pages as offline HTML without another query. Refreshed parameter lists now stay in sync with report runs.
- The personal report archive stores explicit runs, checks current permissions on retrieval and exports saved rows without querying the source. Migration V109 adds the archive table.
- Reorder columns, group rows and set aggregate precision in the report editor. Archive exports retain numeric and JDBC date types. Binary cells use Base64.
- The layout designer supports drag and drop, block properties and undo. Archives and HTML keep block order and styling.
- XLS, XLSX and PDF exports without a template lay out blocks on a single worksheet, including archived runs. Printed pages are numbered.
- Add a bar chart to compare grouped totals in the designer, HTML, Excel and PDF.
- Reports support time series, KPI cards, threshold highlighting and print page breaks.
