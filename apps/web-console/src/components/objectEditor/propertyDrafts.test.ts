import { describe, expect, it, vi } from "vitest";
import { historyStateFromVariable } from "./variableHistoryModel";
import { editorAfterDeletion, carryEdits, comparisonBase, PropertyDrafts } from "./propertyDrafts";

describe("property drafts", () => {
  it("isolates sessions and only publishes path changes", () => {
    const drafts = new PropertyDrafts();
    const listener = vi.fn();
    const unsubscribe = drafts.subscribe(listener);
    const baseline = { displayName: "Original", description: "", iconId: null, variables: {}, variableHistory: {} };
    const state = { ...baseline, displayName: "Pending" };
    drafts.update("root.a", { baseline, state, revision: 3 });
    const first = drafts.snapshot();
    drafts.update("root.a", { baseline, state: { ...state, description: "edit" }, revision: 3 });
    expect(drafts.snapshot()).toBe(first);
    expect(listener).toHaveBeenCalledTimes(1);
    expect(new PropertyDrafts().get("root.a")).toBeUndefined();
    expect(drafts.get("root.a")?.revision).toBe(3);
    drafts.update("root.a");
    expect(drafts.snapshot()).toEqual([]);
    expect(listener).toHaveBeenCalledTimes(2);
    unsubscribe();
    drafts.update("root.b", { baseline, state, revision: 9 });
    expect(listener).toHaveBeenCalledTimes(2);
  });
});

it("refreshes a reopened editor when an earlier save completes", () => {
  const drafts = new PropertyDrafts();
  const state = { displayName: "Saved", description: "", iconId: null, variables: {}, variableHistory: {} };
  drafts.update("root.a", { state, baseline: { ...state, displayName: "Old" }, revision: 1 });
  const listener = vi.fn();
  const stop = drafts.onRefresh(listener);
  const saved = { state, baseline: state, revision: 2 };
  drafts.refresh("root.a", saved);
  expect(listener).toHaveBeenCalledWith("root.a", saved);
  expect(drafts.snapshot()).toEqual([]);
  stop();
  drafts.refresh("root.a", saved);
  expect(listener).toHaveBeenCalledTimes(1);
});

it("separates telemetry during a save from deliberate changes after submission", () => {
  const reading = (value: number) => ({
    schema: { name: "v", fields: [{ name: "value", type: "DOUBLE" as const }] }, rows: [{ value }],
  });
  const initial = { displayName: "A", description: "", iconId: null, variableHistory: {},
    variables: { live: reading(1), edited: reading(10) } };
  const submission = { baseline: initial, state: { ...initial, variables: { live: reading(1), edited: reading(11) } } };
  const latest = { ...initial, variables: { live: reading(2), edited: reading(10) } };
  const pending = { state: latest, baseline: latest, revision: 1 };
  expect(comparisonBase(pending, submission).variables).toEqual({ live: reading(2), edited: reading(11) });
  expect(comparisonBase(pending)).toBe(latest);
});

it("removes a whole deleted subtree without selecting similarly named siblings", () => {
  const store = new PropertyDrafts();
  const state = { displayName: "A", description: "", iconId: null, variableHistory: {}, variables: {} };
  for (const path of ["root.a", "root.a.b.c", "root.ab", "root.x"]) store.update(path, { state, baseline: state, revision: 1 });
  const notify = vi.fn();
  store.subscribe(notify);
  store.removeSubtrees(["root.a", "root.x"]);
  expect(store.snapshot()).toEqual(["root.ab"]);
  expect(store.get("root.a.b.c")).toBeUndefined();
  expect(notify).toHaveBeenCalledTimes(1);
});

it("conflicts only when a deleted variable had local value or history edits", () => {
  const next = { displayName: "A", description: "", iconId: null, variableHistory: {}, variables: {} };
  const reading = { schema: { name: "v", fields: [{ name: "value", type: "DOUBLE" as const }] }, rows: [{ value: 1 }] };
  const history = historyStateFromVariable({});
  const base = { ...next, variables: { v: reading }, variableHistory: { v: history } };
  expect(carryEdits(base, base, next)).toBe(next);
  expect(carryEdits({ ...base, variables: { v: { ...reading, rows: [{ value: 2 }] } } }, base, next)).toBeNull();
  const changed = { ...history, historyEnabled: !history.historyEnabled };
  expect(carryEdits({ ...base, variableHistory: { v: changed } }, base, next)).toBeNull();
});

it("clears only a confirmed variable deletion in a reopened draft", () => {
  const store = new PropertyDrafts();
  const reading = (value: number) => ({
    schema: { name: "v", fields: [{ name: "value", type: "DOUBLE" as const }] }, rows: [{ value }],
  });
  const baseline = { displayName: "A", description: "", iconId: null, variableHistory: {},
    variables: { old: reading(1), kept: reading(2) } };
  const state = { ...baseline, variables: { old: reading(3), kept: reading(4) } };
  const refreshed = vi.fn();
  store.onRefresh(refreshed);
  store.update("root.a", { baseline, state, revision: 1 });
  store.removeVariable("root.a", "old");
  expect(store.get("root.a")?.state.variables).toEqual({ kept: reading(4) });
  expect(store.get("root.a")?.baseline.variables).toEqual({ kept: reading(2) });
  const fresh = { ...baseline, variables: { kept: reading(2) }, description: "after deletion" };
  store.reconcileDeletion("root.a", fresh, 2);
  store.reconcileDeletion("root.a", baseline, 1);
  expect(store.get("root.a")).toEqual({
    revision: 2, baseline: fresh, state: { ...fresh, variables: { kept: reading(4) } },
  });
  store.reconcileDeletion("root.a", { ...fresh, variables: { kept: reading(7) } }, 3);
  expect(store.get("root.a")?.revision).toBe(2);
  store.removeVariable("root.a", "kept");
  expect(store.snapshot()).toEqual([]);
  expect(refreshed).toHaveBeenCalledTimes(3);
});

it("keeps the newest revision without restoring a deletion from a stale replica or cache", () => {
  const old = { object: { revision: 3 }, variables: [{ name: "deleted" }] };
  const newer = { object: { revision: 5 }, variables: [...old.variables, { name: "kept" }] };
  for (const [fetched, cached] of [[old, newer], [newer, old]]) {
    expect(editorAfterDeletion(fetched, cached, "deleted", 5)).toEqual({
      object: { revision: 5 }, variables: [{ name: "kept" }],
    });
  }
  const recreated = { ...newer, object: { revision: 7 } };
  const absent = { object: { revision: 6 }, variables: [{ name: "kept" }] };
  for (const [fetched, cached] of [[recreated, newer], [old, recreated]]) {
    expect(editorAfterDeletion(fetched, cached, "deleted", 5).variables).toEqual(absent.variables);
  }
  expect(editorAfterDeletion(recreated, absent, "deleted", 5)).toBe(recreated);
  expect(editorAfterDeletion(absent, recreated, "deleted", 5)).toBe(recreated);
  expect(newer.variables).toHaveLength(2);
});
