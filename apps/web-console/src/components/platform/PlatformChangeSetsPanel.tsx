import AdminTable from "../ui/AdminTable";
import AdminSection from "../ui/AdminSection";
import { useMemo, useState } from "react";
import { useTranslation } from "react-i18next";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Alert, Button, Form, Input, Popconfirm, Select, Space, Table, Tag, Typography } from "antd";
import type { TableColumnsType } from "antd";
import {
  applyChangeSet,
  createChangeSet,
  fetchChangeSet,
  fetchChangeSets,
  previewChangeSet,
} from "../../api/platformChangeSets";
import type { ChangeSetOp, ChangeSetSummary } from "../../api/platformChangeSets";
import { useUserTimeZone } from "../../context/useUserTimeZone";

const SAMPLE_OPS = `[
  {
    "op": "UPDATE_INFO",
    "path": "root.platform",
    "expectedRevision": 1,
    "payload": { "displayName": "Platform", "description": "Updated via change-set" }
  }
]`;

export default function PlatformChangeSetsPanel() {
  const { t } = useTranslation(["system", "common"]);
  const { formatDate } = useUserTimeZone();
  const queryClient = useQueryClient();
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [statusFilter, setStatusFilter] = useState("");
  const [createTitle, setCreateTitle] = useState("");
  const [createOpsJson, setCreateOpsJson] = useState(SAMPLE_OPS);
  const [createError, setCreateError] = useState<string | null>(null);
  const listQuery = useQuery({
    queryKey: ["platform-change-sets", statusFilter],
    queryFn: () => fetchChangeSets(statusFilter || undefined),
  });

  const detailQuery = useQuery({
    queryKey: ["platform-change-set", selectedId],
    queryFn: () => fetchChangeSet(selectedId as string),
    enabled: Boolean(selectedId),
  });

  const invalidate = (id = selectedId) => {
    queryClient.invalidateQueries({ queryKey: ["platform-change-sets"] });
    if (id) {
      queryClient.invalidateQueries({ queryKey: ["platform-change-set", id] });
    }
  };

  const createMutation = useMutation({
    mutationFn: async () => {
      let ops: ChangeSetOp[];
      try {
        ops = JSON.parse(createOpsJson) as ChangeSetOp[];
      } catch {
        throw new Error(t("changeSets.invalidOpsJson"));
      }
      if (!Array.isArray(ops) || ops.length === 0) {
        throw new Error(t("changeSets.opsRequired"));
      }
      return createChangeSet(createTitle.trim(), ops);
    },
    onSuccess: (created) => {
      setCreateTitle("");
      setCreateError(null);
      selectChangeSet(created.id);
      invalidate(created.id);
    },
    onError: (error) => setCreateError((error as Error).message),
  });

  const previewMutation = useMutation({ mutationFn: previewChangeSet });
  const applyMutation = useMutation({
    mutationFn: ({ id, force }: { id: string; force: boolean }) => applyChangeSet(id, force),
    onSuccess: (_, { id }) => invalidate(id),
  });

  function selectChangeSet(id: string) {
    if (selectedId === id) return;
    previewMutation.reset();
    if (!applyMutation.isPending) applyMutation.reset();
    setSelectedId(id);
  }

  const preview = previewMutation.data?.changeSetId === selectedId ? previewMutation.data : null;
  const appliesHere = applyMutation.variables?.id === selectedId;
  const appliedHere = appliesHere && applyMutation.isSuccess;
  const actionError = previewMutation.error?.message ?? (appliesHere ? applyMutation.error?.message : undefined);
  const conflicts = (preview?.conflictCount ?? 0) > 0;
  const statusLabel = (status: string) => {
    if (status === "DRAFT") return t("changeSets.draft");
    if (status === "APPLIED") return t("changeSets.applied");
    return status;
  };

  const selectedSummary = useMemo(
    () => listQuery.data?.find((item) => item.id === selectedId) ?? null,
    [listQuery.data, selectedId]
  );
  const listColumns: TableColumnsType<ChangeSetSummary> = [
    {
      title: t("changeSets.column.title"), dataIndex: "title", key: "title",
      sorter: (a, b) => a.title.localeCompare(b.title),
      render: (title, row) => (
        <Button type="link" onClick={event => {
          event.stopPropagation();
          selectChangeSet(row.id);
        }}>{title || row.id}</Button>
      ),
    },
    {
      title: t("changeSets.column.status"),
      dataIndex: "status",
      key: "status",
      render: (status: string) => <Tag color={status === "APPLIED" ? "success" : "default"}>{statusLabel(status)}</Tag>,
    },
    { title: t("changeSets.column.author"), dataIndex: "author", key: "author" },
    {
      title: t("changeSets.column.updated"),
      dataIndex: "updatedAt",
      key: "updatedAt",
      sorter: (a, b) => Date.parse(a.updatedAt) - Date.parse(b.updatedAt),
      render: (updatedAt: string) => formatDate(updatedAt),
    },
  ];
  const opColumns: TableColumnsType<ChangeSetOp> = [
    {
      title: t("changeSets.column.op"),
      dataIndex: "op",
      key: "op",
      render: (op: string) => <Typography.Text code>{op}</Typography.Text>,
    },
    {
      title: t("changeSets.column.path"),
      dataIndex: "path",
      key: "path",
      render: (path: string) => <Typography.Text code>{path}</Typography.Text>,
    },
    {
      title: t("changeSets.column.revision"),
      dataIndex: "expectedRevision",
      key: "expectedRevision",
      render: (value: number | null | undefined) => value ?? "—",
    },
  ];
  const conflictColumns: TableColumnsType<Record<string, unknown>> = [
    {
      title: t("changeSets.column.path"),
      dataIndex: "path",
      key: "path",
      render: (value) => <Typography.Text code>{String(value ?? "")}</Typography.Text>,
    },
    {
      title: t("changeSets.column.op"),
      dataIndex: "op",
      key: "op",
      render: (value) => <Typography.Text code>{String(value ?? "")}</Typography.Text>,
    },
    {
      title: t("changeSets.column.expected"),
      dataIndex: "expectedRevision",
      key: "expectedRevision",
      render: (value) => String(value ?? ""),
    },
    {
      title: t("changeSets.column.current"),
      dataIndex: "currentRevision",
      key: "currentRevision",
      render: (value) => String(value ?? ""),
    },
  ];

  return (
    <AdminSection
      className="platform-change-sets-panel"
      title={t("tab.changeSets")}
      description={t("changeSets.intro")}
    >

      <Space wrap>
        <Select
          style={{ minWidth: 160 }}
          aria-label={t("changeSets.statusFilter")}
          value={statusFilter}
          onChange={setStatusFilter}
          options={[
            { value: "", label: t("changeSets.statusAll") },
            { value: "DRAFT", label: statusLabel("DRAFT") },
            { value: "APPLIED", label: statusLabel("APPLIED") },
          ]}
        />
        <Button loading={listQuery.isFetching} onClick={() => listQuery.refetch()}>
          {t("common:action.refresh")}
        </Button>
      </Space>

      {listQuery.isLoading ? (
        <Typography.Text type="secondary">{t("changeSets.loading")}</Typography.Text>
      ) : listQuery.isError ? (
        <Alert type="error" showIcon title={t("changeSets.loadError")} />
      ) : (
        <div className="platform-change-sets-layout">
          <div className="platform-change-sets-list panel-card">
            <AdminTable<ChangeSetSummary>
              preferenceKey="changeSets"
              label={t("tab.changeSets")}
              rowKey="id"
              rowClassName={item => selectedId === item.id ? "selected" : ""}
              columns={listColumns}
              rows={listQuery.data ?? []}
              searchText={row => [row.title, row.author, statusLabel(row.status)].join(" ")}
              empty={t("changeSets.empty")}
              onRow={item => ({ onClick: () => selectChangeSet(item.id) })}
            />
          </div>

          <div className="platform-change-sets-detail panel-card">
            <Typography.Title level={3}>{t("changeSets.createTitle")}</Typography.Title>
            <Form layout="vertical">
              <Form.Item htmlFor="PlatformChangeSetsPanel-2" label={t("changeSets.field.title")}>
                <Input id="PlatformChangeSetsPanel-2"
                  value={createTitle}
                  onChange={(e) => setCreateTitle(e.target.value)}
                  placeholder={t("changeSets.titlePlaceholder")}
                />
              </Form.Item>
              <Form.Item htmlFor="PlatformChangeSetsPanel-3" label={t("changeSets.field.opsJson")}>
                <Input.TextArea id="PlatformChangeSetsPanel-3"
                  className="mono"
                  rows={8}
                  value={createOpsJson}
                  onChange={(e) => setCreateOpsJson(e.target.value)}
                />
              </Form.Item>
            </Form>
            {createError && <Alert type="error" showIcon title={createError} />}
            <Button
              type="primary"
              disabled={!createTitle.trim() || createMutation.isPending}
              onClick={() => createMutation.mutate()}
            >
              {createMutation.isPending ? t("changeSets.creating") : t("changeSets.create")}
            </Button>

            {selectedId && (
              <>
                <Typography.Title level={3}>{selectedSummary?.title ?? selectedId}</Typography.Title>
                {detailQuery.isLoading ? (
                  <Typography.Text type="secondary">{t("common:action.loading")}</Typography.Text>
                ) : detailQuery.isError && !detailQuery.data ? (
                  <Alert type="error" showIcon title={t("changeSets.loadError")} />
                ) : detailQuery.data ? (
                  <>
                    {detailQuery.isError && <Alert type="warning" showIcon title={t("changeSets.loadError")} />}
                    <Typography.Paragraph type="secondary">
                      <Typography.Text code>{statusLabel(detailQuery.data.status)}</Typography.Text> · {detailQuery.data.author}
                    </Typography.Paragraph>
                    <Table
                      className="data-table compact"
                      size="small"
                      pagination={false}
                      rowKey={(_, index) => `${_.path}-${index}`}
                      columns={opColumns}
                      dataSource={detailQuery.data.ops}
                    />
                    {detailQuery.data.status === "DRAFT" && (
                      <Space wrap className="platform-change-sets-actions">
                        <Button
                          disabled={applyMutation.isPending || appliedHere}
                          aria-label={t("changeSets.preview")}
                          aria-busy={previewMutation.isPending}
                          loading={previewMutation.isPending}
                          onClick={() => {
                            applyMutation.reset();
                            previewMutation.mutate(selectedId);
                          }}
                        >
                          {t("changeSets.preview")}
                        </Button>
                        {preview && !appliedHere && (
                          <Popconfirm
                            key={selectedId}
                            title={t(conflicts ? "changeSets.confirmForce" : "changeSets.confirm", {
                              title: preview.title, count: preview.conflictCount,
                            })}
                            okText={t("changeSets.apply")}
                            okButtonProps={{ danger: conflicts }}
                            onConfirm={() => applyMutation.mutate({ id: selectedId, force: conflicts })}
                          >
                            <Button danger={conflicts} type="primary" loading={applyMutation.isPending}>
                              {t(conflicts ? "changeSets.forceApply" : "changeSets.apply")}
                            </Button>
                          </Popconfirm>
                        )}
                      </Space>
                    )}
                  </>
                ) : null}

                {preview && !appliedHere && (
                  <div className="platform-change-sets-preview">
                    <Typography.Title level={4}>{t("changeSets.previewResult")}</Typography.Title>
                    <Typography.Paragraph>
                      {t("changeSets.conflictCount", { count: preview.conflictCount })}
                    </Typography.Paragraph>
                    {preview.conflicts.length > 0 && (
                      <Table
                        className="data-table compact"
                        size="small"
                        pagination={false}
                        rowKey={(_, index) => String(index)}
                        columns={conflictColumns}
                        dataSource={preview.conflicts}
                      />
                    )}
                    {preview.applicable.length > 0 && (
                      <Typography.Paragraph type="secondary">
                        {t("changeSets.applicableCount", { count: preview.applicable.length })}
                      </Typography.Paragraph>
                    )}
                  </div>
                )}
                {actionError && <Alert type="error" showIcon title={actionError} />}
                {appliedHere && (
                  <Alert type="success" showIcon title={t("changeSets.appliedSuccess")} />
                )}
              </>
            )}
          </div>
        </div>
      )}
    </AdminSection>
  );
}
