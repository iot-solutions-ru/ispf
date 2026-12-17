import { useEffect, useMemo, useState } from "react";
import { useTranslation } from "react-i18next";
import DriverConfigurationFields from "./DriverConfigurationFields";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Alert, Button, Checkbox, Form, Input, Select, Space, Tag } from "antd";
import { fetchVariables, setVariable } from "../api";
import {
  configureDriver,
  fetchDriverStatus,
  fetchDrivers,
  startDriver,
  stopDriver,
  pollDriver,
  browseDriverNodes,
} from "../api/drivers";
import { driverConnectionState, sameDriverConfig, formatDriverConfigJson, parseDriverConfigJson, validPollInterval } from "../utils/driverDefaults";
import DriverHonestyBadges from "./DriverHonestyBadges";
import { formatDriverOptionLabel } from "./driverOptionLabel";
import DriverWriteForm from "./DriverWriteForm";
import { driverSupportsWrite } from "../types/drivers";
import type { VariableDto } from "../types";
import {
  driverMappingIssueI18n,
  validateDriverPointMappingsJson,
  hasDriverMappingErrors,
} from "../utils/driverPointMappingValidation";
import { normalizeDriverPointMappingsJson } from "../utils/driverPointMappings";
import {
  buildHaystackMappingTemplate,
  COMMON_HAYSTACK_MARKER_TAGS,
} from "../utils/object/haystackMappingHints";
import SnmpMibPanel from "./SnmpMibPanel";
import { required } from "../utils/required";

const { TextArea } = Input;

interface DeviceDriverPanelProps {
  devicePath: string;
  canManage: boolean;
}

function variableString(variables: VariableDto[] | undefined, name: string): string {
  const variable = variables?.find((v) => v.name === name);
  const row = variable?.value?.rows?.[0] as Record<string, unknown> | undefined;
  if (!row) {
    return "";
  }
  const value = row.value;
  return value === null || value === undefined ? "" : String(value);
}

function variableInt(variables: VariableDto[] | undefined, name: string, fallback: number): number {
  const raw = variableString(variables, name);
  const parsed = Number.parseInt(raw, 10);
  return Number.isFinite(parsed) ? parsed : fallback;
}

function prettyJson(raw: string, fallback: Record<string, unknown> | null): string {
  if (!raw.trim()) {
    return JSON.stringify(fallback, null, 2);
  }
  try {
    return JSON.stringify(JSON.parse(raw), null, 2);
  } catch {
    return raw;
  }
}


function variableBool(variables: VariableDto[] | undefined, name: string, fallback: boolean): boolean {
  const raw = variableString(variables, name);
  if (!raw) {
    return fallback;
  }
  if (raw === "true" || raw === "1") {
    return true;
  }
  if (raw === "false" || raw === "0") {
    return false;
  }
  return fallback;
}

function statusClass(status: string): string {
  switch (status) {
    case "RUNNING":
      return "driver-status-badge running";
    case "ERROR":
      return "driver-status-badge error";
    default:
      return "driver-status-badge stopped";
  }
}

function statusColor(status: string): string {
  switch (status) {
    case "RUNNING":
      return "success";
    case "ERROR":
      return "error";
    default:
      return "default";
  }
}

