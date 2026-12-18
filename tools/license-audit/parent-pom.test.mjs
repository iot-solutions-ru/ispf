import test from "node:test";
import assert from "node:assert/strict";
import { reviewedParent } from "./generate-sbom.mjs";

const parent = "<parent><groupId>org.springdoc</groupId><artifactId>springdoc-openapi</artifactId><version>3.2.1</version></parent>";
const resolve = (xml, license) => reviewedParent("org.springdoc", "springdoc-openapi-starter-common", "3.2.1", xml,
  () => license && "<licenses><license><name>" + license + "</name></license></licenses>");

test("records exact parent evidence without overriding its actual license", () => {
  assert.deepEqual(resolve(parent, "The Apache License, Version 2.0"), {
    source: "parent-pom", license: "Apache-2.0", parent: "org.springdoc:springdoc-openapi:3.2.1",
  });
  assert.equal(resolve(parent, "AGPL-3.0").license, "AGPL-3.0");
});
test("rejects missing evidence, mismatched coordinates and comments", () => {
  assert.equal(resolve(parent, null), null);
  for (const xml of [parent.replace("3.2.1", "3.2.2"), parent.replace("org.springdoc", "example"),
    parent.replace("springdoc-openapi", "framework"), "<!--" + parent + "-->"]) {
    assert.equal(resolve(xml, "Apache License 2.0"), null);
  }
});

test("strips nested comment markers that would leave <!-- after a single pass", () => {
  assert.equal(resolve("<!<!--x-->--" + parent + "-->", "Apache License 2.0"), null);
  assert.equal(
    reviewedParent(
      "org.springdoc",
      "springdoc-openapi-starter-common",
      "3.2.1",
      parent,
      () => "<!<!--x-->--<licenses><license><name>Apache License 2.0</name></license></licenses>-->",
    ),
    null,
  );
});
