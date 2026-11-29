/** @vitest-environment jsdom */
import { afterEach, describe, expect, it } from "vitest";
import {
  FIRST_RUN_PANEL_KEY,
  FIRST_RUN_STEP_KEY,
  FIRST_RUN_STORAGE_KEY,
  isFirstRunStatus,
  readFirstRunPanelState,
  readFirstRunStatus,
  readFirstRunStepIndex,
  resetFirstRunStatus,
  shouldOfferFirstRun,
  writeFirstRunPanelState,
  writeFirstRunStatus,
  writeFirstRunStepIndex,
} from "./firstRunStorage";

afterEach(() => {
  localStorage.removeItem(FIRST_RUN_STORAGE_KEY);
  localStorage.removeItem(FIRST_RUN_STEP_KEY);
  localStorage.removeItem(FIRST_RUN_PANEL_KEY);
});

describe("firstRunStorage", () => {
  it("treats missing key as pending", () => {
    expect(readFirstRunStatus()).toBe("pending");
    expect(shouldOfferFirstRun(readFirstRunStatus())).toBe(true);
  });

  it("persists done and skipped", () => {
    writeFirstRunStatus("done");
    expect(readFirstRunStatus()).toBe("done");
    expect(shouldOfferFirstRun("done")).toBe(false);

    writeFirstRunStatus("skipped");
    expect(readFirstRunStatus()).toBe("skipped");
    expect(shouldOfferFirstRun("skipped")).toBe(false);
  });

  it("reset restores pending expanded step 0", () => {
    writeFirstRunStatus("done");
    writeFirstRunStepIndex(5);
    writeFirstRunPanelState("minimized");
    resetFirstRunStatus();
    expect(readFirstRunStatus()).toBe("pending");
    expect(readFirstRunStepIndex(8)).toBe(0);
    expect(readFirstRunPanelState()).toBe("expanded");
  });

  it("clamps step index", () => {
    writeFirstRunStepIndex(99);
    expect(readFirstRunStepIndex(8)).toBe(7);
  });

  it("rejects unknown values", () => {
    expect(isFirstRunStatus("nope")).toBe(false);
    localStorage.setItem(FIRST_RUN_STORAGE_KEY, "nope");
    expect(readFirstRunStatus()).toBe("pending");
  });
});
