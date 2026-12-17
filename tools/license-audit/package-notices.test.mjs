import assert from "node:assert/strict";
import { test } from "node:test";
import { mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { createHash } from "node:crypto";
import { stageNotices } from "./package-notices.mjs";

test("stages complete reviewed applications and removes only failed runs", t => {
  const parent = mkdtempSync(path.join(tmpdir(), "ispf-notices-test-"));
  t.after(() => rmSync(parent, { recursive: true, force: true }));
  const output = stageNotices(parent, dir => {
    writeFileSync(path.join(dir, "legal-review.json"), JSON.stringify({ verdict: "CONDITIONAL_GO" }));
    writeFileSync(path.join(dir, "LEGAL-REVIEW.md"), "fixture");
    for (const name of ["web-console", "ispf-server-runtime", "driver-packs"]) {
      writeFileSync(path.join(dir, name + ".cdx.json"), JSON.stringify({
        bomFormat: "CycloneDX", components: [{ name }],
      }));
    }
  });
  const manifest = readFileSync(path.join(output, "SHA256SUMS"), "utf8").trim().split("\n");
  assert.ok(manifest.some(line => line.endsWith("  NOTICE")));
  for (const line of manifest) {
    const [digest, file] = line.split("  ");
    assert.equal(createHash("sha256").update(readFileSync(path.join(output, file))).digest("hex"), digest);
  }
  assert.throws(() => stageNotices(parent, dir => {
    writeFileSync(path.join(dir, "legal-review.json"), JSON.stringify({ verdict: "HOLD" }));
  }), /Inventory review required/);
  assert.throws(() => stageNotices(parent, () => { throw new Error("audit failed"); }), /audit failed/);
  assert.deepEqual(readdirSync(parent), [path.basename(output)]);
});
