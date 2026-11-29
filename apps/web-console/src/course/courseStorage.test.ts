/** @vitest-environment jsdom */
import { afterEach, describe, expect, it } from "vitest";
import {
  COURSE_PANEL_KEY,
  COURSE_PROGRESS_KEY,
  markModuleComplete,
  readCoursePanelState,
  readCourseProgress,
  shouldAutoExpandCourse,
  writeCoursePanelState,
  writeCourseProgress,
} from "./courseStorage";

afterEach(() => {
  localStorage.removeItem(COURSE_PROGRESS_KEY);
  localStorage.removeItem(COURSE_PANEL_KEY);
  localStorage.removeItem(`${COURSE_PROGRESS_KEY}.anon`);
  localStorage.removeItem(`${COURSE_PANEL_KEY}.anon`);
});

describe("courseStorage", () => {
  it("starts empty and wants auto-expand", () => {
    const progress = readCourseProgress();
    expect(progress.completedModules).toEqual([]);
    expect(shouldAutoExpandCourse(progress)).toBe(true);
  });

  it("marks modules complete", () => {
    markModuleComplete("m01-welcome");
    markModuleComplete("m01-welcome");
    expect(readCourseProgress().completedModules).toEqual(["m01-welcome"]);
    expect(shouldAutoExpandCourse(readCourseProgress())).toBe(false);
  });

  it("stores panel state", () => {
    writeCoursePanelState("minimized");
    expect(readCoursePanelState()).toBe("minimized");
  });

  it("persists dismissedAutoOpen", () => {
    writeCourseProgress({
      completedModules: [],
      currentModuleId: null,
      stepIndex: 0,
      dismissedAutoOpen: true,
    });
    expect(shouldAutoExpandCourse(readCourseProgress())).toBe(false);
  });
});
