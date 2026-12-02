import { afterEach, describe, expect, it } from "vitest";
import { cleanup, render, screen } from "@testing-library/react";
import { I18nextProvider, initReactI18next } from "react-i18next";
import i18n from "i18next";
import DeployAuthorLabel from "./DeployAuthorLabel";
import enPlatform from "../../locales/en/platform.json";

const testI18n = i18n.createInstance();

void testI18n.use(initReactI18next).init({
  lng: "en",
  fallbackLng: "en",
  resources: { en: { platform: enPlatform } },
  interpolation: { escapeValue: false },
});

function renderLabel(entry: Parameters<typeof DeployAuthorLabel>[0]["entry"]) {
  return render(
    <I18nextProvider i18n={testI18n}>
      <DeployAuthorLabel entry={entry} />
    </I18nextProvider>
  );
}

describe("DeployAuthorLabel", () => {
  afterEach(() => cleanup());

  it("shows author and actor kind", () => {
    renderLabel({ version: "1.0.0", deployedAt: "", active: true, deployedBy: "alice", actorKind: "ai_agent" });
    expect(screen.getByText("by alice · AI agent")).toBeTruthy();
  });

  it("marks rows recorded before authors were stored", () => {
    renderLabel({ version: "0.9.0", deployedAt: "", active: false });
    expect(screen.getByText("author not recorded")).toBeTruthy();
  });

  it("falls back to unknown for unrecognised actor kinds", () => {
    renderLabel({ version: "1.0.0", deployedAt: "", active: false, deployedBy: "bob", actorKind: "robot" });
    expect(screen.getByText("by bob · unknown client")).toBeTruthy();
  });
});
