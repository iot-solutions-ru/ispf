import { Button, Checkbox, Input, Popover, Table, type TableProps } from "antd";
import { SearchOutlined, SettingOutlined } from "@ant-design/icons";
import { useState } from "react";
import { useTranslation } from "react-i18next";
import EmptyState from "./EmptyState";

type Props<T extends object> = Pick<TableProps<T>, "rowKey" | "rowClassName" | "onRow" | "loading"> & {
  columns: NonNullable<TableProps<T>["columns"]>;
  rows: readonly T[];
  searchText: (row: T) => string;
  empty: string;
  label: string;
  preferenceKey: string;
};

function readHidden(key: string): string[] {
  try {
    const value: unknown = JSON.parse(localStorage.getItem(key) ?? "[]");
    return Array.isArray(value) ? value.filter(item => typeof item === "string") : [];
  } catch {
    return [];
  }
}

/** Client-side tools for complete lists. The identity and action columns stay visible. */
export default function AdminTable<T extends object>({
  label, columns, rows, searchText, empty, preferenceKey, ...table
}: Props<T>) {
  const { t, i18n } = useTranslation(["system", "common"]);
  const key = "ispf.table.hidden." + preferenceKey;
  const [hidden, setHidden] = useState(() => readHidden(key));
  const [query, setQuery] = useState("");
  const needle = query.trim().toLocaleLowerCase(i18n.language);
  const filtered = needle ? rows.filter(row => searchText(row).toLocaleLowerCase(i18n.language).includes(needle)) : rows;
  const optional = columns.slice(1).filter(col => typeof col.key === "string" && typeof col.title === "string" && col.title);
  const visible = columns.filter(col => !optional.includes(col) || !hidden.includes(String(col.key)));
  const save = (next: string[]) => {
    setHidden(next);
    try {
      localStorage.setItem(key, JSON.stringify(next));
    } catch {
      // Keep using the current layout when browser storage is unavailable.
    }
  };

  return (
    <div className="admin-table" role="region" aria-label={label}>
      <div className="admin-table-tools">
        <Input
          prefix={<SearchOutlined aria-hidden />}
          value={query}
          onChange={event => setQuery(event.target.value)}
          allowClear
          aria-label={t("table.search")}
          placeholder={t("table.search")}
        />
        <span className="admin-table-count" role="status">{t("table.count", { shown: filtered.length, total: rows.length })}</span>
        {optional.length > 0 && (
          <Popover trigger="click" placement="bottomRight" content={
            <div className="admin-column-picker">
              {optional.map(col => (
                <Checkbox
                  key={col.key}
                  checked={!hidden.includes(String(col.key))}
                  onChange={event => save(event.target.checked
                    ? hidden.filter(id => id !== col.key)
                    : [...hidden, String(col.key)])}
                >
                  {String(col.title)}
                </Checkbox>
              ))}
              <Button size="small" onClick={() => save([])}>{t("table.reset")}</Button>
            </div>
          }>
            <Button icon={<SettingOutlined />}>{t("table.columns")}</Button>
          </Popover>
        )}
      </div>
      <Table<T>
        {...table}
        size="small"
        className="data-table"
        columns={visible.map(col => ({
          ...col,
          onCell: (record: T, index?: number) => ({
            ...col.onCell?.(record, index),
            className: "admin-cell",
            "data-label": typeof col.title === "string" ? col.title : undefined,
          }),
        }))}
        dataSource={filtered}
        pagination={{ defaultPageSize: 10, hideOnSinglePage: true, showSizeChanger: false }}
        locale={{ emptyText: needle
          ? <EmptyState title={t("common:empty.noMatches")} action={<Button onClick={() => setQuery("")}>{t("table.clear")}</Button>} />
          : <EmptyState title={empty} /> }}
      />
    </div>
  );
}
