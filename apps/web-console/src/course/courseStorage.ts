import { getStoredSession } from "../auth/session";
import type { FirstRunPanelState as PanelState } from "../utils/firstRun/firstRunStorage";
import type { CourseProgress } from "./types";

export const COURSE_PROGRESS_KEY = "ispf.course.progress.v1";
export const COURSE_PANEL_KEY = "ispf.course.panel.v1";
export const COURSE_OPEN_EVENT = "ispf-course-open";

export type CoursePanelState = PanelState;

const EMPTY_PROGRESS: CourseProgress = {
  completedModules: [],
  currentModuleId: null,
  stepIndex: 0,
  dismissedAutoOpen: false,
};

const MAX_COMPLETED_MODULES = 64;

function scopeSuffix(): string {
  const username = getStoredSession()?.username?.trim();
  return username && username.length > 0 ? username : "anon";
}

function scopedKey(base: string): string {
  return `${base}.${scopeSuffix()}`;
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
    // ignore
  }
}

function removeRaw(key: string): void {
  if (typeof window === "undefined") {
    return;
  }
  try {
    window.localStorage.removeItem(key);
  } catch {
    // ignore
  }
}

function sanitizeCompleted(ids: unknown): string[] {
  if (!Array.isArray(ids)) {
    return [];
  }
  const out: string[] = [];
  for (const id of ids) {
    if (typeof id === "string" && id.trim() && !out.includes(id)) {
      out.push(id);
      if (out.length >= MAX_COMPLETED_MODULES) {
        break;
      }
    }
  }
  return out;
}

export function readCourseProgress(): CourseProgress {
  const raw = readRaw(scopedKey(COURSE_PROGRESS_KEY)) ?? readRaw(COURSE_PROGRESS_KEY);
  if (!raw) {
    return { ...EMPTY_PROGRESS };
  }
  try {
    const parsed = JSON.parse(raw) as Partial<CourseProgress>;
    return {
      completedModules: sanitizeCompleted(parsed.completedModules),
      currentModuleId: typeof parsed.currentModuleId === "string" ? parsed.currentModuleId : null,
      stepIndex: typeof parsed.stepIndex === "number" && parsed.stepIndex >= 0
        ? Math.floor(parsed.stepIndex)
        : 0,
      dismissedAutoOpen: Boolean(parsed.dismissedAutoOpen),
    };
  } catch {
    return { ...EMPTY_PROGRESS };
  }
}

export function writeCourseProgress(progress: CourseProgress): void {
  const sanitized: CourseProgress = {
    ...progress,
    completedModules: sanitizeCompleted(progress.completedModules),
  };
  writeRaw(scopedKey(COURSE_PROGRESS_KEY), JSON.stringify(sanitized));
}

export function patchCourseProgress(patch: Partial<CourseProgress>): CourseProgress {
  const next = { ...readCourseProgress(), ...patch };
  writeCourseProgress(next);
  return next;
}

export function markModuleComplete(moduleId: string): CourseProgress {
  const current = readCourseProgress();
  const completedModules = current.completedModules.includes(moduleId)
    ? current.completedModules
    : [...current.completedModules, moduleId];
  return patchCourseProgress({ completedModules });
}

export function readCoursePanelState(): PanelState {
  const raw = readRaw(scopedKey(COURSE_PANEL_KEY))
    ?? readRaw(COURSE_PANEL_KEY)
    ?? readRaw("ispf.firstRun.panel.v1");
  if (raw === "expanded" || raw === "minimized") {
    return raw;
  }
  return "minimized";
}

export function writeCoursePanelState(state: PanelState): void {
  writeRaw(scopedKey(COURSE_PANEL_KEY), state);
}

/** Drop course UI state for the current (or anonymous) browser user. */
export function clearCourseLocalState(): void {
  removeRaw(scopedKey(COURSE_PROGRESS_KEY));
  removeRaw(scopedKey(COURSE_PANEL_KEY));
  removeRaw(COURSE_PROGRESS_KEY);
  removeRaw(COURSE_PANEL_KEY);
}

/** Always reopen the textbook from System settings / help. */
export function requestCourseOpen(): void {
  writeCoursePanelState("expanded");
  if (typeof window !== "undefined") {
    window.dispatchEvent(new Event(COURSE_OPEN_EVENT));
  }
}

/** Should we auto-expand on first admin login? */
export function shouldAutoExpandCourse(progress: CourseProgress): boolean {
  return !progress.dismissedAutoOpen && progress.completedModules.length === 0;
}
