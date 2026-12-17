import { Button, Drawer, Empty, Select, Space, Spin } from "antd";
import { useState } from "react";
import { useTranslation } from "react-i18next";
import { skipToken, useMutation, useQuery } from "@tanstack/react-query";
import { retryArchivedExport, notifyArchivedReport, ArchiveRequestError, archiveReport, downloadArchivedReport, listArchivedReports, readArchivedReport } from "../../api/reports";
import type { ReportExportFormat } from "../../api/reports";
import ReportExportControls from "./ReportExportControls";
import ReportResults from "./ReportResults";

interface Props {
  path: string;
  parameters: Record<string, unknown>;
  canCreate: boolean;
}

export default function ReportArchive(props: Props) {
  const { t } = useTranslation("report");
  const [open, setOpen] = useState(false);
  return <>
    <Button onClick={() => setOpen(true)}>{t("archive.title")}</Button>
    <Drawer title={t("archive.title")} open={open} onClose={() => setOpen(false)} size="large">
      {open && <ArchiveContent {...props} />}
    </Drawer>
  </>;
}

function ArchiveContent({ path, parameters, canCreate }: Props) {
  const { t, i18n } = useTranslation("report");
  const [selected, setSelected] = useState<string>();
  const [fallback, setFallback] = useState(false);
  const options = { gcTime: 0, retry: false, refetchOnWindowFocus: false, staleTime: 0 };
  const list = useQuery({ ...options, queryKey: ["report-archive", path], queryFn: () => listArchivedReports(path) });
  const entries = list.data ?? [];
  const entry = entries.find(item => item.id === selected) ?? entries[0];
  const result = useQuery({ ...options, queryKey: ["report-archive", path, entry?.id],
    queryFn: entry && !list.isError ? () => readArchivedReport(path, entry.id) : skipToken });
  const retryFile = useMutation({
    mutationFn: (id: string) => retryArchivedExport(path, id),
    onSuccess: async () => { await result.refetch(); },
  });
  const notify = useMutation({ mutationFn: (id: string) => notifyArchivedReport(path, id) });
  const delivery = result.data?.scheduled;
  const download = useMutation({
    mutationFn: (format: ReportExportFormat) => downloadArchivedReport(path, entry.id, format, () => setFallback(true)),
    onMutate: () => setFallback(false),
  });
  const create = useMutation({
    mutationFn: () => archiveReport(path, parameters),
    onSuccess: async item => {
      setFallback(false);
      download.reset();
      await list.refetch();
      setSelected(item.id);
    },
  });
  const error = (retryFile.variables === entry?.id ? retryFile.error : null) ?? (notify.variables === entry?.id ? notify.error : null) ?? create.error ?? list.error ?? result.error ?? download.error;
  const status = error instanceof ArchiveRequestError ? error.status : undefined;
  const message = status === 413 ? t("archive.tooLarge")
    : status === 403 || status === 404 ? t("archive.unavailable") : error?.message;
  const date = (timestamp: number) => new Date(timestamp).toLocaleString(i18n.language);
  return <Space orientation="vertical" size="middle" style={{ width: "100%" }}>
    <div>{t("archive.hint")}</div>
    <Button type="primary" loading={create.isPending} disabled={!canCreate || download.isPending}
      onClick={() => create.mutate()}>{t("archive.create")}</Button>
    <Button loading={list.isFetching || result.isFetching} onClick={() => { void list.refetch(); if (entry) void result.refetch(); }}>{t("archive.reload")}</Button>
    {message && <div role="alert" className="banner error">{message}</div>}
    {list.isLoading && <Spin />}
    {!list.isError && !list.isLoading && !entry && <Empty description={t("archive.empty")} />}
    {!list.isError && entry && <>
      <Select aria-label={t("archive.title")} style={{ width: "100%" }} value={entry.id}
        disabled={create.isPending || download.isPending}
        options={entries.map(item => ({ value: item.id, label: date(item.createdAt) + " · " +
          t("archive.rows", { count: item.rowCount }) + (item.truncated ? " +" : "") }))}
        onChange={id => { create.reset(); setSelected(id); setFallback(false); download.reset(); }} />
      <div className="hint">{t("archive.filter")}</div>
      <Space wrap>
        <span>{t("archive.expires", { date: date(entry.expiresAt) })}</span>
        <ReportExportControls disabled={!result.isSuccess || create.isPending} busy={download.isPending}
          onExport={format => { create.reset(); download.mutate(format); }} />
      </Space>
      {delivery && <Space wrap>
        <span>{t(delivery.ready ? "archive.savedFile" : "archive.notRendered", { format: delivery.format })}</span>
        {!delivery.ready && <Button loading={retryFile.isPending} onClick={() => retryFile.mutate(entry.id)}>
          {t("archive.retryFile")}
        </Button>}
        {delivery.canNotify && <Button loading={notify.isPending} onClick={() => notify.mutate(entry.id)}>
          {t("archive.notify")}
        </Button>}
        {notify.isSuccess && notify.variables === entry.id && <span role="status">{t("archive.sent")}</span>}
      </Space>}
      {fallback && <div role="status" className="banner warning">{t("ui.fallback")}</div>}
      {result.isLoading && <Spin />}
      {result.isSuccess && <ReportResults key={entry.id} result={result.data} receivedAt={entry.createdAt} archived />}
    </>}
  </Space>;
}
