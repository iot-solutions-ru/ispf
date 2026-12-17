import { describe, expect, it } from "vitest";
import {
  buildDefaultParameters,
  reconcileParameters,
  parseColumnsJson,
  parseParametersText,
  validateColumns,
  validateParameters,
} from "./reportBuilderUtils";

describe("reportBuilderUtils", () => {
  it("parses parameters from lines and commas", () => {
    expect(parseParametersText("status\nregion")).toEqual(["status", "region"]);
    expect(parseParametersText("a, b , c")).toEqual(["a", "b", "c"]);
  });

  it("parses columns JSON", () => {
    const cols = parseColumnsJson('[{"field":"item_code","label":"Код"}]');
    expect(cols).toEqual([{ field: "item_code", label: "Код" }]);
  });

  it("rejects invalid column JSON", () => {
    expect(() => parseColumnsJson("{}")).toThrow(/array/i);
  });

  it("validates parameters", () => {
    expect(validateParameters(["status"])).toBeNull();
    expect(validateParameters(["bad-name"])).toBe("error.paramInvalid:bad-name");
    expect(validateParameters(["a", "a"])).toBe("error.paramDuplicate:a");
  });

  it("validates columns", () => {
    expect(validateColumns([])).toBe("error.columnsEmpty");
    expect(validateColumns([{ field: "x", label: "X" }])).toBeNull();
    expect(validateColumns([{ field: "", label: "X" }])).toBe("error.columnFieldRequired");
  });

  it("preserves identifiers, unsafe integers and unchanged string defaults", () => {
    const values = { id: "001", large: "9007199254740993", flag: "true", code: "42" };
    expect(buildDefaultParameters(Object.keys(values), values, { flag: "true", code: "42" })).toEqual(values);
  });

  it("builds default parameters with coercion", () => {
    expect(
      buildDefaultParameters(["n", "flag", "name"], { n: "42", flag: "true", name: "demo" })
    ).toEqual({ n: 42, flag: true, name: "demo" });
  });
});

it("keeps typed and applied values separate when the parameter list changes", () => {
  const defaults = { region: "east", status: "new" };
  expect(reconcileParameters({ status: "", removed: "old" }, defaults)).toEqual({ region: "east", status: "" });
  expect(reconcileParameters({ status: "ok", removed: "old" }, defaults)).toEqual({ region: "east", status: "ok" });
  expect(reconcileParameters({ status: "ok" }, {})).toEqual({});
});
