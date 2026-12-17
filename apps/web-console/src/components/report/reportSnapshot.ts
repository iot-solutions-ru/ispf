import { chartData, pageClass, validPage, type PageBlock } from "./reportPage";
import type { ReportSummary } from "../../api/reports";

interface Snapshot {
  page?: PageBlock[];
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
export function reportSnapshot({ title, receivedAt, summary, warning, fields, labels, rows, totals, page }: Snapshot) {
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
section{margin:1em 0;overflow-wrap:anywhere}section :is(p,b,h1){color:inherit;white-space:pre-wrap}section h1{font-size:1.6em}
.rp-blue{color:#2565bd}.rp-teal{color:#08766d}.rp-small{font-size:.85em}.rp-large{font-size:1.2em}
.rp-center{text-align:center}.rp-right{text-align:right}section :is(th,td){text-align:inherit}hr{border:0;border-top:2px solid currentColor}
@media print{body{margin:0;font-size:10pt}tr{break-inside:avoid}}
</style>
${validPage(page) ? "" : "<h1>" + escapeText(title) + "</h1>"}<p><time>${time}</time> · ${escapeText(summary)}</p>
${warning ? "<strong>" + escapeText(warning) + "</strong>" : ""}
`];
  const summaryHtml = totals ? `<table><thead><tr><th>${escapeText(totals.groupLabel)}</th><th>${escapeText(totals.label)}</th></tr></thead>
<tbody>${totals.rows.map(row => "<tr><td>" + escapeText(row.group) + "</td><td>" + escapeText(row.value) + "</td></tr>").join("")}</tbody>
<tfoot><tr><th>${escapeText(totals.totalLabel)}</th><th>${escapeText(totals.total)}</th></tr></tfoot></table>` : "";
  function details() {
    parts.push(`<table><thead><tr>${header}</tr></thead><tbody>`);
    for (const row of rows) {
      parts.push("<tr>" + fields.map(field => "<td>" +
        escapeText(Object.hasOwn(row, field) ? row[field] : null) + "</td>").join("") + "</tr>");
    }
    parts.push("</tbody></table>");
  }
  if (validPage(page)) {
    for (const b of page) {
      if (b.kind === "summary" && !totals) continue;
      parts.push('<section class="' + pageClass(b) + '">');
      switch (b.kind) {
        case "details": details(); break;
        case "chart": {
          const chart = chartData(b, totals);
          if (!chart) break;
          parts.push("<b>" + escapeText(chart.title) + "</b>");
          for (const bar of chart.bars) {
            parts.push('<div style="display:grid;grid-template-columns:26% 1fr 22%;gap:1%;align-items:center">' +
              "<span>" + escapeText(bar.group) + '</span><svg width="100%" height="14" aria-hidden="true">' +
              '<rect width="100%" height="100%" fill="currentColor" opacity=".08"/>' +
              '<rect x="' + bar.left + '%" width="' + bar.width + '%" height="100%" fill="currentColor"/>' +
              '<rect x="' + chart.zero + '%" width="1" height="100%" fill="currentColor"/></svg>' +
              '<strong style="text-align:right">' + escapeText(bar.value) + "</strong></div>");
          }
          break;
        }
        case "summary": parts.push(summaryHtml); break;
        case "note": parts.push("<p>" + escapeText(b.text) + "</p>"); break;
        case "title": parts.push("<h1>" + escapeText(b.text.trim() ? b.text : title) + "</h1>"); break;
        case "count": parts.push("<b>" + escapeText(b.text) + " " + rows.length + "</b>"); break;
        case "line": parts.push("<hr>"); break;
      }
      parts.push("</section>");
    }
  } else {
    parts.push(summaryHtml);
    details();
  }
  return {
    blob: new Blob(parts, { type: "text/html;charset=utf-8" }),
    filename: "report-" + time.replaceAll(":", "-") + ".html",
  };
}
