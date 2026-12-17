import { useMutation } from "@tanstack/react-query";
import { Alert, Button, Popconfirm, Space, Typography } from "antd";
import { useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { exportPlatformBackup, importPlatformBackup } from "../../api/platformBackup";

export default function PlatformBackupPanel() {
  const { t } = useTranslation("system");
  const fileInputRef = useRef<HTMLInputElement | null>(null);
  const [feedback, setFeedback] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [pendingJson, setPendingJson] = useState<string | null>(null);
  const [previewText, setPreviewText] = useState<string | null>(null);
  const [fileName, setFileName] = useState("");
  const [warnings, setWarnings] = useState<string[]>([]);
  const selection = useRef(0);
  const exportLockRef = useRef(false);

  const exportMutation = useMutation({
    mutationFn: exportPlatformBackup,
    onSuccess: (data) => {
      const blob = new Blob([JSON.stringify(data, null, 2)], { type: "application/json" });
      const url = URL.createObjectURL(blob);
      const anchor = document.createElement("a");
      anchor.href = url;
      anchor.download = `ispf-platform-backup-${new Date().toISOString().slice(0, 19).replace(/[:T]/g, "-")}.json`;
      anchor.click();
      URL.revokeObjectURL(url);
      setFeedback(t("backup.exportDone", { count: data.nodeCount ?? 0 }));
      setError(null);
    },
    onError: (err: Error) => setError(err.message),
    onSettled: () => {
      exportLockRef.current = false;
    },
  });

  const startExport = () => {
    if (exportLockRef.current) return;
    exportLockRef.current = true;
    exportMutation.mutate(undefined);
  };

  const preview = async (file: File) => {
    const request = ++selection.current;
    setFileName(file.name);
    setPendingJson(null);
    setPreviewText(null);
    setWarnings([]);
    setError(null);
    setFeedback(null);
    try {
      const json = await file.text();
      if (request !== selection.current) return;
      JSON.parse(json);
      const result = await importPlatformBackup(json, true);
      if (request !== selection.current) return;
      setPreviewText(t("backup.previewResult", {
        ...result.preview,
        warnings: result.preview.warnings.length,
      }));
      setWarnings(result.preview.warnings);
      setPendingJson(json);
    } catch (reason) {
      if (request !== selection.current) return;
      setError(reason instanceof SyntaxError ? t("backup.invalidJson") : [t("backup.previewFailed"), reason instanceof Error ? reason.message : ""].filter(Boolean).join(" "));
    }
  };

  const importMutation = useMutation({
    mutationFn: (json: string) => importPlatformBackup(json, false),
    onSuccess: (result) => {
      setFeedback(
        t("backup.importDone", {
          created: result.created,
          updated: result.updated,
          skipped: result.skipped,
        })
      );
      setFileName("");
      setWarnings([]);
      setPendingJson(null);
      setPreviewText(null);
      setError(null);
    },
    onError: (err: Error) => setError(err.message),
  });

  return (
    <section className="panel-card platform-backup-panel">
      <Typography.Title level={5} style={{ marginTop: 0 }}>
        {t("backup.title")}
      </Typography.Title>
      <Typography.Paragraph type="secondary">{t("backup.subtitle")}</Typography.Paragraph>
      {feedback && <Alert type="success" showIcon title={feedback} style={{ marginBottom: 12 }} />}
      {error && <Alert type="error" showIcon title={error} style={{ marginBottom: 12 }} />}
      <div role="status">{fileName}</div>
      {warnings.map((warning, index) => <Alert type="warning" key={index} title={warning} />)}
      {previewText && <Alert showIcon title={previewText} style={{ marginBottom: 12 }} />}
      <Space wrap>
        <Button type="primary" loading={exportMutation.isPending} onClick={startExport}>
          {t("backup.export")}
        </Button>
        <Button disabled={importMutation.isPending} onClick={() => fileInputRef.current?.click()}>{t("backup.chooseFile")}</Button>
        <input
          ref={fileInputRef}
          type="file"
          accept="application/json,.json"
          hidden
          onChange={ (event) => {
            const file = event.target.files?.[0];
            event.target.value = "";
            if (!file) {
              return;
            }
            void preview(file);
          }}
        />
        {pendingJson && (
          <Popconfirm
            title={t("backup.confirm", { fileName })}
            onConfirm={() => importMutation.mutate(pendingJson)}
            disabled={importMutation.isPending}
          >
            <Button danger loading={importMutation.isPending}>{t("backup.importApply")}</Button>
          </Popconfirm>
        )}
      </Space>
    </section>
  );
}
