> **Language:** Canonical English. Russian edition: [ru/reports.md](../ru/reports.md).

# Reports (`REPORT`)

> **Status:** Stable — read-only SQL reports, cross-device tree-variable reports, and XLS/XLSX templates and PDF/HTML/CSV exports. Status tags: [doc-status.md](doc-status.md).

Reports in ISPF are stored as object tree nodes of type **`REPORT`** under `root.platform.reports.*` (model `report-v1`). SQL reports execute read-only queries (`SELECT` / `WITH`) against a linked **`DATA_SOURCE`** (`root.platform.data-sources.*`) — such as your application's isolated SQL schema or an external relational database.

---

## 1. `REPORT` Node Structure in the Object Tree

![Reports catalog in Explorer](../assets/ispf-reports.png)

| Tree Path | Node Type | Blueprint Model |
|-----------|-----------|-----------------|
| `root.platform.reports` | `REPORTS` | Report catalog folder |
| `root.platform.reports.<reportId>` | `REPORT` | `report-v1` (or `tree-variables-report-v1`) |

### SQL Report Variables (`report-v1`)

| Variable | Purpose |
|----------|---------|
| `title` | Display title of the report |
| `dataSourcePath` | Path to the `DATA_SOURCE` node (`root.platform.data-sources.*`) |
| `query` | Read-only SQL query (`SELECT` or `WITH`; mutating statements are rejected) |
| `parameters` | JSON array of positional `?` parameter names |
| `columns` | JSON array of `{ "field", "label" }` column definitions |
| `defaultParameters` | JSON object of default parameter values |
| `maxRows` | Maximum rows returned (default `1000`) |
| `refreshIntervalMs` | Auto-refresh interval in the UI in ms (default `30000`) |
| `templateFormat` | Optional attached template format: `xls`, `xlsx` (empty = tabular output without a template) |

Binary print templates are stored in the `report_templates` table. Double-clicking a `REPORT` node in the Admin Console opens the visual **Report Builder** with live SQL preview, column configuration, and template upload.

### Tree-Variables Report (`tree-variables-report-v1`)

Collects a summary table of a variable across multiple devices in the object tree without writing SQL:
- `reportType`: `"tree-variables"`
- `devicePathPattern`: path prefix or wildcard glob (`*`, `?`), e.g. `root.platform.devices.lab-*`
- `variableName`: variable name to read from each matching node
- `columns`: JSON array of `{ "field", "label" }`

---

## 2. Running and Exporting Reports via REST API

```http
GET    /api/v1/reports/by-path?path=root.platform.reports.ready-items
PUT    /api/v1/reports/by-path/definition?path=...
PUT    /api/v1/reports/by-path/tree-variables-definition?path=...
POST   /api/v1/reports/by-path/preview?path=...
POST   /api/v1/reports/by-path/run?path=root.platform.reports.ready-items
GET    /api/v1/reports/by-path/export?path=...&format=csv|pdf|xls|xlsx|html
POST   /api/v1/reports/by-path/template?path=...&format=xlsx   (multipart file)
GET    /api/v1/reports/by-path/template?path=...
DELETE /api/v1/reports/by-path/template?path=...
```

Example run request with parameters:

```http
POST /api/v1/reports/by-path/run?path=root.platform.reports.ready-items
Content-Type: application/json

{ "parameters": { "status": "ready" } }
```

---

## 3. Spreadsheet Print Templates (`Band1`, [ADR-0053](decisions/0053-ispf-template-filler.md))

Spreadsheet report templates are filled by the built-in **ISPF Template Filler** (Apache POI):
1. Create an `.xlsx` template with a named range **`Band1`** containing placeholders `${Band1.COLUMN_NAME}` (SQL column names in uppercase, e.g. `${Band1.ITEM_CODE}`).
2. Upload the template on the **Report template** tab in the Report Builder (`POST .../template?format=xlsx`).
3. Export the filled report via `GET .../export?format=xls|xlsx|pdf`.

