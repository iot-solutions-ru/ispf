import AdminTable from "../ui/AdminTable";
import AdminSection from "../ui/AdminSection";
import { useId, useState } from "react";
import { useTranslation } from "react-i18next";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Alert, Button, Form, Input, Select, Space, Typography } from "antd";
import type { TableColumnsType } from "antd";
import {
  fetchPlatformAppSchedules,
  upsertPlatformAppSchedule,
  type PlatformAppSchedule,
} from "../../api/platformAppSchedules";
import { ObjectFunctionSelect, ObjectPathField } from "../../ui";

const DEFAULT_ACTION_JSON = '{"objectPath":"","functionName":""}';

function parseInvokeAction(json: string): { objectPath: string; functionName: string; hasObjectPath: boolean } {
  try {
    const parsed = JSON.parse(json) as Record<string, unknown>;
    return {
      objectPath: typeof parsed.objectPath === "string" ? parsed.objectPath : "",
      functionName: typeof parsed.functionName === "string" ? parsed.functionName : "",
      hasObjectPath: Object.prototype.hasOwnProperty.call(parsed, "objectPath"),
    };
  } catch {
    return { objectPath: "", functionName: "", hasObjectPath: false };
  }
}

function patchActionJson(
  json: string,
  patch: Partial<{ objectPath: string; functionName: string }>,
): string {
  try {
    const parsed = JSON.parse(json) as Record<string, unknown>;
    if (patch.objectPath !== undefined) parsed.objectPath = patch.objectPath;
    if (patch.functionName !== undefined) parsed.functionName = patch.functionName;
    return JSON.stringify(parsed);
  } catch {
    return JSON.stringify({
      objectPath: patch.objectPath ?? "",
      functionName: patch.functionName ?? "",
    });
  }
}

