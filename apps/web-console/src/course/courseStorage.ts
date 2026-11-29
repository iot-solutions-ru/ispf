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

export function readCourseProgress(): CourseProgress {
  const raw = readRaw(COURSE_PROGRESS_KEY);
  if (!raw) {
    return { ...EMPTY_PROGRESS };
  }
  try {
    const parsed = JSON.parse(raw) as Partial<CourseProgress>;
    return {
      completedModules: Array.isArray(parsed.completedModules)
        ? parsed.completedModules.filter((id): id is string => typeof id === "string")
        : [],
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
  writeRaw(COURSE_PROGRESS_KEY, JSON.stringify(progress));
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
  const raw = readRaw(COURSE_PANEL_KEY);
  if (raw === "expanded" || raw === "minimized") {
    return raw;
  }
  // Migrate old first-run panel preference if present.
  const legacy = readRaw("ispf.firstRun.panel.v1");
  if (legacy === "expanded" || legacy === "minimized") {
    return legacy;
  }
  return "expanded";
}

export function writeCoursePanelState(state: PanelState): void {
  writeRaw(COURSE_PANEL_KEY, state);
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
