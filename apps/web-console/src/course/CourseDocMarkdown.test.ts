import { describe, expect, it } from "vitest";
import { extractDocToc } from "./docToc";

describe("course markdown helpers", () => {
  it("builds toc ids that match heading slugger", () => {
    const md = "# Title\n\n| A | B |\n| --- | --- |\n| 1 | 2 |\n\n## Section\n";
    expect(extractDocToc(md).map((item) => item.id)).toEqual(["title", "section"]);
  });
});
