import { recordsEqual } from "../../utils/ui/record";
import { createContext } from "react";
import type { DataRecord } from "../../types";
import { historyStateEqual, type VariableHistoryState } from "./variableHistoryModel";

export interface EditorState {
  displayName: string;
  description: string;
  iconId: string | null;
  variables: Record<string, DataRecord>;
  variableHistory: Record<string, VariableHistoryState>;
}

interface Draft {
  state: EditorState;
  baseline: EditorState;
  revision: number;
}

export interface Submission {
  state: EditorState;
  baseline: EditorState;
}

// Live telemetry advances the baseline of untouched variables while a save is in flight.
// For submitted writes compare against the submitted value, including intentional reversions.
export function comparisonBase(pending: Draft, submitted?: Submission): EditorState {
  if (!submitted) return pending.baseline;
  const variables = { ...pending.baseline.variables };
  for (const [name, value] of Object.entries(submitted.state.variables)) {
    const original = submitted.baseline.variables[name];
    if (original && !recordsEqual(value, original)) variables[name] = value;
  }
  return { ...submitted.state, variables };
}

export function carryEdits(current: EditorState, base: EditorState, next: EditorState) {
  const merged = { ...next, variables: { ...next.variables }, variableHistory: { ...next.variableHistory } };
  let changed = false;
  for (const key of ["displayName", "description", "iconId"] as const) {
    if (current[key] === base[key] || current[key] === next[key]) continue;
    if (next[key] !== base[key]) return null;
    Object.assign(merged, { [key]: current[key] });
    changed = true;
  }
  for (const key of Object.keys(base.variables)) {
    if (!current.variables[key] || !base.variables[key]) continue;
    const value = current.variables[key];
    if (!Object.hasOwn(next.variables, key)) {
      if (!recordsEqual(value, base.variables[key]) ||
          !historyStateEqual(current.variableHistory[key], base.variableHistory[key])) return null;
      continue;
    }
    if (!recordsEqual(value, base.variables[key]) && !recordsEqual(value, next.variables[key])) {
      if (!recordsEqual(next.variables[key], base.variables[key])) return null;
      merged.variables[key] = value;
      changed = true;
    }
    const history = current.variableHistory[key];
    if (!historyStateEqual(history, base.variableHistory[key]) && !historyStateEqual(history, next.variableHistory[key])) {
      if (!historyStateEqual(next.variableHistory[key], base.variableHistory[key])) return null;
      merged.variableHistory[key] = history;
      changed = true;
    }
  }
  return changed ? merged : next;
}

export function withoutVariable(current: EditorState, name: string): EditorState {
  const variables = { ...current.variables };
  const variableHistory = { ...current.variableHistory };
  delete variables[name];
  delete variableHistory[name];
  return { ...current, variables, variableHistory };
}

/** One store per signed-in session. Only the path list is published to the sidebar. */
export class PropertyDrafts {
  private entries = new Map<string, Draft>();
  private paths: string[] = [];
  private listeners = new Set<() => void>();

  private refreshListeners = new Set<(path: string, value: Draft) => void>();

  onRefresh(listener: (path: string, value: Draft) => void) {
    this.refreshListeners.add(listener);
    return () => { this.refreshListeners.delete(listener); };
  }

  refresh(path: string, value: Draft) {
    this.update(path, value.state === value.baseline ? undefined : value);
    this.refreshListeners.forEach(listener => listener(path, value));
  }

  snapshot = () => this.paths;
  subscribe = (listener: () => void) => {
    this.listeners.add(listener);
    return () => { this.listeners.delete(listener); };
  };

  get(path: string) {
    return this.entries.get(path);
  }

  removeVariable(path: string, name: string) {
    const draft = this.entries.get(path);
    if (!draft) return;
    const baseline = withoutVariable(draft.baseline, name);
    const state = withoutVariable(draft.state, name);
    // Notify a reopened editor too, even if the original dialog has unmounted.
    this.refresh(path, { ...draft, state: carryEdits(state, baseline, baseline) ?? state, baseline });
  }

  reconcileDeletion(path: string, baseline: EditorState, revision: number) {
    const draft = this.entries.get(path);
    if (!draft || revision <= draft.revision) return;
    const state = carryEdits(draft.state, draft.baseline, baseline);
    if (state) this.refresh(path, { state, baseline, revision });
  }

  removeSubtrees(roots: string[]) {
    if (!roots.length) return;
    const removed = this.paths.filter(path => roots.some(root => path === root || path.startsWith(root + ".")));
    if (!removed.length) return;
    for (const path of removed) this.entries.delete(path);
    this.paths = Array.from(this.entries.keys());
    this.listeners.forEach(listener => listener());
  }

  update(path: string, draft?: Draft) {
    const existed = this.entries.has(path);
    if (draft) this.entries.set(path, draft);
    else this.entries.delete(path);
    if (existed === Boolean(draft)) return;
    this.paths = Array.from(this.entries.keys());
    this.listeners.forEach(listener => listener());
  }
}

export const PropertyDraftContext = createContext<PropertyDrafts | null>(null);

// A replica and the local cache can both predate a confirmed deletion.
export function editorAfterDeletion<T extends { object: { revision?: number | null }; variables: { name: string }[] }>(
  fetched: T, cached: T | null, name: string, beforeRefresh: number,
): T {
  const newest = cached && (cached.object.revision ?? 0) > (fetched.object.revision ?? 0) ? cached : fetched;
  // A higher revision alone may still predate the deletion. Only accept a
  // recreation after observing an intervening snapshot without the name.
  const other = newest === fetched ? cached : fetched;
  if (other && (other.object.revision ?? 0) > beforeRefresh &&
      (newest.object.revision ?? 0) > (other.object.revision ?? 0) &&
      !other.variables.some(variable => variable.name === name)) return newest;
  if (!newest.variables.some(variable => variable.name === name)) return newest;
  return { ...newest, variables: newest.variables.filter(variable => variable.name !== name) };
}
