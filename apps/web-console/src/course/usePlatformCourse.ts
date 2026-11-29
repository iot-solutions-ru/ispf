import { useCallback, useEffect, useMemo, useState } from "react";
import { COURSE_MODULES, getCourseModule, getDefaultModuleId } from "./catalog";
import {
  COURSE_OPEN_EVENT,
  markModuleComplete,
  patchCourseProgress,
  readCoursePanelState,
  readCourseProgress,
  shouldAutoExpandCourse,
  writeCoursePanelState,
  type CoursePanelState,
} from "./courseStorage";
import type { CourseProgress } from "./types";

/**
 * Always-on interactive textbook for configurators in the admin shell.
 * `storageUser` forces a re-read when the signed-in user changes (hooks stay mounted).
 */
export function usePlatformCourse(enabled: boolean, storageUser?: string | null) {
  const [progress, setProgress] = useState<CourseProgress>(() => readCourseProgress());
  const [panel, setPanel] = useState<CoursePanelState>(() => {
    const stored = readCoursePanelState();
    if (shouldAutoExpandCourse(readCourseProgress()) && stored !== "minimized") {
      return "expanded";
    }
    return stored;
  });
  const [view, setView] = useState<"catalog" | "lesson">(() =>
    readCourseProgress().currentModuleId ? "lesson" : "catalog",
  );

  useEffect(() => {
    const nextProgress = readCourseProgress();
    setProgress(nextProgress);
    const stored = readCoursePanelState();
    if (shouldAutoExpandCourse(nextProgress) && stored !== "minimized") {
      setPanel("expanded");
    } else {
      setPanel(stored);
    }
    setView(nextProgress.currentModuleId ? "lesson" : "catalog");
  }, [storageUser]);

  useEffect(() => {
    const onOpen = () => {
      setProgress(readCourseProgress());
      writeCoursePanelState("expanded");
      setPanel("expanded");
      setView("catalog");
    };
    window.addEventListener(COURSE_OPEN_EVENT, onOpen);
    return () => window.removeEventListener(COURSE_OPEN_EVENT, onOpen);
  }, []);

  const setPanelState = useCallback((next: CoursePanelState) => {
    writeCoursePanelState(next);
    setPanel(next);
  }, []);

  const currentModuleId = progress.currentModuleId ?? getDefaultModuleId();
  const currentModule = useMemo(
    () => getCourseModule(currentModuleId) ?? COURSE_MODULES[0],
    [currentModuleId],
  );
  const stepCount = currentModule?.steps.length ?? 1;
  const stepIndex = Math.min(progress.stepIndex, Math.max(0, stepCount - 1));

  const openModule = useCallback((moduleId: string) => {
    const next = patchCourseProgress({
      currentModuleId: moduleId,
      stepIndex: 0,
    });
    setProgress(next);
    setView("lesson");
    setPanelState("expanded");
  }, [setPanelState]);

  const setStepIndex = useCallback((nextStep: number) => {
    const clamped = Math.max(0, Math.min(nextStep, stepCount - 1));
    setProgress(patchCourseProgress({
      currentModuleId,
      stepIndex: clamped,
    }));
  }, [currentModuleId, stepCount]);

  const completeCurrentModule = useCallback(() => {
    const next = markModuleComplete(currentModuleId);
    setProgress(next);
    setView("catalog");
  }, [currentModuleId]);

  return {
    active: enabled,
    expanded: enabled && panel === "expanded",
    view,
    setView,
    progress,
    modules: COURSE_MODULES,
    currentModule,
    stepIndex,
    completedCount: progress.completedModules.length,
    openModule,
    setStepIndex,
    completeCurrentModule,
    expand: useCallback(() => setPanelState("expanded"), [setPanelState]),
    minimize: useCallback(() => {
      setProgress(patchCourseProgress({ dismissedAutoOpen: true }));
      setPanelState("minimized");
    }, [setPanelState]),
  };
}
