import type { ReportSummary } from "../../api/reports";

interface Snapshot {
  totals?: ReportSummary;
  title: string;
  receivedAt: number;
  summary: string;
  warning: string;
  fields: string[];
  labels: Record<string, string>;
  rows: Record<string, unknown>[];
}

function escapeText(value: unknown): string {
  const text = value == null ? "—" : typeof value === "object" ? JSON.stringify(value) : String(value);
  return text.replaceAll("&", "&amp;").replaceAll("<", "&lt;").replaceAll(">", "&gt;");
}

// Only text nodes contain user data. The file is self-contained and printable offline.
export function reportSnapshot({ title, receivedAt, summary, warning, fields, labels, rows, totals }: Snapshot) {
  const time = new Date(receivedAt).toISOString();
  const header = fields.map(field => "<th scope=col>" +
    escapeText(Object.hasOwn(labels, field) ? labels[field] : field) + "</th>").join("");
  const parts = [`<!doctype html><meta charset="utf-8">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${escapeText(title)}</title>
<style>
body{font:15px/1.5 system-ui;color:#172d44;margin:4%}
h1{font-size:1.55rem;margin:0}p{color:#455f76}strong{color:#954200}
table{width:100%;border-collapse:collapse;margin-top:1rem}
td,th{padding:.45rem .75rem;border:1px solid #cbd6df;text-align:left;white-space:pre-wrap;overflow-wrap:anywhere}
th{background:#e5eff8}tbody tr:nth-child(even){background:#f5f8fb}
@media print{body{margin:0;font-size:10pt}tr{break-inside:avoid}}
</style>
<h1>${escapeText(title)}</h1><p><time>${time}</time> · ${escapeText(summary)}</p>
${warning ? "<strong>" + escapeText(warning) + "</strong>" : ""}
${totals ? `<table><thead><tr><th>${escapeText(totals.groupLabel)}</th><th>${escapeText(totals.label)}</th></tr></thead>
<tbody>${totals.rows.map(row => "<tr><td>" + escapeText(row.group) + "</td><td>" + escapeText(row.value) + "</td></tr>").join("")}</tbody>
<tfoot><tr><th>${escapeText(totals.totalLabel)}</th><th>${escapeText(totals.total)}</th></tr></tfoot></table>` : ""}
<table><thead><tr>${header}</tr></thead><tbody>`];
  for (const row of rows) {
    parts.push("<tr>" + fields.map(field => "<td>" +
      escapeText(Object.hasOwn(row, field) ? row[field] : null) + "</td>").join("") + "</tr>");
  }
  parts.push("</tbody></table>");
  return {
    blob: new Blob(parts, { type: "text/html;charset=utf-8" }),
    filename: "report-" + time.replaceAll(":", "-") + ".html",
  };
}
