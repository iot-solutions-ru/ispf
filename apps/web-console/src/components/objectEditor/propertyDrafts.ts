import { createContext } from "react";
import type { DataRecord } from "../../types";
import type { VariableHistoryState } from "./variableHistoryModel";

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
