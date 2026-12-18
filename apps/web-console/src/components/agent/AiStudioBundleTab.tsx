import { useRef, useState } from "react";
import { UploadOutlined } from "@ant-design/icons";
import { Alert, Button, Input, Popconfirm, Space } from "antd";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import {
  dryRunAiDeploy,
  generateAiBundle,
  validateAiBundle,
} from "../../api/ai";
import { fetchDeployHistory, rollbackDeploy } from "../../api/applications";
import { importPackage } from "../../api/packages";
import { useAgentChat } from "../../context/useAgentChat";
import DeployAuthorLabel from "../platform/DeployAuthorLabel";

interface AiStudioBundleTabProps {
  appId: string;
  setAppId: (value: string) => void;
  prompt: string;
  setPrompt: (value: string) => void;
  manifestText: string;
  setManifestText: (value: string) => void;
  validationText: string | null;
  setValidationText: (value: string | null) => void;
  dryRunText: string | null;
  setDryRunText: (value: string | null) => void;
}

export default function AiStudioBundleTab({
  appId,
  setAppId,
  prompt,
  setPrompt,
  manifestText,
  setManifestText,
  validationText,
  setValidationText,
  dryRunText,
  setDryRunText,
}: AiStudioBundleTabProps) {
  const { t } = useTranslation("ai");
  const { provider, providerLoading } = useAgentChat();
  const queryClient = useQueryClient();

  const historyQuery = useQuery({
    queryKey: ["deploy-history", appId.trim()],
    queryFn: () => fetchDeployHistory(appId.trim()),
    enabled: Boolean(appId.trim()),
  });

  const rollbackMutation = useMutation({
    mutationFn: (version: string) => rollbackDeploy(appId.trim(), version),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ["deploy-history", appId.trim()] });
      queryClient.invalidateQueries({ queryKey: ["objects"] });
    },
  });

  const validateMutation = useMutation({
    mutationFn: () => {
      const manifest = JSON.parse(manifestText) as unknown;
      return validateAiBundle(appId.trim(), manifest);
    },
    onSuccess: (data) => setValidationText(JSON.stringify(data, null, 2)),
  });

  const dryRunMutation = useMutation({
    mutationFn: () => {
      const manifest = JSON.parse(manifestText) as unknown;
      return dryRunAiDeploy(appId.trim(), manifest);
    },
    onSuccess: (data) => setDryRunText(JSON.stringify(data, null, 2)),
  });

  const generateMutation = useMutation({
    mutationFn: () => generateAiBundle(appId.trim(), prompt),
    onSuccess: (data) => {
      const artifact = data.artifact as Record<string, unknown> | undefined;
      if (data.publishable && artifact && Object.keys(artifact).length > 0) {
        setManifestText(JSON.stringify(artifact, null, 2));
      }
      setValidationText(JSON.stringify(data.validation, null, 2));
      setDryRunText(JSON.stringify(data.dryRun, null, 2));
    },
  });

  const publishMutation = useMutation({
    mutationFn: () => {
      const manifest = JSON.parse(manifestText) as unknown;
      return importPackage(appId.trim(), manifest);
    },
    onSuccess: () => { void queryClient.invalidateQueries({ queryKey: ["deploy-history", appId.trim()] }); },
  });

  const publishErrorText = publishMutation.error
    ? String(publishMutation.error)
    : null;
  const publishNeedsSignedLicense = Boolean(
    publishErrorText && /signed license|require-signed-bundles|403/i.test(publishErrorText)
  );

  const previewUrl = appId.trim()
    ? `/?mode=operator&app=${encodeURIComponent(appId.trim())}`
    : "/?mode=operator";

  const fileInput = useRef<HTMLInputElement>(null);
  const [reading, setReading] = useState(false);
  const [fileError, setFileError] = useState("");
  const busy = reading || generateMutation.isPending || validateMutation.isPending ||
    dryRunMutation.isPending || publishMutation.isPending || rollbackMutation.isPending;
  const disabled = busy || !appId.trim() || !manifestText.trim() || Boolean(fileError);
  function clearResults() {
    setValidationText(null);
    setDryRunText(null);
    setFileError("");
    generateMutation.reset();
    validateMutation.reset();
    dryRunMutation.reset();
    publishMutation.reset();
    rollbackMutation.reset();
  }

  return (
    <div className="studio-package">
      <section className="studio-package-inputs">
        <label>
          {t("bundle.appId")}
          <Input value={appId} disabled={busy} onChange={e => { clearResults(); setAppId(e.target.value); }} />
        </label>
        <label>
          {t("bundle.prompt")}
          <Input.TextArea rows={4} value={prompt} disabled={busy} onChange={e => setPrompt(e.target.value)} />
        </label>
        <Button type="primary" loading={generateMutation.isPending}
          disabled={busy || !provider?.available || !prompt.trim() || !appId.trim()}
          onClick={() => { clearResults(); generateMutation.mutate(); }}>
          {t("bundle.generate")}
        </Button>
        {!providerLoading && provider && !provider.available && <p className="op-muted">{t("bundle.manualHint")}</p>}
      </section>

      <section className="studio-manifest">
        <div className="studio-manifest-head">
          <label htmlFor="studio-manifest">{t("bundle.manifestJson")}</label>
          <Button icon={<UploadOutlined />} disabled={busy} onClick={() => fileInput.current?.click()}>
            {t("bundle.openFile")}
          </Button>
          <input
            type="file" hidden ref={fileInput}
            accept="application/json,.json"
            data-testid="bundle-manifest-file"
            onChange={async (event) => {
              const file = event.target.files?.[0];
              if (!file) return;
              setReading(true);
              clearResults();
              try {
                const text = await file.text();
                const parsed = JSON.parse(text) as Record<string, unknown>;
                if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) throw new Error(t("bundle.invalidFile"));
                setManifestText(JSON.stringify(parsed, null, 2));
                const op =
                  (parsed.operatorUi as { appId?: string } | undefined)?.appId
                  || (parsed.operatorManifest as { appId?: string } | undefined)?.appId;
                if (!appId.trim() && typeof op === "string" && op.trim()) {
                  setAppId(op.trim());
                }
              } catch (err) {
                setFileError(err instanceof SyntaxError ? t("bundle.invalidFile") : err instanceof Error ? err.message : String(err));
              } finally {
                setReading(false);
                event.target.value = "";
              }
            }}
          />
        </div>
        {fileError && <Alert type="error" showIcon title={fileError} />}
        <Input.TextArea id="studio-manifest" className="studio-json" rows={12} spellCheck={false}
          value={manifestText} disabled={busy} onChange={e => { clearResults(); setManifestText(e.target.value); }} />
        <Space wrap>
          <Button disabled={disabled} loading={validateMutation.isPending}
            onClick={() => { setValidationText(null); validateMutation.mutate(); }}>{t("bundle.validate")}</Button>
          <Button disabled={disabled} loading={dryRunMutation.isPending}
            onClick={() => { setDryRunText(null); dryRunMutation.mutate(); }}>{t("bundle.dryRun")}</Button>
          <Button disabled={!appId.trim()} href={previewUrl} target="_blank" rel="noreferrer">
            {t("bundle.operatorPreview")}
          </Button>
          <Popconfirm title={t("bundle.confirmPublish", { app: appId.trim() })} disabled={disabled}
            onConfirm={() => publishMutation.mutate()}>
            <Button type="primary" disabled={disabled} loading={publishMutation.isPending}>{t("bundle.publish")}</Button>
          </Popconfirm>
        </Space>
        {generateMutation.data && !generateMutation.data.publishable && (
          <Alert type="error" showIcon title={t("bundle.notPublishable")} />
        )}

        {(generateMutation.error || validateMutation.error || dryRunMutation.error || publishMutation.error) && (
          <Alert
            type="error"
            showIcon
            title={String(
              generateMutation.error
                || validateMutation.error
                || dryRunMutation.error
                || publishMutation.error
            )}
            description={
              publishNeedsSignedLicense ? t("bundle.signedLicenseHint") : undefined
            }
          />
        )}

        {publishMutation.data && (
          <pre className="mono small">{JSON.stringify(publishMutation.data, null, 2)}</pre>
        )}
        {validationText && (
          <label className="full">
            {t("bundle.validationResult")}
            <Input.TextArea className="studio-json" rows={8} readOnly value={validationText} />
          </label>
        )}

        {dryRunText && (
          <label className="full">
            {t("bundle.dryRun")}
            <Input.TextArea className="studio-json" rows={8} readOnly value={dryRunText} />
          </label>
        )}
      </section>
      <section className="ai-studio-history">
        <h4>{t("bundle.deployHistory")}</h4>
        {historyQuery.error && <Alert type="error" showIcon title={String(historyQuery.error)}
          action={<Button onClick={() => void historyQuery.refetch()}>{t("common:action.retry")}</Button>} />}
        {historyQuery.isLoading && <p className="op-muted">{t("bundle.loadingHistory")}</p>}
        {historyQuery.data && historyQuery.data.length === 0 && (
          <p className="op-muted">{t("bundle.noDeployHistory")}</p>
        )}
        {historyQuery.data && historyQuery.data.length > 0 && (
          <ul className="deploy-history-list">
            {historyQuery.data.map((entry) => (
              <li key={entry.version}>
                <span>
                  v{entry.version}
                  {entry.active ? t("bundle.active") : ""}
                  {entry.deployedAt ? ` — ${entry.deployedAt}` : ""}
                </span>
                <DeployAuthorLabel entry={entry} />
                <Popconfirm title={t("bundle.confirmRollback", { app: appId.trim(), version: entry.version })}
                  disabled={entry.active || busy} onConfirm={() => rollbackMutation.mutate(entry.version)}>
                  <Button size="small" disabled={entry.active || busy}>{t("bundle.rollback")}</Button>
                </Popconfirm>
              </li>
            ))}
          </ul>
        )}
        {rollbackMutation.error && (
          <Alert type="error" showIcon title={String(rollbackMutation.error)} />
        )}
      </section>
    </div>
  );
}
