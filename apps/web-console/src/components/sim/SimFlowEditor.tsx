import cytoscape, { type Core } from "cytoscape";
import { useEffect, useRef, useState } from "react";
import {
  BLOCK_PALETTE,
  fromSimModel,
  nextBlockId,
  toSimModel,
  type SimModelFlowSlice,
} from "@ispf/sim-viz";

type Props = {
  document: SimModelFlowSlice;
  onDocumentChange: (next: SimModelFlowSlice) => void;
  height?: number;
};

/**
 * Visual flow editor (cytoscape) synced with sim-model-v1 flow + diagramJson.
 * Palette adds known block types; layout drag preserves structural next links.
 */
export function SimFlowEditor({ document, onDocumentChange, height = 420 }: Props) {
  const containerRef = useRef<HTMLDivElement | null>(null);
  const cyRef = useRef<Core | null>(null);
  const docRef = useRef(document);
  const onChangeRef = useRef(onDocumentChange);
  const syncingRef = useRef(false);
  const [paletteType, setPaletteType] = useState("Delay");

  docRef.current = document;
  onChangeRef.current = onDocumentChange;

  useEffect(() => {
    if (!containerRef.current) return;
    const cy = cytoscape({
      container: containerRef.current,
      style: [
        {
          selector: "node",
          style: {
            label: "data(label)",
            "text-valign": "center",
            "text-halign": "center",
            "background-color": "#2563eb",
            color: "#fff",
            "font-size": 10,
            width: 72,
            height: 40,
            shape: "roundrectangle",
          },
        },
        {
          selector: "edge",
          style: {
            width: 2,
            "line-color": "#94a3b8",
            "target-arrow-color": "#94a3b8",
            "target-arrow-shape": "triangle",
            "curve-style": "bezier",
          },
        },
      ],
      layout: { name: "preset" },
    });
    cy.on("dragfree", "node", () => {
      if (syncingRef.current) return;
      const diagram = fromSimModel(docRef.current);
      for (const n of diagram.nodes) {
        const ele = cy.getElementById(n.id);
        if (ele.nonempty()) {
          const pos = ele.position();
          n.x = pos.x;
          n.y = pos.y;
        }
      }
      onChangeRef.current(toSimModel(diagram, docRef.current));
    });
    cyRef.current = cy;
    return () => {
      cy.destroy();
      cyRef.current = null;
    };
  }, []);

  useEffect(() => {
    const cy = cyRef.current;
    if (!cy) return;
    syncingRef.current = true;
    const diagram = fromSimModel(document);
    const nodeIds = new Set(diagram.nodes.map((n) => n.id));
    const seenEdgeIds = new Set<string>();
    const safeEdges = diagram.edges.filter((e) => {
      if (!nodeIds.has(e.target) || !nodeIds.has(e.source)) {
        return false;
      }
      if (seenEdgeIds.has(e.id)) {
        return false;
      }
      seenEdgeIds.add(e.id);
      return true;
    });
    cy.elements().remove();
    cy.add(
      diagram.nodes.map((n) => ({
        group: "nodes",
        data: { id: n.id, label: `${n.id}\n${n.blockType}` },
        position: { x: n.x, y: n.y },
      })),
    );
    cy.add(
      safeEdges.map((e) => ({
        group: "edges",
        data: { id: e.id, source: e.source, target: e.target },
      })),
    );
    syncingRef.current = false;
  }, [document]);

  function addPaletteBlock() {
    const diagram = fromSimModel(docRef.current);
    const id = nextBlockId(paletteType, diagram.nodes.map((n) => n.id));
    const raw: Record<string, unknown> = { id, block: paletteType };
    if (paletteType === "Delay") {
      raw.delay = 1;
    }
    if (paletteType === "Source") {
      raw.interarrival = 10;
    }
    diagram.nodes.push({
      id,
      blockType: paletteType,
      x: 40 + (diagram.nodes.length % 4) * 140,
      y: 40 + Math.floor(diagram.nodes.length / 4) * 90,
      raw,
    });
    onChangeRef.current(toSimModel(diagram, docRef.current));
  }

  return (
    <div style={{ display: "flex", flexDirection: "column", gap: 8, height: "100%", minHeight: 0 }}>
      <div style={{ display: "flex", gap: 8, alignItems: "center", flexWrap: "wrap", fontSize: 12 }}>
        <label>
          Palette{" "}
          <select value={paletteType} onChange={(e) => setPaletteType(e.target.value)}>
            {BLOCK_PALETTE.map((b) => (
              <option key={b} value={b}>
                {b}
              </option>
            ))}
          </select>
        </label>
        <button type="button" onClick={addPaletteBlock}>
          Add block
        </button>
        <span style={{ color: "#666" }}>Drag nodes to update diagramJson; next links stay structural.</span>
      </div>
      <div
        ref={containerRef}
        style={{
          width: "100%",
          flex: 1,
          minHeight: height,
          border: "1px solid #ddd",
          borderRadius: 4,
          background: "#fafafa",
        }}
      />
    </div>
  );
}
