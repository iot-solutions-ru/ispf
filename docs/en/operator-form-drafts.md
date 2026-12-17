# Hosted operator chat drafts

A hosted UI pack can register one secondary submit action on the standard operator FAB. The FAB dispatches `ispf:operator-draft` synchronously on the window when rendering and submitting. Check `detail.appId` and set `label` and `prepare` only when the form is available. The optional `matches(text)` predicate routes explicit form commands from normal submit. Without a provider, chat uses its existing endpoint and page context.

```js
window.addEventListener("ispf:operator-draft", ({ detail }) => {
  if (detail.appId !== "plant") return;
  detail.label = "Draft";
  detail.prepare = async (input, ask) => {
    const snapshot = currentForm();
    const answer = await ask(buildPrompt(snapshot, input));
    const draft = validateDraft(answer, snapshot);
    return {
      text: summarizeChanges(draft),
      reviewLabel: "Review",
      review: () => openPreviewIfCurrent(snapshot, draft),
    };
  };
});
```

The host supplies the prompt to `ask`, which uses the active operator session and application scope. Include only authorized form data. Treat model responses as untrusted text. Allowlist form fields, validate types and ranges, and reject outdated drafts before opening a preview. Neither prepare nor review should persist changes. Require confirmation in the form. Returning only `{text}` is suitable for a clarification. Only the last reply can expose a review action. The button callback comes from the host, never from model output.
