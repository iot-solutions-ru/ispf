# Marketplace pack skeleton (E4 draft)

`bundle.json` is a **draft** sketch of how a free sim-library listing could ship `simModels[]`. Only the **rail** template is inlined; `metadata.templateRoots` lists sibling JSON files that are **not** packaged yet. `listingSlug` is illustrative (`ispf-sim-library-templates-draft`).

This path is **not** wired to `POST .../marketplaces/.../install` in the E4 slice — deploy with the standard bundle API when testing. No SQL migrations: the skeleton is documentation-shaped, not an installable product pack.
