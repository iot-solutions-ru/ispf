import { Alert, Button, Checkbox, Input } from "antd";
import { useId, useState } from "react";
import { useTranslation } from "react-i18next";

type Props = {
  json: string;
  onChange: (json: string) => void;
  defaults?: Record<string, string>;
};

export default function DriverConfigurationFields({ json, onChange, defaults }: Props) {
  const { t } = useTranslation("explorer");
  const [raw, setRaw] = useState(false);
  const id = useId();
  let config: Record<string, unknown> | undefined;
  try {
    const value: unknown = JSON.parse(json);
    if (value && typeof value === "object" && !Array.isArray(value)) config = value as Record<string, unknown>;
  } catch {
    // Let the user finish typing in the JSON editor.
  }
  const priority = ["host", "address", "port", "endpoint", "url", "unitid", "timeoutms"];
  const rank = (key: string) => {
    const index = priority.indexOf(key.toLowerCase());
    return index < 0 ? priority.length : index;
  };
  const keys = [...new Set([...Object.keys(defaults ?? {}), ...Object.keys(config ?? {})])]
    .sort((a, b) => rank(a) - rank(b) || a.localeCompare(b));
  const showJson = raw || !config || keys.length === 0;
  return (
    <div className="full device-configuration">
      <div className="device-config-heading">
        <strong>{t("setup.config")}</strong>
        {keys.length > 0 && <Button size="small" disabled={!config} onClick={() => setRaw(!showJson)}>
          {showJson ? t("setup.fields") : "JSON"}
        </Button>}
      </div>
      {showJson ? (
        <Input.TextArea aria-label={t("setup.config")} className="mono" rows={6}
          value={json} onChange={event => { setRaw(true); onChange(event.target.value); }} spellCheck={false} aria-invalid={!config} />
      ) : (
        <div className="device-config-grid">
          {keys.map((key, index) => {
            // Defaults seed new configurations. Only display values actually present in the JSON.
            const value = config?.[key] ?? "";
            const update = (next: string) => onChange(JSON.stringify({ ...config, [key]: next }, null, 2));
            const inputId = id + "-" + index;
            if (typeof value === "boolean" || value === "true" || value === "false") {
              return <Checkbox key={key} checked={String(value) === "true"}
                onChange={event => update(String(event.target.checked))}>{key}</Checkbox>;
            }
            const props = {
              id: inputId,
              autoComplete: "off",
              value: typeof value === "object" ? JSON.stringify(value) : String(value),
              onChange: (event: React.ChangeEvent<HTMLInputElement>) => update(event.target.value),
            };
            return (
              <div key={key}>
                <label htmlFor={inputId}>{key}</label>
                {/password|secret|token|credential|privatekey|api[_-]?key/i.test(key)
                  ? <Input.Password {...props} autoComplete="new-password" />
                  : <Input {...props} />}
              </div>
            );
          })}
        </div>
      )}
      {!config && <Alert type="error" showIcon title={t("dialog.driverConfigInvalid")} />}
    </div>
  );
}
