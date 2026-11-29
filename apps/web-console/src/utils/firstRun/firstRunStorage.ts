/** Browser-local first-run tutor status (admin shell). */

export const FIRST_RUN_STORAGE_KEY = "ispf.firstRun.v1";
export const FIRST_RUN_STEP_KEY = "ispf.firstRun.step.v1";
export const FIRST_RUN_PANEL_KEY = "ispf.firstRun.panel.v1";
export const FIRST_RUN_REPLAY_EVENT = "ispf-first-run-replay";

export type FirstRunStatus = "pending" | "done" | "skipped";
export type FirstRunPanelState = "expanded" | "minimized";

export function isFirstRunStatus(value: string | null): value is FirstRunStatus {
  return value === "pending" || value === "done" || value === "skipped";
}

export function isFirstRunPanelState(value: string | null): value is FirstRunPanelState {
  return value === "expanded" || value === "minimized";
}

function readRaw(key: string): string | null {
  if (typeof window === "undefined") {
    return null;
  }
  try {
    return window.localStorage.getItem(key);
  } catch {
    return null;
  }
}

function writeRaw(key: string, value: string): void {
  if (typeof window === "undefined") {
    return;
  }
  try {
    window.localStorage.setItem(key, value);
  } catch {
    // private mode / blocked storage
  }
}

/** Missing key means the tutor has not been completed or skipped yet. */
export function readFirstRunStatus(): FirstRunStatus {
  const raw = readRaw(FIRST_RUN_STORAGE_KEY);
  return isFirstRunStatus(raw) ? raw : "pending";
}

export function writeFirstRunStatus(status: FirstRunStatus): void {
  writeRaw(FIRST_RUN_STORAGE_KEY, status);
}

export function shouldOfferFirstRun(status: FirstRunStatus): boolean {
  return status === "pending";
}

/** @deprecated use shouldOfferFirstRun */
export function shouldAutoOpenFirstRun(status: FirstRunStatus): boolean {
  return shouldOfferFirstRun(status);
}

export function readFirstRunStepIndex(stepCount: number): number {
  const raw = readRaw(FIRST_RUN_STEP_KEY);
  const parsed = raw != null ? Number.parseInt(raw, 10) : 0;
  if (!Number.isFinite(parsed) || parsed < 0) {
    return 0;
  }
  return Math.min(parsed, Math.max(0, stepCount - 1));
}

export function writeFirstRunStepIndex(stepIndex: number): void {
  writeRaw(FIRST_RUN_STEP_KEY, String(Math.max(0, Math.floor(stepIndex))));
}

/** Default expanded on first visit; remember minimize across reloads. */
export function readFirstRunPanelState(): FirstRunPanelState {
  const raw = readRaw(FIRST_RUN_PANEL_KEY);
  return isFirstRunPanelState(raw) ? raw : "expanded";
}

export function writeFirstRunPanelState(state: FirstRunPanelState): void {
  writeRaw(FIRST_RUN_PANEL_KEY, state);
}

export function resetFirstRunStatus(): void {
  writeFirstRunStatus("pending");
  writeFirstRunStepIndex(0);
  writeFirstRunPanelState("expanded");
}

/** System → Settings (and tests) call this to reopen the tutor. */
export function requestFirstRunReplay(): void {
  resetFirstRunStatus();
  if (typeof window !== "undefined") {
    window.dispatchEvent(new Event(FIRST_RUN_REPLAY_EVENT));
  }
}
