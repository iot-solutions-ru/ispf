import { useCallback, useEffect, useState } from "react";
import { request } from "../../api/httpClient";

type Props = {
  path: string;
  title?: string;
  onClose?: () => void;
  onOpenProperties?: () => void;
};

/**
 * Э1 MVP editor: JSON document + validate/compile/run. Visual flow canvas is Э2.
 */
export function SimModelEditorPanel({ path, title, onClose, onOpenProperties }: Props) {
  const [text, setText] = useState("{}");
  const [status, setStatus] = useState("");
  const [runResult, setRunResult] = useState<string>("");
  const [busy, setBusy] = useState(false);

  const load = useCallback(async () => {
    setBusy(true);
    try {
      const res = await request<{ document: unknown }>(
        `/api/v1/sim/models/by-path?path=${encodeURIComponent(path)}`,
      );
      setText(JSON.stringify(res.document ?? {}, null, 2));
      setStatus("Loaded");
    } catch (e) {
      setStatus(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }, [path]);

  useEffect(() => {
    void load();
  }, [load]);

  async function save() {
    setBusy(true);
    try {
      const document = JSON.parse(text) as Record<string, unknown>;
      await request(`/api/v1/sim/models/by-path?path=${encodeURIComponent(path)}`, {
        method: "PUT",
        body: JSON.stringify(document),
      });
      setStatus("Saved");
    } catch (e) {
      setStatus(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  async function validate() {
    setBusy(true);
    try {
      const document = JSON.parse(text) as Record<string, unknown>;
      const res = await request<{ valid: boolean; errors: unknown[] }>("/api/v1/sim/models/validate", {
        method: "POST",
        body: JSON.stringify(document),
      });
      setStatus(res.valid ? "Valid" : `Invalid: ${JSON.stringify(res.errors)}`);
    } catch (e) {
      setStatus(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  async function runQueued() {
    setBusy(true);
    try {
      const document = JSON.parse(text) as Record<string, unknown>;
      await request(`/api/v1/sim/models/by-path?path=${encodeURIComponent(path)}`, {
        method: "PUT",
        body: JSON.stringify(document),
      });
      const res = await request<Record<string, unknown>>("/api/v1/sim/experiments", {
        method: "POST",
        body: JSON.stringify({
          modelPath: path,
          async: true,
          seed: 1,
          params: {},
        }),
      });
      setRunResult(JSON.stringify(res, null, 2));
      setStatus(`Queued ${String(res.status)} runId=${String(res.runId ?? "")}`);
    } catch (e) {
      setStatus(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div style={{ display: "flex", flexDirection: "column", height: "100%", gap: 8, padding: 12 }}>
      <div style={{ display: "flex", gap: 8, alignItems: "center", flexWrap: "wrap" }}>
        <strong>{title || path}</strong>
        <button type="button" disabled={busy} onClick={() => void load()}>Reload</button>
        <button type="button" disabled={busy} onClick={() => void save()}>Save</button>
        <button type="button" disabled={busy} onClick={() => void validate()}>Validate</button>
        <button type="button" disabled={busy} onClick={() => void runQueued()}>Run (job)</button>
        {onOpenProperties ? <button type="button" onClick={onOpenProperties}>Properties</button> : null}
        {onClose ? <button type="button" onClick={onClose}>Close</button> : null}
      </div>
      <div style={{ color: "#666", fontSize: 13 }}>{status}</div>
      <textarea
        value={text}
        onChange={(e) => setText(e.target.value)}
        spellCheck={false}
        style={{ flex: 1, fontFamily: "ui-monospace, SFMono-Regular, Menlo, monospace", fontSize: 12 }}
      />
      {runResult ? (
        <pre style={{ maxHeight: 220, overflow: "auto", background: "#f6f6f6", padding: 8, fontSize: 12 }}>
          {runResult}
        </pre>
      ) : null}
      <div style={{ fontSize: 12, color: "#666" }}>
        Zone playback uses zoneTrace from run results. Full legacy nmtp-sim SPA is not in this repository —
        this panel is the in-repo Э1 UI (scenarios/compare/Excel via REST).
      </div>
    </div>
  );
}