CSV and HTML always use a table. PDF and conversion between XLS and XLSX require LibreOffice. When a table replaces the template, the server returns `X-ISPF-Template-Fallback: true`. A single export reuses its rows. A separate export executes the query again and may display newer data.

### Strict templates

1. Save the report definition. Use technical column names such as `${Band1.ITEM_CODE}` inside Band1. Matching is case-insensitive.
2. Select strict validation on the template tab and upload the workbook. The checkbox affects the next upload. The blue indicator shows the policy on the saved template.
3. Export Excel or PDF. Unknown fields, malformed markers and text placeholders outside Band1 are rejected. Failed uploads leave the previous template intact. To change the schema, add new columns first, replace the template and then remove obsolete columns.

Missing keys stop export with the row number and field names. A present key with a null value and an empty result are both allowed. Strict mode does not enforce completeness at the row limit or change HTML or CSV exports.

Set `strict=true` on POST or PUT to `/api/v1/reports/by-path/template`. Omitting the parameter preserves the existing policy on replacement. Upload with `strict=false` to disable it. Removing the template removes its policy. V108 keeps existing templates in normal mode. Upgrade all nodes before using strict templates because older exporters ignore this flag.

### Draft preview

Select **Preview draft** in edit mode. Send exactly one of `sql` or `tree` containing the corresponding definition PUT body, plus an optional `parameters` object, to `POST /api/v1/reports/by-path/preview?path=...`. This requires read and write access to the report and, for SQL, read access to its source. Preview returns up to 100 rows without saving. In view mode, select **Run** to apply parameters before exporting. Export runs the query again without the search filter.

### Layout designer

In the SQL or tree report editor select **Layout designer**. Preview the draft first to populate the canvas with up to three sample rows. Without a preview the canvas shows column headings and placeholders.

- Drag a heading, text block, row count or divider from the palette to the page. The plus button inserts a block after the selection.
- Select a block to change its text, color, size and alignment under **Properties**. An empty heading uses the report title. The arrow buttons move blocks. Undo and redo are available while the designer is open.
- The table and summary slots can move but cannot be deleted. Enable a calculation to display the summary. Use the column editor for field order and captions.
- Select **Apply** to update the draft, preview it and save the report. Close without applying to discard changes. On narrow screens scroll the palette horizontally.

The page layout applies to the console, archive, HTML, snapshots, XLS, XLSX and PDF. Snapshots count only rows matching the search. Archives retain the page as it was at run time. Older runs use the standard layout. CSV keeps only detail rows.

**Print and Excel.** Without a template, all layout blocks including the summary appear in canvas order on the Report worksheet. Printing uses A4 and fits the table to one page across, allowing as many pages vertically as needed. PDF requires LibreOffice. Page numbers and a truncation notice when applicable appear in the footer. Very wide tables may be scaled down substantially.

An uploaded Band1 template takes precedence, including for archive exports. In normal mode a template rendering failure uses the run's layout. Strict mode stops the export. Workbooks without a layout retain the separate Summary worksheet when totals are enabled.

The `ispfPageV1` array in the `layout` JSON object holds up to 24 blocks including exactly one `details` and one `summary` slot. Other kinds are `title`, `note`, `count`, `trend`, `kpi`, `break`, `chart` and `line`. Each block supplies `kind`, `text` (up to 2000 characters), `align` (left, center, right), `tone` (ink, blue, teal) and `size` (small, normal, large). Text is always displayed as plain text.

### Designing a shift report

1. Group the summary by timestamp and choose a numeric calculation. Add a **Line chart** and select **Time**. The chart sorts by time and respects elapsed intervals. It accepts Unix milliseconds, ISO dates and timestamps such as `2026-12-17 10:00` or `2026-12-17T10:00:00+03:00`. Times without an offset use UTC. For category names select **Group order** instead.
2. Add a **KPI card** for the summary total, detail row count or minimum or maximum of the grouped results. Use the heading to specify units. For a peak above 110 MW select **Above threshold** and enter `110`.
3. Select the detail table. Under **Highlight** select a rule, column and threshold. The rule compares numeric cells using strict greater-than or less-than. Equal, empty and nonnumeric cells are unchanged. A card compares the displayed value. Highlighting is calculated during rendering and is static in the exported workbook.
4. Insert **Page break** above the detail table to start it on a new printed page. Apply the layout, preview and save the report. The break is a marker on screen. Check print preview for very wide tables.

