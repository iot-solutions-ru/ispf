import { useMemo } from "react";
import { useTranslation } from "react-i18next";
import { ObjectPathField } from "../../ui/index";
import { formatPlatformRef, parsePlatformRef } from "../../utils/platform/platformRef";

export type SimBindingRow = {
  toParam?: string;
  toInit?: string;
  /** PlatformRef string or structured source object. */
  from?: string | Record<string, unknown>;
};

export type SimPopulationRow = {
  resourceId?: string;
  agentType?: string;
  from?: {
    sourcePathPattern?: string;
    objectTypes?: string[];
    templateId?: string;
    alias?: string;
  };
};

type Props = {
  bindings: SimBindingRow[];
  population: SimPopulationRow[];
  onBindingsChange: (next: SimBindingRow[]) => void;
  onPopulationChange: (next: SimPopulationRow[]) => void;
};

const OBJECT_TYPE_OPTIONS = ["CUSTOM", "INSTANCE", "SINGLETON", "FOLDER", "DEVICE"] as const;

function platformRefParts(from: SimBindingRow["from"]): { objectPath: string; variableName: string } {
  if (typeof from === "string") {
    const parsed = parsePlatformRef(from);
    if (!parsed || parsed.kind !== "variable") {
      return { objectPath: "", variableName: "" };
    }
    const objectPath = !parsed.object || parsed.object === "@" ? "" : parsed.object;
    return { objectPath, variableName: parsed.name };
  }
  if (from && typeof from === "object") {
    const kind = String(from.kind ?? "platformRef");
    if (kind === "platformRef" || kind === "ref") {
      const ref = String(from.ref ?? from.platformRef ?? "");
      return platformRefParts(ref);
    }
    if (kind === "historyAggregate") {
      return {
        objectPath: String(from.objectPath ?? ""),
        variableName: String(from.variableName ?? ""),
      };
    }
  }
  return { objectPath: "", variableName: "" };
}

function toPlatformRef(objectPath: string, variableName: string): string {
  if (!variableName.trim()) {
    return "";
  }
  const object = !objectPath.trim() || objectPath.trim() === "self" ? "@" : objectPath.trim();
  return formatPlatformRef({ object, kind: "variable", name: variableName.trim(), field: "value" });
}

/**
 * Minimal editors for sim-model-v1 {@code bindings} (PlatformRef) and {@code population} (Object Query from-spec).
 */
