/** Prepare an application inventory. Infrastructure images and Enterprise rights require separate verification. */
import { createHash } from "node:crypto";
import { execFileSync } from "node:child_process";
import { copyFileSync, mkdirSync, mkdtempSync, readFileSync, renameSync, rmSync, writeFileSync } from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const root = fileURLToPath(new URL("../../", import.meta.url));
function runChecks(staging) {
  for (const command of [["check-all.mjs"], ["generate-sbom.mjs", "--out", staging, "--no-docs"]]) {
    const [file, ...args] = command;
    execFileSync(process.execPath, [path.join(root, "tools/license-audit", file), ...args],
      { cwd: root, stdio: "inherit" });
  }
}

export function stageNotices(parent, check) {
  mkdirSync(parent, { recursive: true });
  const staging = mkdtempSync(path.join(parent, ".pending-"));
  try {
    check(staging);
    return publish(parent, staging);
  } catch (error) {
    // Only the private directory just created by mkdtemp belongs to this run.
    rmSync(staging, { recursive: true, force: true });
    throw error;
  }
}

function publish(parent, staging) {
  const read = file => readFileSync(path.join(staging, file));
  const review = JSON.parse(read("legal-review.json"));
  if (review.verdict !== "CONDITIONAL_GO") throw new Error("Inventory review required");
  const files = ["legal-review.json", "LEGAL-REVIEW.md"];
  for (const name of ["web-console", "ispf-server-runtime", "driver-packs"]) {
    const file = name + ".cdx.json";
    const bom = JSON.parse(read(file));
    if (bom.bomFormat !== "CycloneDX" || !Array.isArray(bom.components) || !bom.components.length) {
      throw new Error("Missing or incomplete inventory " + file);
    }
    files.push(file);
  }
  for (const file of ["LICENSE", "NOTICE", "LICENSE-COMMERCIAL.md", "LICENSE-DRIVER-APACHE-2.0.txt",
    "LICENSE-DRIVER-PUBLIC-DOMAIN.txt", "docs/en/third-party-notices.md", "docs/ru/third-party-notices.md"]) {
    mkdirSync(path.dirname(path.join(staging, file)), { recursive: true });
    copyFileSync(path.join(root, file), path.join(staging, file));
    files.push(file);
  }
  const sums = files.sort().map(file => createHash("sha256").update(read(file)).digest("hex") + "  " + file);
  writeFileSync(path.join(staging, "SHA256SUMS"), sums.join("\n") + "\n");
  const output = path.join(parent, "notices-" + path.basename(staging).slice(-6));
  renameSync(staging, output);
  return output;
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const output = stageNotices(path.join(root, "build", "commercial"), runChecks);
  console.log("Application notices ready for review", output);
}