export default function DeviceDriverPanel({ devicePath, canManage }: DeviceDriverPanelProps) {
  const { t } = useTranslation(["inspector", "common"]);
  const queryClient = useQueryClient();
  const [driverId, setDriverId] = useState("virtual");
  const [pollIntervalMs, setPollIntervalMs] = useState(5000);
  const [configJson, setConfigJson] = useState("{}");
  const [driverDrafts, setDriverDrafts] = useState<Record<string, string>>({});
  const [mappingsJson, setMappingsJson] = useState("{}");
  const [formError, setFormError] = useState<string | null>(null);
  const [mappingTestMessage, setMappingTestMessage] = useState<string | null>(null);
  const [haystackTagCopyMessage, setHaystackTagCopyMessage] = useState<string | null>(null);
  const [testReadPointId, setTestReadPointId] = useState("");

  const mappingKeys = useMemo(() => {
    try {
      const parsed = JSON.parse(mappingsJson) as unknown;
      if (parsed && typeof parsed === "object" && !Array.isArray(parsed)) {
        return Object.keys(parsed as Record<string, unknown>).sort();
      }
    } catch {
      // invalid JSON — validation panel shows errors
    }
    return [];
  }, [mappingsJson]);

  const variablesQuery = useQuery({
    queryKey: ["variables", devicePath],
    queryFn: () => fetchVariables(devicePath),
  });

  const deviceVariableNames = useMemo(
    () => (variablesQuery.data ?? []).map((variable) => variable.name),
    [variablesQuery.data],
  );

  const mappingValidation = useMemo(
    () =>
      validateDriverPointMappingsJson(mappingsJson, deviceVariableNames, {
        variablesLoaded: variablesQuery.data != null,
      }),
    [mappingsJson, deviceVariableNames, variablesQuery.data],
  );

  const driversQuery = useQuery({
    queryKey: ["drivers"],
    queryFn: fetchDrivers,
    enabled: canManage,
  });

  const statusQuery = useQuery({
    queryKey: ["driver-status", devicePath],
    queryFn: () => fetchDriverStatus(devicePath),
    enabled: Boolean(variableString(variablesQuery.data, "driverId")),
    refetchInterval: 3000,
    retry: false,
  });

  const hasBinding = Boolean(variableString(variablesQuery.data, "driverId"));
  const variablesLoaded = variablesQuery.data != null;
  const serverDriverId = variableString(variablesQuery.data, "driverId");
  const serverPollIntervalMs = variableInt(variablesQuery.data, "driverPollIntervalMs", 5000);
  const serverConfigJson = variableString(variablesQuery.data, "driverConfigJson");
  const serverMappingsJson = variableString(variablesQuery.data, "driverPointMappingsJson");

  useEffect(() => {
    if (!variablesLoaded) {
      return;
    }
    // Live point updates replace the variables array every poll. Resync only when
    // the driver binding itself changes, so an in-progress edit is not wiped.
    setDriverDrafts({});
    setDriverId(serverDriverId || "virtual");
    setPollIntervalMs(serverPollIntervalMs);
    setConfigJson(prettyJson(serverConfigJson, {}));
    setMappingsJson(prettyJson(serverMappingsJson, {}));
  }, [
    variablesLoaded,
    serverDriverId,
    serverPollIntervalMs,
    serverConfigJson,
    serverMappingsJson,
  ]);

  const selectedDriver = useMemo(
    () => driversQuery.data?.find((d) => d.id === driverId),
    [driversQuery.data, driverId]
  );

  const invalidate = () => {
    queryClient.invalidateQueries({ queryKey: ["driver-status", devicePath] });
    queryClient.invalidateQueries({ queryKey: ["variables", devicePath] });
  };

  const applyHaystackTemplate = (variableKey: string, tags: string[]) => {
    try {
      const parsed = JSON.parse(mappingsJson) as Record<string, unknown>;
      const current = parsed[variableKey];
      const address =
        typeof current === "string"
          ? current
          : current && typeof current === "object" && !Array.isArray(current)
            ? String((current as Record<string, unknown>).point
                ?? (current as Record<string, unknown>).address
                ?? (current as Record<string, unknown>).nodeId
                ?? "")
            : "";
      parsed[variableKey] = buildHaystackMappingTemplate(variableKey, address || "ADDRESS", tags);
      setMappingsJson(JSON.stringify(parsed, null, 2));
      setMappingTestMessage(t("inspector:driver.haystackTemplateApplied", { key: variableKey }));
    } catch {
      setMappingTestMessage(t("inspector:driver.haystackTemplateFailed"));
    }
  };

  const startMutation = useMutation({
    onMutate: () => pollMutation.reset(),
    mutationFn: () => startDriver(devicePath),
    onSuccess: invalidate,
  });

  const stopMutation = useMutation({
    onMutate: () => pollMutation.reset(),
    mutationFn: () => stopDriver(devicePath),
    onSuccess: invalidate,
  });

  const restartMutation = useMutation({
    onMutate: () => pollMutation.reset(),
    mutationFn: async () => {
      await stopDriver(devicePath);
      return startDriver(devicePath);
    },
    onSuccess: invalidate,
  });

  const autoStartBoot = variableBool(variablesQuery.data, "driverAutoStart", true);

  const autoStartBootMutation = useMutation({
    mutationFn: (enabled: boolean) => {
      const existing = variablesQuery.data?.find((v) => v.name === "driverAutoStart");
      if (existing?.value) {
        return setVariable(devicePath, "driverAutoStart", {
          ...existing.value,
          rows: [{ ...(existing.value.rows?.[0] ?? {}), value: enabled }],
        });
      }
      return setVariable(devicePath, "driverAutoStart", {
        schema: { name: "booleanValue", fields: [{ name: "value", type: "BOOLEAN" }] },
        rows: [{ value: enabled }],
      });
    },
    onSuccess: invalidate,
  });

  const saveMutation = useMutation({
    onMutate: () => pollMutation.reset(),
    mutationFn: (autoStart: boolean) => {
      setFormError(null);
      const mappingsLabel = t("inspector:driver.mappingsLabel");
      let configuration: Record<string, string>;
      try {
        configuration = parseDriverConfigJson(configJson);
      } catch {
        throw new Error(t("explorer:dialog.driverConfigInvalid"));
      }
      if (!validPollInterval(driverId, pollIntervalMs)) {
        throw new Error(t("explorer:setup.interval", { min: 1 }));
      }
      if (hasDriverMappingErrors(mappingValidation)) {
        throw new Error(t("inspector:driver.mappingsValidationFailed"));
      }
      let pointMappingsJson: string;
      try {
        pointMappingsJson = normalizeDriverPointMappingsJson(mappingsJson);
      } catch {
        throw new Error(t("common:error.invalidJsonLabel", { label: mappingsLabel }));
      }
      if (!driverId.trim()) {
        throw new Error(t("inspector:driver.driverIdRequired"));
      }
      return configureDriver(devicePath, {
        driverId: driverId.trim(),
        pollIntervalMs,
        configuration,
        pointMappings: mappingValidation.mappings,
        pointMappingsJson,
        autoStart,
      });
    },
    onSuccess: invalidate,
    onError: (error: Error) => setFormError(error.message),
  });

  const unsavedBinding = driverId !== serverDriverId || pollIntervalMs !== serverPollIntervalMs
    || !sameDriverConfig(configJson, serverConfigJson || "{}")
    || prettyJson(mappingsJson, null) !== prettyJson(serverMappingsJson, {});
  const pollMutation = useMutation({
    mutationFn: (pointId: string) => pollDriver(devicePath, pointId || undefined),
    onSuccess: result => {
      queryClient.setQueryData(["driver-status", devicePath], result);
      queryClient.invalidateQueries({ queryKey: ["variables", devicePath] });
    },
    onError: () => { void statusQuery.refetch(); },
  });

  const browseMutation = useMutation({
    mutationFn: () => browseDriverNodes(devicePath),
    onSuccess: (nodes) => {
      if (nodes.length === 0) {
        setMappingTestMessage(t("inspector:driver.browseEmpty"));
        return;
      }
      const first = nodes.find((node) => node.nodeClass === "Variable") ?? nodes[0];
      const next = { ...mappingValidation.mappings, [first.displayName || "point"]: first.nodeId };
      setMappingsJson(JSON.stringify(next, null, 2));
      setMappingTestMessage(t("inspector:driver.browseImported", { count: nodes.length }));
    },
    onError: (error: Error) => setMappingTestMessage(error.message),
  });

  const actionError =
    startMutation.error
    ?? stopMutation.error
    ?? restartMutation.error
    ?? (saveMutation.error && !formError ? saveMutation.error : null);

  const isBusy =
    startMutation.isPending
    || stopMutation.isPending
    || restartMutation.isPending
    || saveMutation.isPending
    || pollMutation.isPending;

  const runtimeStatus = statusQuery.isError ? "—" :
    statusQuery.data?.status
    ?? (variableString(variablesQuery.data, "driverStatus") || "STOPPED");
  const connected = !statusQuery.isError && statusQuery.data?.connected;
  const pollState = pollMutation.data && driverConnectionState(pollMutation.data);
  const pollIsCurrent = !statusQuery.isError && (!pollState || !statusQuery.data
    || driverConnectionState(statusQuery.data) === pollState);
  const lastError = statusQuery.data?.lastError ?? null;

  if (variablesQuery.isLoading) {
    return <p className="hint">{t("inspector:driver.loading")}</p>;
  }

  return (
    <section className="driver-panel">
      <header className="driver-panel-head">
        <div>
          <h3>
            {t("inspector:driver.title")}
            {selectedDriver && <DriverHonestyBadges driver={selectedDriver} />}
          </h3>
          <p className="hint">
            {t("inspector:driver.subtitle")}
          </p>
        </div>
        <Tag className={statusClass(runtimeStatus)} color={statusColor(runtimeStatus)}>
          {runtimeStatus}
        </Tag>
      </header>

      <div className="driver-runtime-grid">
        <div className="driver-runtime-stat">
          <span className="driver-runtime-label">driverId</span>
          <code>
            {statusQuery.data?.driverId ?? (variableString(variablesQuery.data, "driverId") || "—")}
          </code>
        </div>
        <div className="driver-runtime-stat">
          <span className="driver-runtime-label">{t("inspector:driver.connection")}</span>
          <span className={connected ? "driver-connected yes" : "driver-connected no"}>
            {statusQuery.isError || !statusQuery.data ? "—" : connected ? t("common:action.yes") : t("common:action.no")}
          </span>
        </div>
        <div className="driver-runtime-stat">
          <span className="driver-runtime-label">{t("inspector:driver.pollInterval")}</span>
          <span>{statusQuery.data?.pollIntervalMs ?? pollIntervalMs} ms</span>
        </div>
      </div>

      {hasBinding && statusQuery.isError && (
        <Alert type="warning" showIcon title={t("explorer:setup.unknown")}
          action={<Button onClick={() => statusQuery.refetch()}>{t("common:action.retry")}</Button>} />
      )}
      {lastError && (
        <Alert
          className="driver-last-error"
          type="error"
          showIcon
          title={t("inspector:driver.lastError", { message: lastError })}
        />
      )}

      {!hasBinding && (
        <Alert
          className="driver-hint-box"
          type="warning"
          showIcon
          title={t("inspector:driver.noDriverId")}
        />
      )}

      {canManage ? (
        <>
          <Space wrap className="driver-actions">
            <Button
              type="primary"
              disabled={isBusy || !hasBinding}
              onClick={() => startMutation.mutate()}
            >
              {t("inspector:driver.start")}
            </Button>
            <Button
              disabled={isBusy}
              onClick={() => stopMutation.mutate()}
            >
              {t("inspector:driver.stop")}
            </Button>
            <Button
              disabled={isBusy || !hasBinding}
              onClick={() => restartMutation.mutate()}
            >
              {t("inspector:driver.restart")}
            </Button>
          </Space>

          <Checkbox
            className="driver-autostart-toggle"
            checked={autoStartBoot}
            disabled={!canManage || autoStartBootMutation.isPending}
            onChange={(e) => autoStartBootMutation.mutate(e.target.checked)}
          >
            {t("inspector:driver.autoStartOnBoot")}
          </Checkbox>
          <p className="hint">{t("inspector:driver.autoStartOnBootHint")}</p>

          <form
            className="driver-config-form"
            onSubmit={(e) => {
              e.preventDefault();
              saveMutation.mutate(false);
            }}
          >
            <h4>{t("inspector:driver.configuration")}</h4>
            <Form component="div" layout="vertical" className="driver-config-fields">
              <label>
                {t("inspector:driver.driverLabel")}
                <Select
                  showSearch={{ optionFilterProp: "label" }}
                  aria-label={t("inspector:driver.driverLabel")}
                  value={driverId}
                  onChange={(nextId) => {
                    setDriverId(nextId);
                    const driver = driversQuery.data?.find((item) => item.id === nextId);
                    setDriverDrafts(current => ({ ...current, [driverId]: configJson }));
                    setConfigJson(driverDrafts[nextId] ?? formatDriverConfigJson(driver));
                    pollMutation.reset();
                    setTestReadPointId("");
                  }}
                  options={[
                    ...(driversQuery.data ?? []).map((driver) => ({
                      value: driver.id,
                      label: formatDriverOptionLabel(driver.id, driver.name, driver.maturity),
                    })),
                    ...(driversQuery.data && !driversQuery.data.some((d) => d.id === driverId) && driverId
                      ? [{ value: driverId, label: driverId }]
                      : []),
                  ]}
                />
              </label>
              <label>
                {t("inspector:driver.pollIntervalMs")}
                <Input
                  type="number"
                  min={1}
                  step={1}
                  value={pollIntervalMs || ""}
                  required
                  onChange={(e) => setPollIntervalMs(Number(e.target.value))}
                />
              </label>
              {selectedDriver?.description && (
                <p className="hint full">{selectedDriver.description}</p>
              )}
              <DriverConfigurationFields key={driverId} json={configJson} onChange={setConfigJson}
                defaults={selectedDriver?.configurationSchema} />
              <label className="full">
                driverPointMappingsJson
                <TextArea
                  className="mono"
                  rows={6}
                  value={mappingsJson}
                  onChange={(e) => {
                    setMappingsJson(e.target.value);
                    setMappingTestMessage(null);
                    setHaystackTagCopyMessage(null);
                  }}
                  spellCheck={false}
                />
              </label>
              {mappingValidation.issues.length > 0 && (
                <ul className="driver-mapping-issues full">
                  {mappingValidation.issues.map((issue) => {
                    const i18n = driverMappingIssueI18n(issue);
                    const issueTitle = i18n
                      ? t(`inspector:${i18n.messageKey}`, i18n.messageParams ?? {})
                      : issue.message;
                    const issueDetail = i18n?.detailKey ? t(`inspector:${i18n.detailKey}`) : null;
                    return (
                    <li
                      key={`${issue.code}-${issue.key ?? issue.message}`}
                      className={
                        issue.level === "error"
                          ? "hint error"
                          : issue.level === "hint"
                            ? "hint driver-mapping-hint"
                            : "hint warning"
                      }
                    >
                      <span>{issueTitle}</span>
                      {issueDetail ? (
                        <p className="driver-mapping-issue-detail">{issueDetail}</p>
                      ) : null}
                      {issue.level === "hint" && issue.key && issue.suggestedTags && (
                        <Button
                          size="small"
                          className="driver-haystack-apply"
                          onClick={() => applyHaystackTemplate(required(issue.key, "issue.key"), required(issue.suggestedTags, "issue.suggestedTags"))}
                        >
                          {t("inspector:driver.haystackApplyTemplate")}
                        </Button>
                      )}
                    </li>
                    );
                  })}
                </ul>
              )}
              <div className="driver-haystack-tag-chips full">
                <span className="driver-runtime-label">{t("inspector:driver.haystackCommonTags")}</span>
                {COMMON_HAYSTACK_MARKER_TAGS.slice(0, 10).map((tag) => (
                  <Button
                    key={tag}
                    size="small"
                    title={t("inspector:driver.haystackTagChipHint")}
                    onClick={() => {
                      navigator.clipboard.writeText(`"${tag}"`).catch(() => {});
                      setHaystackTagCopyMessage(t("inspector:driver.haystackTagCopied", { tag }));
                    }}
                  >
                    {tag}
                  </Button>
                ))}
                {haystackTagCopyMessage && (
                  <p className="hint driver-haystack-tag-copy-feedback">{haystackTagCopyMessage}</p>
                )}
              </div>
              <div className="form-actions full">
                {mappingKeys.length > 0 && (
                  <label>
                    {t("inspector:driver.mappingsTestReadPoint")}
                    <Select
                      value={testReadPointId}
                      onChange={(value) => {
                        pollMutation.reset();
                        setTestReadPointId(value);
                        setMappingTestMessage(null);
                      }}
                      options={[
                        { value: "", label: t("inspector:driver.mappingsTestReadAll") },
                        ...mappingKeys.map((key) => ({ value: key, label: key })),
                      ]}
                    />
                  </label>
                )}
                <Button
                  disabled={isBusy || !hasBinding || unsavedBinding}
                  loading={pollMutation.isPending}
                  onClick={() => pollMutation.mutate(testReadPointId)}
                >
                  {t("explorer:setup.poll")}
                </Button>
                {driverId === "opcua" && (
                  <Button
                    disabled={isBusy || browseMutation.isPending || !hasBinding}
                    onClick={() => browseMutation.mutate()}
                  >
                    {t("inspector:driver.browseOpcUa")}
                  </Button>
                )}
              </div>
              {hasBinding && unsavedBinding && <p className="hint full">{t("explorer:setup.savedOnly")}</p>}
              {hasBinding && !unsavedBinding && (pollMutation.isError || (pollState && pollIsCurrent)) && (
                <div role="status" className="full">
                  <Alert showIcon type={pollMutation.isError ? "error" : pollState === "connected" ? "success" : "warning"}
                    title={pollMutation.isError ? t("explorer:setup.pollError") : t(`explorer:setup.${pollState}`)} />
                </div>
              )}
              {mappingTestMessage && (
                <p className="hint full">{mappingTestMessage}</p>
              )}
            </Form>
            <div className="form-actions">
              <Button htmlType="submit" disabled={isBusy}>
                {t("common:action.save")}
              </Button>
              <Button
                type="primary"
                disabled={isBusy}
                onClick={() => saveMutation.mutate(true)}
              >
                {t("inspector:driver.saveAndStart")}
              </Button>
            </div>
            {formError && <Alert type="error" showIcon title={formError} />}
          </form>
          {driverId === "snmp" && (
            <SnmpMibPanel
              devicePath={devicePath}
              canManage={canManage}
              onImported={() => {
                void queryClient.invalidateQueries({ queryKey: ["variables", devicePath] });
                void statusQuery.refetch();
              }}
            />
          )}
        </>
      ) : (
        <p className="hint">{t("common:hint.adminOnly")}</p>
      )}

      {actionError && (
        <Alert type="error" showIcon title={(actionError as Error).message} />
      )}

      <DriverWriteForm
        devicePath={devicePath}
        canManage={canManage}
        supportsWrite={driverSupportsWrite(selectedDriver)}
        showPoll={false}
      />
    </section>
  );
}