export function SimTwinBindingsEditor({
  bindings,
  population,
  onBindingsChange,
  onPopulationChange,
}: Props) {
  const { t } = useTranslation("common");

  const bindingRows = useMemo(() => (Array.isArray(bindings) ? bindings : []), [bindings]);
  const populationRows = useMemo(() => (Array.isArray(population) ? population : []), [population]);

  const updateBinding = (index: number, patch: Partial<SimBindingRow>) => {
    const next = bindingRows.map((row, i) => (i === index ? { ...row, ...patch } : row));
    onBindingsChange(next);
  };

  const updatePopulation = (index: number, patch: Partial<SimPopulationRow>) => {
    const next = populationRows.map((row, i) => (i === index ? { ...row, ...patch } : row));
    onPopulationChange(next);
  };

  const updatePopulationFrom = (
    index: number,
    patch: Partial<NonNullable<SimPopulationRow["from"]>>,
  ) => {
    const row = populationRows[index] ?? {};
    updatePopulation(index, { from: { ...(row.from ?? {}), ...patch } });
  };

  return (
    <div style={{ display: "flex", flexDirection: "column", gap: 16, overflow: "auto" }}>
      <section>
        <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", gap: 8 }}>
          <h3 style={{ margin: 0 }}>{t("sim.bindings.title")}</h3>
          <button
            type="button"
            onClick={() => onBindingsChange([...bindingRows, { toParam: "", from: "" }])}
          >
            {t("sim.bindings.add")}
          </button>
        </div>
        <p style={{ margin: "4px 0 8px", color: "#666", fontSize: 13 }}>{t("sim.bindings.hint")}</p>
        {bindingRows.length === 0 ? (
          <div style={{ color: "#888", fontSize: 13 }}>{t("sim.bindings.empty")}</div>
        ) : (
          bindingRows.map((row, index) => {
            const parts = platformRefParts(row.from);
            return (
              <div
                key={`binding-${index}`}
                style={{
                  border: "1px solid #ddd",
                  borderRadius: 4,
                  padding: 10,
                  marginBottom: 8,
                  display: "grid",
                  gap: 8,
                  gridTemplateColumns: "1fr 1fr",
                }}
              >
                <label style={{ display: "flex", flexDirection: "column", gap: 4 }}>
                  <span>{t("sim.bindings.toParam")}</span>
                  <input
                    value={row.toParam ?? ""}
                    onChange={(e) => updateBinding(index, { toParam: e.target.value })}
                    placeholder="craneCount"
                  />
                </label>
                <label style={{ display: "flex", flexDirection: "column", gap: 4 }}>
                  <span>{t("sim.bindings.toInit")}</span>
                  <input
                    value={row.toInit ?? ""}
                    onChange={(e) => updateBinding(index, { toInit: e.target.value })}
                    placeholder="store.inventory"
                  />
                </label>
                <div style={{ gridColumn: "1 / -1" }}>
                  <ObjectPathField
                    label={t("sim.bindings.objectPath")}
                    value={parts.objectPath}
                    allowManual
                    onChange={(path) =>
                      updateBinding(index, {
                        from: toPlatformRef(path, parts.variableName),
                      })
                    }
                  />
                </div>
                <label style={{ display: "flex", flexDirection: "column", gap: 4, gridColumn: "1 / -1" }}>
                  <span>{t("sim.bindings.variableName")}</span>
                  <input
                    value={parts.variableName}
                    onChange={(e) =>
                      updateBinding(index, {
                        from: toPlatformRef(parts.objectPath, e.target.value),
                      })
                    }
                    placeholder="temperature"
                  />
                </label>
                <div style={{ gridColumn: "1 / -1", display: "flex", justifyContent: "space-between", gap: 8 }}>
                  <code style={{ fontSize: 12, color: "#555" }}>
                    {typeof row.from === "string" ? row.from : JSON.stringify(row.from ?? "")}
                  </code>
                  <button
                    type="button"
                    onClick={() => onBindingsChange(bindingRows.filter((_, i) => i !== index))}
                  >
                    {t("sim.bindings.remove")}
                  </button>
                </div>
              </div>
            );
          })
        )}
      </section>

      <section>
        <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", gap: 8 }}>
          <h3 style={{ margin: 0 }}>{t("sim.population.title")}</h3>
          <button
            type="button"
            onClick={() =>
              onPopulationChange([
                ...populationRows,
                {
                  resourceId: "",
                  from: {
                    sourcePathPattern: "root.platform.*",
                    objectTypes: ["CUSTOM"],
                  },
                },
              ])
            }
          >
            {t("sim.population.add")}
          </button>
        </div>
        <p style={{ margin: "4px 0 8px", color: "#666", fontSize: 13 }}>{t("sim.population.hint")}</p>
        {populationRows.length === 0 ? (
          <div style={{ color: "#888", fontSize: 13 }}>{t("sim.population.empty")}</div>
        ) : (
          populationRows.map((row, index) => {
            const objectTypes = row.from?.objectTypes ?? [];
            return (
              <div
                key={`population-${index}`}
                style={{
                  border: "1px solid #ddd",
                  borderRadius: 4,
                  padding: 10,
                  marginBottom: 8,
                  display: "grid",
                  gap: 8,
                  gridTemplateColumns: "1fr 1fr",
                }}
              >
                <label style={{ display: "flex", flexDirection: "column", gap: 4 }}>
                  <span>{t("sim.population.resourceId")}</span>
                  <input
                    value={row.resourceId ?? ""}
                    onChange={(e) => updatePopulation(index, { resourceId: e.target.value })}
                    placeholder="cranes"
                  />
                </label>
                <label style={{ display: "flex", flexDirection: "column", gap: 4 }}>
                  <span>{t("sim.population.agentType")}</span>
                  <input
                    value={row.agentType ?? ""}
                    onChange={(e) => updatePopulation(index, { agentType: e.target.value })}
                    placeholder="Wagon"
                  />
                </label>
                <label style={{ display: "flex", flexDirection: "column", gap: 4, gridColumn: "1 / -1" }}>
                  <span>{t("sim.population.sourcePathPattern")}</span>
                  <input
                    value={row.from?.sourcePathPattern ?? ""}
                    onChange={(e) => updatePopulationFrom(index, { sourcePathPattern: e.target.value })}
                    placeholder="root.platform.plant.units.*"
                  />
                </label>
                <label style={{ display: "flex", flexDirection: "column", gap: 4 }}>
                  <span>{t("sim.population.objectTypes")}</span>
                  <select
                    multiple
                    value={objectTypes}
                    onChange={(e) => {
                      const selected = Array.from(e.target.selectedOptions).map((o) => o.value);
                      updatePopulationFrom(index, { objectTypes: selected });
                    }}
                    style={{ minHeight: 72 }}
                  >
                    {OBJECT_TYPE_OPTIONS.map((type) => (
                      <option key={type} value={type}>
                        {type}
                      </option>
                    ))}
                  </select>
                </label>
                <label style={{ display: "flex", flexDirection: "column", gap: 4 }}>
                  <span>{t("sim.population.templateId")}</span>
                  <input
                    value={row.from?.templateId ?? ""}
                    onChange={(e) => updatePopulationFrom(index, { templateId: e.target.value || undefined })}
                    placeholder="optional"
                  />
                </label>
                <div style={{ gridColumn: "1 / -1", display: "flex", justifyContent: "flex-end" }}>
                  <button
                    type="button"
                    onClick={() => onPopulationChange(populationRows.filter((_, i) => i !== index))}
                  >
                    {t("sim.population.remove")}
                  </button>
                </div>
              </div>
            );
          })
        )}
      </section>
    </div>
  );
}
