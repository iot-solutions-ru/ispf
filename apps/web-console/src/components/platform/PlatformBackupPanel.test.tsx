import { afterEach, describe, expect, it, vi } from "vitest";
import { act, cleanup, fireEvent, render, screen } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { importPlatformBackup } from "../../api/platformBackup";
import PlatformBackupPanel from "./PlatformBackupPanel";

vi.mock("../../api/platformBackup", () => ({
  importPlatformBackup: vi.fn(),
  exportPlatformBackup: vi.fn(),
}));
vi.mock("react-i18next", () => ({ useTranslation: () => ({ t: (key: string) => key }) }));

const result = {
  dryRun: true,
  preview: { nodeCount: 1, createCount: 0, updateCount: 1, warnings: ["Check changes"] },
  created: 0, updated: 0, skipped: 0,
};

function setup() {
  const { container } = render(
    <QueryClientProvider client={new QueryClient()}>
      <PlatformBackupPanel />
    </QueryClientProvider>,
  );
  const input = container.querySelector<HTMLInputElement>("input[type=file]")!;
  return (name: string, text: () => Promise<string>) =>
    fireEvent.change(input, { target: { files: [{ name, text }] } });
}

afterEach(() => {
  cleanup();
  vi.resetAllMocks();
});

describe("backup preview", () => {
  it("revokes the previous preview on invalid JSON", async () => {
    const choose = setup();
    vi.mocked(importPlatformBackup).mockResolvedValue(result);
    choose("valid.json", async () => "{}");
    await screen.findByText("Check changes");
    fireEvent.click(screen.getByText("backup.importApply"));
    await screen.findByText("backup.confirm");
    expect(importPlatformBackup).toHaveBeenCalledExactlyOnceWith("{}", true);
    choose("invalid.json", async () => "{");
    await screen.findByText("backup.invalidJson");
    expect(screen.queryByText("backup.importApply")).toBeNull();
    expect(importPlatformBackup).toHaveBeenCalledTimes(1);
  });

  it("ignores a slow file read after a later preview fails", async () => {
    const choose = setup();
    let resolve!: (value: string) => void;
    const slow = new Promise<string>(done => { resolve = done; });
    vi.mocked(importPlatformBackup).mockRejectedValue(new Error("Bad backup"));
    choose("slow.json", () => slow);
    choose("rejected.json", async () => "{}");
    await screen.findByText("backup.previewFailed Bad backup");
    await act(async () => resolve("{}"));
    expect(importPlatformBackup).toHaveBeenCalledExactlyOnceWith("{}", true);
    expect(screen.queryByText("backup.importApply")).toBeNull();
  });
});
