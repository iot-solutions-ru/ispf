import { describe, expect, it } from "vitest";
import { extractDocToc, headingId } from "./docToc";

describe("docToc", () => {
  it("builds stable unique heading ids", () => {
    const used = new Set<string>();
    expect(headingId("Hello World", used)).toBe("hello-world");
    expect(headingId("Hello World", used)).toBe("hello-world-2");
  });

  it("extracts headings and skips fenced code", () => {
    const md = `# Title\n\n## One\n\n\`\`\`\n# not a heading\n\`\`\`\n\n### Nested\n`;
    expect(extractDocToc(md)).toEqual([
      { id: "title", level: 1, text: "Title" },
      { id: "one", level: 2, text: "One" },
      { id: "nested", level: 3, text: "Nested" },
    ]);
  });
});
