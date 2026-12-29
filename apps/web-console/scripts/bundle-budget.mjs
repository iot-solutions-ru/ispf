#!/usr/bin/env node
/**
 * Enforce JS bundle size budget after `npm run build` (S21-05 / BL-95).
 */
import { readFileSync, readdirSync, statSync } from "node:fs";
import { join, dirname } from "node:path";
import { gzipSync } from "node:zlib";
import { fileURLToPath } from "node:url";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const distAssets = join(root, "dist", "assets");
const budget = JSON.parse(readFileSync(join(root, "scripts", "bundle-budget.json"), "utf8"));

function kb(size) {
  return Math.round(size / 1024);
}

const files = readdirSync(distAssets).filter((f) => f.endsWith(".js"));
let total = 0;
let entryKb = 0;
const failures = [];

for (const file of files) {
  const size = statSync(join(distAssets, file)).size;
  total += size;
  if (file.startsWith("index-")) {
    entryKb = Math.max(entryKb, kb(size));
  }
  for (const [prefix, maxKb] of Object.entries(budget.maxChunkKb ?? {})) {
    if (file.includes(prefix) && kb(size) > maxKb) {
      failures.push(`${file}: ${kb(size)} KB > ${maxKb} KB (${prefix})`);
    }
  }
}

// Keep locale data and the actual HTML entry graph visible alongside the JS caps.
const html = readFileSync(join(root, "dist", "index.html"), "utf8");
const initial = new Set([...html.matchAll(/(?:src|href)="[^"]*\/assets\/([^"/]+\.js)"/g)].map(match => match[1]));
const dictionaries = readdirSync(distAssets).filter(name => /^locale-.*\.json$/.test(name));
const languages = readdirSync(join(root, "src", "locales"), { withFileTypes: true })
  .filter(entry => entry.isDirectory())
  .map(entry => entry.name);
for (const lang of languages) {
  const file = dictionaries.find(name => name.startsWith("locale-" + lang + "-"));
  if (!file) failures.push("Missing dictionary for " + lang);
}
for (const [label, assets] of [["HTML scripts and preloads", initial], ["All locale JSON", dictionaries]]) {
  const data = Array.from(assets, file => readFileSync(join(distAssets, file)));
  const bytes = data.reduce((sum, raw) => sum + raw.length, 0);
  const compressed = data.reduce((sum, raw) => sum + gzipSync(raw).length, 0);
  console.log(`${label}: ${kb(bytes)} KiB, ${kb(compressed)} KiB gzip`);
}

const totalKb = kb(total);
console.log(`Bundle: ${files.length} JS files, total ${totalKb} KB, entry ${entryKb} KB`);

if (totalKb > budget.maxTotalJsKb) {
  failures.push(`total JS ${totalKb} KB > ${budget.maxTotalJsKb} KB`);
}
if (entryKb > budget.maxEntryJsKb) {
  failures.push(`entry JS ${entryKb} KB > ${budget.maxEntryJsKb} KB`);
}

if (failures.length > 0) {
  console.error("Bundle budget FAILED:");
  for (const line of failures) console.error(`  - ${line}`);
  process.exit(1);
}
console.log("Bundle budget OK");
