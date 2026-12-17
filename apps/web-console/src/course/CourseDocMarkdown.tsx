import { memo, useMemo, type ReactNode } from "react";
import { headingId } from "./docToc";

type Block =
  | { type: "h"; level: 1 | 2 | 3; text: string; id: string }
  | { type: "p"; text: string }
  | { type: "ul"; items: string[] }
  | { type: "ol"; items: string[] }
  | { type: "code"; text: string }
  | { type: "quote"; text: string }
  | { type: "table"; headers: string[]; rows: string[][] }
  | { type: "hr" };

function splitTableRow(line: string): string[] {
  const trimmed = line.trim().replace(/^\|/, "").replace(/\|$/, "");
  return trimmed.split("|").map((cell) => cell.trim());
}

function isTableSeparator(line: string): boolean {
  const cells = splitTableRow(line);
  return cells.length > 0 && cells.every((cell) => /^:?-{3,}:?$/.test(cell));
}

function parseBlocks(markdown: string): Block[] {
  const lines = markdown.replace(/\r\n/g, "\n").split("\n");
  const blocks: Block[] = [];
  const usedIds = new Set<string>();
  let i = 0;

  while (i < lines.length) {
    const line = lines[i] ?? "";
    const trimmed = line.trim();

    if (!trimmed) {
      i += 1;
      continue;
    }

    if (trimmed === "---" || trimmed === "***" || trimmed === "___") {
      blocks.push({ type: "hr" });
      i += 1;
      continue;
    }

    if (trimmed.startsWith("```")) {
      const buf: string[] = [];
      i += 1;
      while (i < lines.length && !(lines[i] ?? "").trim().startsWith("```")) {
        buf.push(lines[i] ?? "");
        i += 1;
      }
      i += 1;
      blocks.push({ type: "code", text: buf.join("\n") });
      continue;
    }

    const heading = /^(#{1,3})\s+(.+)$/.exec(trimmed);
    if (heading) {
      const text = heading[2].trim();
      blocks.push({
        type: "h",
        level: Math.min(3, heading[1].length) as 1 | 2 | 3,
        text,
        id: headingId(text, usedIds),
      });
      i += 1;
      continue;
    }

    if (
      trimmed.includes("|")
      && i + 1 < lines.length
      && isTableSeparator((lines[i + 1] ?? "").trim())
    ) {
      const headers = splitTableRow(trimmed);
      i += 2;
      const rows: string[][] = [];
      while (i < lines.length && (lines[i] ?? "").trim().includes("|")) {
        const rowLine = (lines[i] ?? "").trim();
        if (isTableSeparator(rowLine)) {
          i += 1;
          continue;
        }
        rows.push(splitTableRow(rowLine));
        i += 1;
      }
      blocks.push({ type: "table", headers, rows });
      continue;
    }

    if (trimmed.startsWith("> ")) {
      const buf: string[] = [trimmed.slice(2)];
      i += 1;
      while (i < lines.length && (lines[i] ?? "").trim().startsWith("> ")) {
        buf.push((lines[i] ?? "").trim().slice(2));
        i += 1;
      }
      blocks.push({ type: "quote", text: buf.join(" ") });
      continue;
    }

    if (/^[-*]\s+/.test(trimmed)) {
      const items: string[] = [];
      while (i < lines.length && /^[-*]\s+/.test((lines[i] ?? "").trim())) {
        items.push((lines[i] ?? "").trim().replace(/^[-*]\s+/, ""));
        i += 1;
      }
      blocks.push({ type: "ul", items });
      continue;
    }

    if (/^\d+\.\s+/.test(trimmed)) {
      const items: string[] = [];
      while (i < lines.length && /^\d+\.\s+/.test((lines[i] ?? "").trim())) {
        items.push((lines[i] ?? "").trim().replace(/^\d+\.\s+/, ""));
        i += 1;
      }
      blocks.push({ type: "ol", items });
      continue;
    }

    // Skip raw HTML / image markup (assets not served in the floating reader yet).
    if (trimmed.startsWith("<") || trimmed.startsWith("![")) {
      i += 1;
      continue;
    }

    const buf: string[] = [trimmed];
    i += 1;
    while (
      i < lines.length
      && (lines[i] ?? "").trim()
      && !/^(#{1,3})\s+/.test((lines[i] ?? "").trim())
      && !/^```/.test((lines[i] ?? "").trim())
      && !/^[-*]\s+/.test((lines[i] ?? "").trim())
      && !/^\d+\.\s+/.test((lines[i] ?? "").trim())
      && !/^>\s+/.test((lines[i] ?? "").trim())
      && !/^---$/.test((lines[i] ?? "").trim())
      && !(
        (lines[i] ?? "").includes("|")
        && i + 1 < lines.length
        && isTableSeparator((lines[i + 1] ?? "").trim())
      )
    ) {
      buf.push((lines[i] ?? "").trim());
      i += 1;
    }
    blocks.push({ type: "p", text: buf.join(" ") });
  }

  return blocks;
}

function renderInline(
  text: string,
  keyPrefix: string,
  onOpenDoc?: (slug: string) => void,
): ReactNode[] {
  const nodes: ReactNode[] = [];
  const pattern = /(\[[^\]]+\]\([^)]+\)|\*\*[^*]+\*\*|`[^`]+`)/g;
  let last = 0;
  let match: RegExpExecArray | null;
  let idx = 0;

  while ((match = pattern.exec(text)) !== null) {
    if (match.index > last) {
      nodes.push(text.slice(last, match.index));
    }
    const token = match[0];
    if (token.startsWith("[")) {
      const link = /^\[([^\]]+)\]\(([^)]+)\)$/.exec(token);
      if (link) {
        const label = link[1];
        const href = link[2];
        const mdMatch = /(?:^\.?\.?\/)?([a-z0-9-]+(?:\/[a-z0-9-]+)*)\.md(?:#.*)?$/i.exec(href)
          || /(?:docs\/(?:en|ru)\/)?([a-z0-9-]+)\.md(?:#.*)?$/i.exec(href);
        if (mdMatch && onOpenDoc) {
          const rawSlug = mdMatch[1];
          const slash = rawSlug.lastIndexOf("/");
          const slug = slash >= 0 ? rawSlug.slice(slash + 1) : rawSlug;
          if (slug) {
            nodes.push(
              <button
                key={`${keyPrefix}-a-${idx}`}
                type="button"
                className="course-doc-link"
                onClick={() => onOpenDoc(slug)}
              >
                {label}
              </button>,
            );
          } else {
            nodes.push(<span key={`${keyPrefix}-t-${idx}`}>{label}</span>);
          }
        } else if (/^(https?:|mailto:)/i.test(href)) {
          nodes.push(
            <a key={`${keyPrefix}-a-${idx}`} href={href} target="_blank" rel="noopener noreferrer">
              {label}
            </a>,
          );
        } else {
          nodes.push(<span key={`${keyPrefix}-a-${idx}`}>{label}</span>);
        }
      }
    } else if (token.startsWith("**")) {
      nodes.push(<strong key={`${keyPrefix}-b-${idx}`}>{token.slice(2, -2)}</strong>);
    } else {
      nodes.push(
        <code key={`${keyPrefix}-c-${idx}`} className="course-doc-code">
          {token.slice(1, -1)}
        </code>,
      );
    }
    last = match.index + token.length;
    idx += 1;
  }
  if (last < text.length) {
    nodes.push(text.slice(last));
  }
  return nodes.length > 0 ? nodes : [text];
}

export const CourseDocMarkdown = memo(function CourseDocMarkdown({
  markdown,
  onOpenDoc,
}: {
  markdown: string;
  onOpenDoc?: (slug: string) => void;
}) {
  const blocks = useMemo(() => parseBlocks(markdown), [markdown]);

  return (
    <div className="course-doc-md">
      {blocks.map((block, i) => {
        if (block.type === "h") {
          const Tag = block.level === 1 ? "h3" : block.level === 2 ? "h4" : "h5";
          return (
            <Tag key={i} id={block.id} className={`course-doc-heading level-${block.level}`}>
              {renderInline(block.text, `h-${i}`, onOpenDoc)}
            </Tag>
          );
        }
        if (block.type === "hr") {
          return <hr key={i} className="course-doc-hr" />;
        }
        if (block.type === "code") {
          return (
            <pre tabIndex={0} key={i} className="course-doc-pre">
              <code>{block.text}</code>
            </pre>
          );
        }
        if (block.type === "quote") {
          return (
            <blockquote key={i} className="course-doc-quote">
              {renderInline(block.text, `q-${i}`, onOpenDoc)}
            </blockquote>
          );
        }
        if (block.type === "table") {
          return (
            <div tabIndex={0} key={i} className="course-doc-table-wrap">
              <table className="course-doc-table">
                <thead>
                  <tr>
                    {block.headers.map((cell, j) => (
                      <th key={j}>{renderInline(cell, `th-${i}-${j}`, onOpenDoc)}</th>
                    ))}
                  </tr>
                </thead>
                <tbody>
                  {block.rows.map((row, r) => (
                    <tr key={r}>
                      {row.map((cell, c) => (
                        <td key={c}>{renderInline(cell, `td-${i}-${r}-${c}`, onOpenDoc)}</td>
                      ))}
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          );
        }
        if (block.type === "ul") {
          return (
            <ul key={i} className="course-doc-list">
              {block.items.map((item, j) => (
                <li key={j}>{renderInline(item, `ul-${i}-${j}`, onOpenDoc)}</li>
              ))}
            </ul>
          );
        }
        if (block.type === "ol") {
          return (
            <ol key={i} className="course-doc-list">
              {block.items.map((item, j) => (
                <li key={j}>{renderInline(item, `ol-${i}-${j}`, onOpenDoc)}</li>
              ))}
            </ol>
          );
        }
        return (
          <p key={i} className="course-doc-p">
            {renderInline(block.text, `p-${i}`, onOpenDoc)}
          </p>
        );
      })}
    </div>
  );
});
