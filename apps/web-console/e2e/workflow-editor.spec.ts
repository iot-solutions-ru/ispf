import { test, expect } from "@playwright/test";
import { expandTreeTo, mockAuthenticatedApi, seedAuthSession, selectTreeObjectByLabel } from "./fixtures/apiMocks";

const workflow = {
  path: "root.platform.workflows.review", title: "Order review", status: "DRAFT",
  instanceState: JSON.stringify({ instanceId: "test-instance", status: "FAILED" }),
  triggerJson: "{}", operatorAppId: null,
  bpmnXml: `<definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL" xmlns:ispf="http://ispf.io/bpmn">
    <process id="Review">
      <startEvent id="start" name="Order" />
      <exclusiveGateway id="check" name="Accepted?" />
      <endEvent id="done" name="Done" />
      <endEvent id="cancel" name="Declined" />
      <sequenceFlow id="entry" sourceRef="start" targetRef="check"/>
      <sequenceFlow id="approved" sourceRef="check" targetRef="done" ispf:conditionExpression="approved"/>
    </process>
  </definitions>`,
};

test.beforeEach(async ({ page }) => {
  await mockAuthenticatedApi(page);
  await seedAuthSession(page);
  await page.route("**/workflows/by-path?*", route => route.fulfill({ json: workflow }));
  await page.route("**/workflows/instances/test-instance/steps", route => route.fulfill({ json: [
    { id: "1", seq: 1, nodeId: "check", nodeType: "exclusiveGateway", status: "FAILED", errorJson: "Missing input" },
  ] }));
  await page.goto("/?mode=admin&lang=en");
  await expandTreeTo(page, "Workflows");
  await selectTreeObjectByLabel(page, "Order review");
  await page.getByRole("button", { name: "Editor", exact: true }).click();
  await expect(page.locator(".workflow-step-error")).toHaveText("Missing input");
  await page.locator(".workflow-shell").getByText("Editor", { exact: true }).click();
});

test("connect branches and keep the draft separate from the runnable version", async ({ page }) => {
  const panel = page.getByTestId("workflow-bpmn-editor-fs");
  const save = panel.getByRole("button", { name: "Save BPMN" });
  const start = panel.locator(".type-startEvent");
  const gateway = panel.locator(".type-exclusiveGateway");
  const ends = panel.locator(".type-endEvent");
  await start.click();
  await expect(save).toHaveCount(0);
  await panel.getByRole("button", { name: "Connect", exact: true }).click();
  await ends.first().click();
  await expect(panel.getByRole("alert")).toContainText("end event");
  await gateway.click();
  await start.click();
  await expect(panel.getByRole("alert")).toContainText("cannot target");
  await ends.first().click();
  await expect(panel.getByRole("alert")).toContainText("already exists");
  await ends.last().click();
  await expect(panel.locator(".workflow-flow-route")).toContainText("Accepted? → Declined");
  await panel.getByLabel("Default flow").check();
  await expect(panel.getByLabel("Flow condition")).toBeDisabled();
  const route = await panel.locator(".ispf-bpmn-edge.selected polyline[marker-end]").getAttribute("points");
  expect(route?.split(" ")).toHaveLength(4);
  await panel.getByRole("tab", { name: "XML source" }).click();
  const xml = panel.locator("textarea");
  await expect(xml).toHaveValue(/ispf:default="true"/);
  await expect(xml).toHaveValue(/ispf:condition="approved"/);
  await panel.getByRole("button", { name: "Exit fullscreen" }).click();
  await expect(page.locator(".ispf-bpmn-viewer .ispf-bpmn-edge polyline[marker-end]").last()).toHaveAttribute("points", route ?? "");
  await expect(page.locator(".workflow-shell").getByRole("button", { name: "Run", exact: true })).toBeDisabled();
});

test("reject malformed XML and preserve edits made while saving", async ({ page }) => {
  const panel = page.getByTestId("workflow-bpmn-editor-fs");
  await panel.getByRole("tab", { name: "XML source" }).click();
  const xml = panel.locator("textarea");
  const save = panel.getByRole("button", { name: "Save BPMN" });
  await xml.fill("<definitions>");
  await expect(save).toBeDisabled();
  await expect(panel.getByText(/Check the XML/)).toBeVisible();
  const snapshot = workflow.bpmnXml.replace("Order", "Request");
  await xml.fill(snapshot);
  let finish = () => {};
  const wait = new Promise<void>(resolve => { finish = resolve; });
  await page.route("**/workflows/by-path/bpmn?*", async route => {
    await wait;
    await route.fulfill({ json: { ...workflow, bpmnXml: snapshot } });
  });
  await save.click();
  const next = snapshot.replace("Request", "Shipment");
  await xml.fill(next);
  finish();
  await expect(save).toBeEnabled();
  await expect(xml).toHaveValue(next);
  page.once("dialog", dialog => dialog.dismiss());
  await panel.getByRole("button", { name: "Close", exact: true }).click();
  await expect(xml).toHaveValue(next);
});

test("cancel connection first, ignore invalid imports and drag in SVG coordinates", async ({ page }) => {
  const panel = page.getByTestId("workflow-bpmn-editor-fs");
  const start = panel.locator(".type-startEvent");
  await panel.getByRole("button", { name: "Connect", exact: true }).click();
  await start.click();
  await page.keyboard.press("Escape");
  await expect(panel).toBeVisible();
  await panel.locator("input[type=file]").setInputFiles({
    name: "broken.bpmn", mimeType: "text/xml", buffer: Buffer.from("<broken>"),
  });
  await expect(panel.getByRole("alert")).toContainText("Check the XML");
  await expect(panel.locator(".ispf-bpmn-node")).toHaveCount(4);
  await expect(panel.getByRole("button", { name: "Save BPMN" })).toHaveCount(0);
  await page.keyboard.press("Escape");
  const box = await start.boundingBox();
  if (!box) throw new Error("Missing start");
  await page.mouse.move(box.x + 15, box.y + 15);
  await page.mouse.down();
  await page.mouse.move(box.x + 15, box.y + 72, { steps: 4 });
  await page.mouse.up();
  const after = await start.boundingBox();
  expect(Math.abs((after?.y ?? 0) - box.y - 57)).toBeLessThan(2);
});