The line chart uses the last 120 groups after sorting. Missing values marked with a dash interrupt the line. An absent timestamp creates no point. The chart needs a valid horizontal coordinate for every group and a numeric value in the displayed window. The full summary remains available. Searching detail rows hides summary-based cards and charts. The row-count card reflects the search.

The page supports one `trend` block with `axis` set to `time` or `order`, multiple `kpi` blocks with `metric` set to `total`, `rows`, `min` or `max`, and `break` markers. A card or the detail table can specify one `condition` (`above` or `below`) with a decimal string `threshold`. Details also require `field`, matching the configured column name.

### Comparing groups

Enable **Summary and totals**, select a group and calculation, then preview the draft. In **Layout designer**, insert **Bar chart**. Set a heading or leave it blank to use the metric heading. Choose the first 5, 10 or 15 groups in summary order. The caption shows the displayed count and total when groups are omitted. The chart uses rounded summary values and a shared zero line. A dash means no value.

The chart is hidden without groups or during a detail search. The complete summary remains available when the search is cleared. Excel embeds a PNG and keeps the summary cells. PDF uses that workbook through LibreOffice. Long labels may be shortened in the image. An uploaded Band1 template takes precedence. The layout accepts one `chart` block with a required string `limit` of `"5"`, `"10"` or `"15"`.

### Summary and totals

1. In Edit mode enter field names and captions. Move columns with the arrows and check their order in the header strip.
2. Enable **Summary and totals**. Choose one grouping field or leave it blank for a grand total only. For sum, average, minimum or maximum select a numeric column and 0–6 decimal places. Row count requires no measure. Customize both captions.
3. Preview the draft on up to 100 rows. Save and run the report. If truncated, totals cover only the returned rows. Numeric operations skip nulls. Row counts include them. The overall average uses individual values. Rounding happens once after aggregation.
4. HTML and Excel without a template include the summary. Plain PDF uses that workbook. CSV and custom Band1 templates receive detail rows. Searching hides totals in the console and offline snapshot until the filter is cleared.

The SQL and tree report editors store a rule under `ispfSummaryV1` in the `layout` JSON object and retain other keys. Run results and archives carry totals as `summary` alongside the original detail rows.

### Personal run archive

In view mode open **Archive**. Apply parameters before selecting **Run and archive**. The server executes the saved definition once with the applied parameters. Values may differ from the earlier on-screen run. Search, draft previews, ordinary report_run jobs and automatic refresh never create archive entries on their own.

Select a run by time from the latest 100 available entries. Search and offline HTML snapshots work on the selected result. CSV, HTML, Excel and PDF exports use all archived rows without querying the source again. Excel and PDF use the current template and validation policy or, without a template, the archived layout. PDF requires LibreOffice. Keep a copy of the exported file if the layout must remain unchanged.

Entries belong to a username, tenant scope, report path, type, source and variable name. Opening a result checks current read access to the report, its source and each contributing device variable. Changing the source hides previous entries. Deleting a contributing device or variable prevents verification of current access and blocks the corresponding result. The database holds result rows and supporting metadata. SQL and input parameters are not stored separately.

After migration V109 configure the same settings on all nodes. Set retention at creation with `ispf.reports.archive.retention-days` (30 days) and the per-entry byte limit with `ispf.reports.archive.max-bytes` (8388608). Oversized results return HTTP 413. Expiry immediately excludes entries from reads. Cleanup runs with a delay of `ispf.reports.archive.cleanup-ms` (3600000 ms).

All endpoints under `/api/v1/reports/by-path/archive` require the `path` query parameter. POST with `{"parameters":{}}` runs the report and returns metadata. GET lists entries, GET `/{id}` returns stored rows and GET `/{id}/export?path=…&format=xlsx` returns a file.

