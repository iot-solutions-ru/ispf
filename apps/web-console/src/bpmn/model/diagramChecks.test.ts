/** @vitest-environment jsdom */
import { expect, it } from "vitest";
import { branchIssue, checkBpmnXml, connectionIssue } from "./diagramChecks";
import { deserializeWorkflowDiagram } from "./deserialize";
import { serializeWorkflowDiagram } from "./serialize";
import { flowRoute } from "../edgeGeometry";

const documentXml = `<definitions xmlns:ispf="http://ispf.io/bpmn"><process id="p">
  <startEvent id="s"/><exclusiveGateway id="g"/><endEvent id="yes"/><endEvent id="no"/>
  <sequenceFlow id="entry" sourceRef="s" targetRef="g"/>
  <sequenceFlow id="approved" sourceRef="g" targetRef="yes" ispf:conditionExpression="approved"/>
  <sequenceFlow id="fallback" sourceRef="g" targetRef="no" ispf:default="TRUE"/>
</process></definitions>`;

it("distinguishes malformed XML, missing starts and unresolved references", () => {
  expect(checkBpmnXml("  \n ")).toBeNull();
  expect(checkBpmnXml("<definitions>")).toBe("invalidXml");
  expect(checkBpmnXml("<process/>")).toBe("missingStart");
  expect(checkBpmnXml(documentXml.replace('targetRef="g"', 'targetRef="unknown"'))).toBe("brokenFlow");
  expect(checkBpmnXml(documentXml)).toBeNull();
});

it("checks direction and duplicates without rejecting normal outgoing branches", () => {
  const d = deserializeWorkflowDiagram(documentXml);
  expect(connectionIssue(d, "yes")).toBe("fromEnd");
  expect(connectionIssue(d, "g", "s")).toBe("toStart");
  expect(connectionIssue(d, "g", "yes")).toBe("duplicate");
  expect(connectionIssue(d, "s", "no")).toBeNull();
});

it("preserves condition aliases and identifies default conflicts per source", () => {
  const d = deserializeWorkflowDiagram(documentXml);
  const [entry, approved, fallback] = deserializeWorkflowDiagram(serializeWorkflowDiagram(d)).edges;
  expect(approved.condition).toBe("approved");
  expect(fallback.isDefault).toBe(true);
  expect(branchIssue(entry, d.edges)).toBeNull();
  expect(branchIssue(approved, d.edges)).toBe("otherDefault");
  expect(branchIssue(approved, [approved])).toBe("clearCondition");
  expect(branchIssue({ ...fallback, condition: "ignored" }, d.edges)).toBe("ignored");
});

it("detours around a middle node and writes the same bends to BPMN DI", () => {
  const d = deserializeWorkflowDiagram(documentXml);
  const [, gateway, yes, no] = d.nodes;
  expect(flowRoute(gateway, yes, d.nodes)).toHaveLength(2);
  const route = flowRoute(gateway, no, d.nodes);
  expect(route).toHaveLength(4);
  expect(route[1].y).toBeLessThan(yes.y);
  const xml = serializeWorkflowDiagram(d);
  const doc = new DOMParser().parseFromString(xml, "application/xml");
  const waypoints = doc.querySelector('[bpmnElement="fallback"]')?.children;
  expect(Array.from(waypoints ?? [], p => [Number(p.getAttribute("x")), Number(p.getAttribute("y"))]))
    .toEqual(route.map(p => [Math.round(p.x), Math.round(p.y)]));
});