export default function PlatformSchedulesPanel() {
  const formId = useId();
  const { t } = useTranslation(["system", "platform"]);
  const tp = (key: string) => t(key, { ns: "platform" });
  const queryClient = useQueryClient();
  const [editing, setEditing] = useState<PlatformAppSchedule | null>(null);
  const [scheduleId, setScheduleId] = useState("");
  const [appId, setAppId] = useState("");
  const [intervalMs, setIntervalMs] = useState("60000");
  const [enabled, setEnabled] = useState(true);
  const [actionType, setActionType] = useState("invoke_function");
  const [actionJson, setActionJson] = useState(DEFAULT_ACTION_JSON);

  const schedulesQuery = useQuery({
    queryKey: ["platform-app-schedules"],
    queryFn: fetchPlatformAppSchedules,
  });

  const loadIntoForm = (row: PlatformAppSchedule) => {
    setEditing(row);
    setScheduleId(row.scheduleId);
    setAppId(row.appId);
    setIntervalMs(String(row.intervalMs));
    setEnabled(row.enabled);
    setActionType(row.actionType ?? "invoke_function");
    setActionJson(row.actionJson ?? DEFAULT_ACTION_JSON);
  };

  const resetForm = () => {
    setEditing(null);
    setScheduleId("");
    setAppId("");
    setIntervalMs("60000");
    setEnabled(true);
    setActionType("invoke_function");
    setActionJson(DEFAULT_ACTION_JSON);
  };

  const saveMutation = useMutation({
    mutationFn: () =>
      upsertPlatformAppSchedule({
        scheduleId: scheduleId.trim(),
        appId: appId.trim(),
        enabled,
        intervalMs: Number(intervalMs),
        action: { type: actionType.trim(), json: actionJson.trim() },
      }),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ["platform-app-schedules"] });
      resetForm();
    },
  });

  const invalidInterval = !Number.isSafeInteger(Number(intervalMs)) || Number(intervalMs) < 1;
  const invokeAction = parseInvokeAction(actionJson);
  const isReport = actionType.trim() === "archive_report";
  const showObjectPathField = !isReport && (actionType.trim() === "invoke_function" || invokeAction.hasObjectPath);
  let reportAction: Record<string, unknown> | null = null;
  if (isReport) {
    try {
      const parsed = JSON.parse(actionJson);
      if (parsed && typeof parsed === "object" && !Array.isArray(parsed)) reportAction = parsed;
    } catch { /* Keep incomplete JSON editable. */ }
  }
  const period = Number(reportAction?.periodMinutes ?? 0);
  const offset = Number(reportAction?.offsetMinutes ?? 0);
  const invalidWindow = (reportAction?.periodMinutes !== undefined &&
    (!Number.isInteger(reportAction.periodMinutes) || period < 1 || period > 525600)) ||
    (reportAction?.offsetMinutes !== undefined &&
      (!Number.isInteger(reportAction.offsetMinutes) || offset < 0 || offset >= period));
  const patchReport = (patch: Record<string, unknown>) => setActionJson(JSON.stringify({ ...reportAction, ...patch }));
  const columns: TableColumnsType<PlatformAppSchedule> = [
    {
      title: t("appSchedules.column.id"),
      dataIndex: "scheduleId",
      key: "scheduleId",
      sorter: (a, b) => a.scheduleId.localeCompare(b.scheduleId, undefined, { numeric: true }),
      render: (value: string) => <Typography.Text code>{value}</Typography.Text>,
    },
    {
      title: t("appSchedules.column.app"),
      dataIndex: "appId",
      key: "appId",
      sorter: (a, b) => a.appId.localeCompare(b.appId, undefined, { numeric: true }),
      render: (value: string) => <Typography.Text code>{value}</Typography.Text>,
    },
    {
      title: t("appSchedules.column.interval"),
      dataIndex: "intervalMs",
      key: "intervalMs",
      sorter: (a, b) => a.intervalMs - b.intervalMs,
      render: (value: number) => `${value.toLocaleString()} ms`,
    },
    {
      title: t("appSchedules.column.enabled"),
      dataIndex: "enabled",
      key: "enabled",
      sorter: (a, b) => Number(a.enabled) - Number(b.enabled),
      render: (value: boolean) => value ? t("appSchedules.yes") : t("appSchedules.no"),
    },
    {
      title: t("appSchedules.column.action"),
      dataIndex: "actionType",
      key: "actionType",
      render: (value: string | null | undefined, row) => <>
        <Typography.Text code>{value === "archive_report" ? t("appSchedules.report") : value ?? "—"}</Typography.Text>
        {row.lastError && <div role="alert" className="banner error">{row.lastError}</div>}
      </>,
    },
    {
      title: "",
      key: "actions",
      render: (_, row) => (
        <Button size="small" onClick={() => loadIntoForm(row)}>
          {t("appSchedules.edit")}
        </Button>
      ),
    },
  ];

  return (
    <AdminSection
      className="platform-schedules-panel"
      title={t("appSchedules.title")}
      description={t("appSchedules.subtitle")}
      actions={<Button loading={schedulesQuery.isFetching} onClick={() => schedulesQuery.refetch()}>{t("common:action.refresh")}</Button>}
    >

      {schedulesQuery.isLoading && <Typography.Text type="secondary">{t("appSchedules.loading")}</Typography.Text>}
      {schedulesQuery.error && (
        <Alert type="error" showIcon title={String(schedulesQuery.error)} />
      )}

      {schedulesQuery.data && (
        <div className="panel-card">
          <AdminTable<PlatformAppSchedule>
            preferenceKey="schedules"
            label={t("appSchedules.title")}
            rowKey="scheduleId"
            columns={columns}
            rows={schedulesQuery.data}
            empty={t("appSchedules.empty")}
            searchText={row => [row.scheduleId, row.appId, row.actionType, row.intervalMs, `${row.intervalMs.toLocaleString()} ms`].join(" ")}
          />
        </div>
      )}

      <div className="platform-schedules-form panel-card">
        <Typography.Title level={4}>{editing ? t("appSchedules.editTitle") : t("appSchedules.createTitle")}</Typography.Title>
        <Form layout="vertical">
          <Form.Item htmlFor={`${formId}-1`} label={`${t("appSchedules.column.id")} *`}>
            <Input id={`${formId}-1`} value={scheduleId} onChange={(e) => setScheduleId(e.target.value)} required />
          </Form.Item>
          <Form.Item htmlFor={`${formId}-2`} label={`${t("appSchedules.column.app")} *`}>
            <Input id={`${formId}-2`} value={appId} onChange={(e) => setAppId(e.target.value)} required />
          </Form.Item>
          <Form.Item validateStatus={invalidInterval ? "error" : undefined} help={invalidInterval ? t("appSchedules.invalidInterval") : undefined} htmlFor={`${formId}-3`} label={`${tp("schedule.intervalMs")} *`}>
            <Input id={`${formId}-3`} type="number" aria-invalid={invalidInterval} min={1} value={intervalMs} onChange={(e) => setIntervalMs(e.target.value)} />
          </Form.Item>
          <Form.Item htmlFor={`${formId}-4`} label={tp("schedule.enabled")}>
            <Select id={`${formId}-4`}
              value={enabled ? "true" : "false"}
              onChange={(value) => setEnabled(value === "true")}
              options={[
                { value: "true", label: t("appSchedules.yes") },
                { value: "false", label: t("appSchedules.no") },
              ]}
            />
          </Form.Item>
          <Form.Item htmlFor={`${formId}-5`} label={t("appSchedules.column.action")}>
            <Select id={`${formId}-5`} value={actionType} options={[
              { value: "invoke_function", label: "invoke_function" },
              { value: "write_point", label: "write_point" },
              { value: "archive_report", label: t("appSchedules.report") },
            ]} onChange={value => {
              if (value === actionType) return;
              setActionType(value);
              setActionJson(value === "archive_report" ? '{"objectPath":"","format":"XLSX","parameters":{},"notify":false}'
                : value === "invoke_function" ? DEFAULT_ACTION_JSON : '{"pointId":"","value":null}');
            }} />
          </Form.Item>
          {isReport && reportAction && <>
            <ObjectPathField className="full" label={t("appSchedules.reportPath")}
              value={invokeAction.objectPath} onChange={objectPath => patchReport({ objectPath })} />
            <Form.Item htmlFor={formId + "-format"} label={t("appSchedules.format")}>
              <Select id={formId + "-format"} value={String(reportAction.format ?? "XLSX").toUpperCase()}
                options={["XLSX", "PDF", "CSV", "HTML", "XLS"].map(value => ({ value, label: value }))}
                onChange={format => patchReport({ format })} />
            </Form.Item>
            <Form.Item htmlFor={formId + "-notify"} label={t("appSchedules.notify")}>
              <Select id={formId + "-notify"} value={reportAction.notify === true ? "true" : "false"} options={[
                { value: "false", label: t("appSchedules.no") }, { value: "true", label: t("appSchedules.yes") },
              ]} onChange={value => patchReport({ notify: value === "true" })} />
            </Form.Item>
            <Form.Item htmlFor={formId + "-period"} label={t("appSchedules.period")} validateStatus={invalidWindow ? "error" : undefined}>
              <Input id={formId + "-period"} type="number" min={1} max={525600} placeholder="60" value={reportAction.periodMinutes == null ? "" : period}
                onChange={event => patchReport(event.target.value ? { periodMinutes: Number(event.target.value) }
                  : { periodMinutes: undefined, offsetMinutes: undefined })} />
            </Form.Item>
            <Form.Item htmlFor={formId + "-offset"} label={t("appSchedules.offset")} validateStatus={invalidWindow ? "error" : undefined}>
              <Input id={formId + "-offset"} type="number" min={0} max={Math.max(0, period - 1)} disabled={!period} value={offset}
                onChange={event => patchReport({ offsetMinutes: Number(event.target.value) })} />
            </Form.Item>
            <Typography.Text className="full" type="secondary">{t("appSchedules.windowHint")}</Typography.Text>
            <Typography.Text className="full" type="secondary">{t("appSchedules.reportHint")}</Typography.Text>
          </>}
          {showObjectPathField && (
            <>
              <ObjectPathField
                className="full"
                label={tp("schedule.objectPath")}
                value={invokeAction.objectPath}
                onChange={(objectPath) =>
                  setActionJson(patchActionJson(actionJson, {
                    objectPath,
                    functionName: objectPath.trim() === invokeAction.objectPath.trim()
                      ? invokeAction.functionName
                      : "",
                  }))
                }
              />
              <ObjectFunctionSelect
                className="full"
                label={tp("schedule.functionName")}
                objectPath={invokeAction.objectPath}
                value={invokeAction.functionName}
                onChange={(functionName) =>
                  setActionJson(patchActionJson(actionJson, { functionName }))
                }
              />
            </>
          )}
          <Form.Item htmlFor={`${formId}-6`} label={`${t("appSchedules.column.action")} JSON`} className="full">
            <Input.TextArea id={`${formId}-6`}
              className="mono"
              rows={4}
              value={actionJson}
              onChange={(e) => setActionJson(e.target.value)}
            />
          </Form.Item>
        </Form>
        <Space className="form-actions">
          <Button
            type="primary"
            disabled={saveMutation.isPending || !scheduleId.trim() || !appId.trim() || invalidInterval || !actionType.trim()
              || (isReport && (!reportAction || invalidWindow || !invokeAction.objectPath.trim()))
              || (actionType.trim() === "invoke_function" && (!invokeAction.objectPath.trim() || !invokeAction.functionName.trim()))}
            onClick={() => saveMutation.mutate()}
          >
            {saveMutation.isPending ? t("appSchedules.saving") : t("appSchedules.save")}
          </Button>
          {editing && (
            <Button onClick={resetForm}>
              {t("appSchedules.cancel")}
            </Button>
          )}
        </Space>
        {saveMutation.error && (
          <Alert type="error" showIcon title={String(saveMutation.error)} />
        )}
        {saveMutation.isSuccess && (
          <Alert type="success" showIcon title={t("appSchedules.saved")} />
        )}
      </div>
    </AdminSection>
  );
}
