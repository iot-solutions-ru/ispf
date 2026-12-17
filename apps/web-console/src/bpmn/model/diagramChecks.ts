import type { FlowEdge, WorkflowDiagram } from "./types";
import { deserializeWorkflowDiagram } from "./deserialize";

export function checkBpmnXml(xml: string) {
  if (!xml.trim()) return "invalidXml";
  try {
    const diagram = deserializeWorkflowDiagram(xml);
    if (!diagram.nodes.some(node => node.type === "startEvent")) return "missingStart";
    const ids = new Set(diagram.nodes.map(node => node.id));
    if (diagram.edges.some(edge => !ids.has(edge.sourceRef) || !ids.has(edge.targetRef))) return "brokenFlow";
    return null;
  } catch {
    return "invalidXml";
  }
}

export function connectionIssue(diagram: WorkflowDiagram, source: string, target?: string) {
  if (diagram.nodes.some(node => node.id === source && node.type === "endEvent")) return "fromEnd";
  if (!target) return null;
  if (diagram.nodes.some(node => node.id === target && (node.type === "startEvent" || node.type === "boundaryEvent"))) {
    return "toStart";
  }
  if (diagram.edges.some(edge => edge.sourceRef === source && edge.targetRef === target)) return "duplicate";
  return null;
}

// BpmnProcess.resolveNext checks explicit defaults before unconditional fallbacks.
export function branchIssue(edge: FlowEdge, edges: FlowEdge[]) {
  const hasOtherDefault = edges.some(other => other.id !== edge.id && other.sourceRef === edge.sourceRef && other.isDefault);
  if (edge.isDefault && edge.condition?.trim()) return "ignored";
  if (hasOtherDefault) return "otherDefault";
  if (edge.condition?.trim()) return "clearCondition";
  return null;
}
