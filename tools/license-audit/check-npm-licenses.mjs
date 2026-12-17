#!/usr/bin/env node
/**
 * Fail CI when npm lockfile has packages with unknown/missing license metadata.
 */
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const here = path.dirname(fileURLToPath(import.meta.url));
const lockPath = path.resolve(here, "../../apps/web-console/package-lock.json");
const lockDir = path.dirname(lockPath);

/** Upstream SPDX when npm metadata is incomplete (keep in sync with generate-sbom.mjs). */
const LICENSE_OVERRIDES = {
  "@mapbox/jsonlint-lines-primitives": "MIT",
  buffers: "MIT",
  "parse-cache-control": "MIT",
  /** First-party workspace package (file: link). */
  "@ispf/sim-viz": "AGPL-3.0",
  /** three.js — MIT; registered when pulled in via @ispf/sim-viz. */
  three: "MIT",
};

const FORBIDDEN = new Set(["UNLICENSED", "UNKNOWN", "MISSING"]);

/**
 * npm lock `link: true` stubs omit license; follow `resolved` to the real package.json.
 */
function licenseFromLinkedPackage(entry) {
  if (!entry?.link || !entry?.resolved) {
    return null;
  }
  const pkgJsonPath = path.resolve(lockDir, entry.resolved, "package.json");
  try {
    const pkg = JSON.parse(fs.readFileSync(pkgJsonPath, "utf8"));
    const lic = pkg?.license;
    if (!lic) {
      return null;
    }
    if (typeof lic === "string") {
      return lic;
    }
    if (Array.isArray(lic)) {
      return lic.join(" OR ");
    }
    if (typeof lic === "object" && lic.type) {
      return String(lic.type);
    }
  } catch {
    // Missing linked package on disk — fall through to MISSING / overrides.
  }
  return null;
}

function resolveLicense(name, entry) {
  if (LICENSE_OVERRIDES[name]) return LICENSE_OVERRIDES[name];
  const linked = licenseFromLinkedPackage(entry);
  if (linked) return linked;
  const lic = entry?.license;
  if (!lic) return "MISSING";
  if (Array.isArray(lic)) return lic.join(" OR ");
  return String(lic);
}

const lock = JSON.parse(fs.readFileSync(lockPath, "utf8"));
const packages = lock.packages ?? {};
const problems = [];

for (const [key, entry] of Object.entries(packages)) {
  if (!key) continue;
  const name = key.replace(/^node_modules\//, "");
  const license = resolveLicense(name, entry);
  if (FORBIDDEN.has(license) || license === "MISSING") {
    problems.push(`${name}: ${license}`);
  }
}

if (problems.length > 0) {
  console.error("npm license audit failed:");
  for (const line of problems) console.error(`  - ${line}`);
  process.exit(1);
}

console.log("npm license audit OK");