### Scheduled archive and delivery

In **System → App schedules**, choose **Archive a report** and enter the saved report path. Set the polling interval in milliseconds and select XLSX (default), XLS, HTML, CSV or PDF. The platform scheduler and a job consumer must be active. Configure LibreOffice on workers for PDF and workbook format conversion. Enable the action only after all participating nodes have been upgraded.

For object-tree schedules set `actionType` to `archive_report` and use the following `actionJson`. The same JSON is available in the interval form. The example assumes a report with parameters named `from` and `to`.

```json
{
  "objectPath": "root.platform.reports.shift",
  "format": "XLSX",
  "periodMinutes": 720,
  "offsetMinutes": 300,
  "parameters": { "from": "$periodStart", "to": "$periodEnd" },
  "notify": false
}
```

- Polling controls when the scheduler checks the report. With no period, every due tick queues a job. With a period, the action requests only the latest completed fixed window. The boundaries are ISO UTC instants. Use an inclusive start and exclusive end in the report query. The window offset is measured in minutes from midnight UTC and must be smaller than the period. For shifts at 08:00 and 20:00 Moscow time, poll every five minutes (300000 ms) or use a tree schedule with `0 5 8,20 * * *` and `Europe/Moscow`. A run at 08:05 covers the shift starting at 20:00 the previous day. Fixed windows do not follow daylight-saving changes. Missed windows are not backfilled.
- A deterministic queue ID covers the tenant, schedule, owner, path and period or previous tick. An existing job for that key is reused, including a failed job. A tick records queue submission. Check the worker result separately. The worker resolves the current owner and checks access to the report and its source. Use a named active account in the same tenant. The job includes resolved parameters, so do not put secrets in them.
- Open the owner's **Archive** to download the saved file. The selected format preserves the first successful rendering even if the template later changes. Other formats use the stored rows and current template. The archive size limit covers both rows and the encoded file. If rendering fails after capture, retry from the snapshot. Before capture succeeds, a worker recovery can repeat the query.
- Notifications default to off. Set `ispf.reports.archive.notification-webhook` on all scheduler and worker nodes and choose `notify: true` to send a JSON event to a trusted relay. It receives `event=report.ready`, `archiveId`, `owner`, `tenant`, `reportPath` and `format`. It receives no file, rows or query parameters. The relay should deduplicate retries by archive ID. An HTTP success confirms acceptance only. The platform does not send an email attachment here.
- Use **Render file from snapshot** or **Resend notification** in the archive. The corresponding POST endpoints are `/{id}/render` and `/{id}/notify` under the archive API with the same path and account. Neither operation runs the query. A manual retry does not change the original job status.

### Result snapshot

Select **Save snapshot** next to search to download a standalone HTML table. It includes all matches across all pages of the received result. Clear search to include every returned row. The file records when the browser received the result in UTC, the row count and any truncation warning. Open it in a browser to read or print it offline.

Snapshots are available for saved reports after a run. Run again after changing parameters. The browser builds the file locally without querying the source again or applying a template. The copy remains readable after sign-out. Store it according to your data export policy.

---

## 4. Packaging Reports in `bundle.json` and Displaying on Dashboards

Include `reports[]` in your application's `bundle.json` to register reports under `root.platform.reports.<reportId>`:

```json
{
  "reports": [
    {
      "reportId": "ready-items",
      "title": "Ready Items",
      "query": "SELECT item_code, status FROM demo_item WHERE status = ?",
      "parameters": ["status"],
      "columns": [
        { "field": "item_code", "label": "Code" },
        { "field": "status", "label": "Status" }
      ],
      "maxRows": 500
    }
  ]
}
```

On operator dashboards, use the **`report`** widget (`reportPath`, `parametersJson`, `contextParamsJson`, and export buttons `showCsv`, `showXlsx`, `showPdf`, `showHtml`).

**Related guides:** [Application solutions (`applications.md`)](applications.md) · [Dashboards](dashboards.md) · [Widget reference](widgets.md).
