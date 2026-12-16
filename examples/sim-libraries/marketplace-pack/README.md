# Marketplace pack skeleton (E4)

`bundle.json` demonstrates how a **free sim-library listing** could ship `simModels[]` plus optional SQL marker tables. Only the **rail** template is inlined; other libraries stay as sibling JSON files until a packager merges them.

This path is **not** wired to `POST .../marketplaces/.../install` in the E4 slice — deploy with the standard bundle API when testing.