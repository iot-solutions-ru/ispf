/**
 * Operator AI FAB for hosted ui-packs and external SPAs (mes-demo).
 * Uses the Bearer already used by the page — never logs in itself.
 * Talks only to /operator-apps/{data-app-id}/agent so scope, instructions,
 * and knowledge documents stay those of that operator application.
 */
(function () {
  var script =
    document.currentScript ||
    document.querySelector('script[src*="operator-agent-fab.js"]');
  if (!script || window.__ISPF_OPERATOR_AGENT_FAB) {
    return;
  }
  window.__ISPF_OPERATOR_AGENT_FAB = true;

  var appId = (script.getAttribute("data-app-id") || "").trim() || appIdFromLocation();
  var apiBase = (script.getAttribute("data-api-base") || "/api/v1").replace(/\/$/, "");
  if (!appId) {
    return;
  }

  var STRINGS = {
    ru: {
      open: "Открыть ИИ-помощника",
      title: "ИИ-помощник",
      readOnly: "только чтение",
      docs: "документов",
      newChat: "Новый чат",
      close: "Закрыть",
      send: "Отправить",
      placeholder: "Спросите про это приложение…",
      thinking: "Думаю…",
      unavailable: "Языковая модель недоступна",
      failed: "Не удалось отправить",
      language: "Язык",
      move: "Можно перетащить",
      suggestions: [
        "Какие тревоги сейчас активны?",
        "Покажи сводку за смену",
        "Что в очереди задач?",
      ],
    },
    en: {
      open: "Open AI assistant",
      title: "AI assistant",
      readOnly: "read-only",
      docs: "documents",
      newChat: "New chat",
      close: "Close",
      send: "Send",
      placeholder: "Ask about this application…",
      thinking: "Thinking…",
      unavailable: "Language model is unavailable",
      failed: "Send failed",
      language: "Language",
      move: "Drag to move",
      suggestions: ["Which alarms are active?", "Summarize this shift", "What is in the task queue?"],
    },
  };
  var LANG_KEY = "ispf-operator-agent-lang";
  var POS_KEY = "ispf-operator-agent-pos";
  var lang = initialLang();
  var text = STRINGS[lang];

  var capturedToken = "";
  var capturedUser = "";
  var sessionId = null;
  var messages = [];
  var pending = false;
  var open = false;
  var status = null;
  var root = null;
  var fab = null;

  hookFetch();
  hookXhr();
  hookHistory();
  window.addEventListener("storage", onStorage);
  setInterval(syncVisibility, 1000);
  syncVisibility();

  function initialLang() {
    var saved = "";
    try {
      saved = localStorage.getItem(LANG_KEY) || "";
    } catch (ignore) {}
    if (saved === "ru" || saved === "en") {
      return saved;
    }
    var explicit = (script.getAttribute("data-lang") || "").trim();
    if (/^(en)\b/i.test(explicit)) {
      return "en";
    }
    return "ru";
  }

  function setLang(next) {
    if ((next !== "ru" && next !== "en") || next === lang) {
      return;
    }
    lang = next;
    text = STRINGS[lang];
    try {
      localStorage.setItem(LANG_KEY, lang);
    } catch (ignore) {}
    if (fab) {
      fab.setAttribute("aria-label", fabLabel());
      fab.title = fabLabel();
    }
    render();
  }

  function appIdFromLocation() {
    var match = (location.pathname || "").match(/^\/apps\/([^/]+)/);
    return match ? decodeURIComponent(match[1]) : "";
  }

  function loginScreen() {
    var path = (location.pathname || "/").replace(/\/+$/, "") || "/";
    return /\/(auth\/login|auth\/register|login|signin|sign-in|register)$/i.test(path);
  }

  function hookHistory() {
    function wrap(name) {
      var original = history[name];
      if (!original || original.__ispfAgentHook) {
        return;
      }
      function wrapped() {
        var result = original.apply(this, arguments);
        syncVisibility();
        return result;
      }
      wrapped.__ispfAgentHook = true;
      history[name] = wrapped;
    }
    wrap("pushState");
    wrap("replaceState");
    window.addEventListener("popstate", syncVisibility);
  }

  function hookFetch() {
    if (!window.fetch || window.fetch.__ispfAgentHook) {
      return;
    }
    var original = window.fetch.bind(window);
    function wrapped(input, init) {
      try {
        noteRequest(requestUrl(input), requestAuth(input, init), requestMethod(input, init));
      } catch (ignore) {
        /* capture must not break the pack */
      }
      return original(input, init);
    }
    wrapped.__ispfAgentHook = true;
    window.fetch = wrapped;
  }

  function hookXhr() {
    var proto = XMLHttpRequest && XMLHttpRequest.prototype;
    if (!proto || proto.__ispfAgentHook) {
      return;
    }
    var open = proto.open;
    var setHeader = proto.setRequestHeader;
    proto.open = function (method, url) {
      this.__ispfMethod = method;
      this.__ispfUrl = url;
      return open.apply(this, arguments);
    };
    proto.setRequestHeader = function (name, value) {
      if (name && String(name).toLowerCase() === "authorization") {
        noteRequest(String(this.__ispfUrl || ""), String(value || ""), String(this.__ispfMethod || ""));
      }
      return setHeader.apply(this, arguments);
    };
    proto.__ispfAgentHook = true;
  }

  function requestUrl(input) {
    if (typeof input === "string") {
      return input;
    }
    if (input && typeof input.url === "string") {
      return input.url;
    }
    return "";
  }

  function requestMethod(input, init) {
    if (init && init.method) {
      return init.method;
    }
    if (input && input.method) {
      return input.method;
    }
    return "GET";
  }

  function requestAuth(input, init) {
    var headers = (init && init.headers) || (input && input.headers);
    if (!headers) {
      return "";
    }
    if (typeof headers.get === "function") {
      return headers.get("Authorization") || headers.get("authorization") || "";
    }
    return headers.Authorization || headers.authorization || "";
  }

  function noteRequest(url, authorization, method) {
    if (url.indexOf("/api/") < 0 && url.indexOf(apiBase) < 0) {
      return;
    }
    if (String(method || "").toUpperCase() === "POST" && url.indexOf("/auth/logout") >= 0) {
      forgetToken();
      return;
    }
    var token = bearerOf(authorization);
    if (token) {
      rememberToken(token);
    }
  }

  function bearerOf(value) {
    var match = String(value || "").match(/Bearer\s+(\S+)/i);
    return match ? match[1] : "";
  }

  function readStoredToken() {
    var stores = [];
    try {
      stores.push(sessionStorage);
    } catch (ignore) {}
    try {
      stores.push(localStorage);
    } catch (ignore) {}
    for (var i = 0; i < stores.length; i++) {
      var session = stores[i].getItem("ispf-auth-session");
      if (session) {
        try {
          var parsed = JSON.parse(session);
          if (parsed && parsed.token) {
            return { token: String(parsed.token), user: String(parsed.username || "") };
          }
        } catch (ignore) {}
      }
    }
    for (var j = 0; j < stores.length; j++) {
      var plain = stores[j].getItem("token");
      if (plain && plain.length > 8) {
        var login = stores[j].getItem("mes_auth_login") || "";
        return { token: plain, user: login };
      }
    }
    return null;
  }

  function onStorage(event) {
    if (!event || event.key === "ispf-auth-session" || event.key === "token" || event.key === null) {
      if (!readStoredToken()) {
        forgetToken();
      }
      syncVisibility();
    }
  }

  function currentIdentity() {
    if (capturedToken) {
      return { token: capturedToken, user: capturedUser };
    }
    return readStoredToken();
  }

  function rememberToken(token) {
    var stored = readStoredToken();
    var user = stored && stored.token === token ? stored.user : capturedUser;
    if (token !== capturedToken) {
      if (capturedToken && token !== capturedToken) {
        resetChat();
      }
      capturedToken = token;
      capturedUser = user || "";
    }
    syncVisibility();
  }

  function forgetToken() {
    capturedToken = "";
    capturedUser = "";
    resetChat();
    if (root) {
      root.hidden = true;
    }
    open = false;
  }

  function resetChat() {
    sessionId = null;
    if (root) {
      var input = root.querySelector(".ispf-op-agent-compose textarea");
      if (input) input.value = "";
    }
    messages = [];
    pending = false;
    status = null;
    render();
  }

  function syncVisibility() {
    if (loginScreen()) {
      open = false;
      if (root) {
        root.hidden = true;
        render();
      }
      return;
    }
    var identity = currentIdentity();
    if (!identity || !identity.token) {
      if (root) {
        root.hidden = true;
      }
      return;
    }
    if (identity.token !== capturedToken) {
      rememberToken(identity.token);
      return;
    }
    ensureUi();
    root.hidden = false;
  }

  function ensureUi() {
    if (root) {
      return;
    }
    var href = script.src || "/ispf-embed/operator-agent-fab.js";
    var css = document.createElement("link");
    css.rel = "stylesheet";
    css.href = href.replace(/\.js(\?.*)?$/, ".css$1");
    document.head.appendChild(css);

    root = document.createElement("div");
    root.id = "ispf-operator-agent";
    fab = document.createElement("button");
    fab.type = "button";
    fab.className = "ispf-op-agent-fab";
    fab.textContent = "AI";
    fab.setAttribute("aria-label", fabLabel());
    fab.title = fabLabel();
    fab.addEventListener("click", function (event) {
      if (fab.dataset.dragged === "1") {
        fab.dataset.dragged = "";
        event.preventDefault();
        event.stopPropagation();
        return;
      }
      open = !open;
      fab.classList.toggle("open", open);
      fab.textContent = open ? "×" : "AI";
      fab.setAttribute("aria-expanded", open ? "true" : "false");
      render();
      if (open) {
        loadStatus();
      }
    });
    hookDrag();
    root.appendChild(fab);
    document.body.appendChild(root);
    applyPos(readPos());
    window.addEventListener("resize", function () {
      applyPos(clampPos(readPos()));
    });
  }

  function fabLabel() {
    return text.open + ". " + text.move;
  }

  function readPos() {
    try {
      var raw = localStorage.getItem(POS_KEY);
      if (raw) {
        var parsed = JSON.parse(raw);
        if (parsed && typeof parsed.x === "number" && typeof parsed.y === "number") {
          return clampPos(parsed);
        }
      }
    } catch (ignore) {}
    return clampPos({
      x: window.innerWidth - 72,
      y: window.innerHeight - 72,
    });
  }

  function clampPos(pos) {
    var size = 52;
    var margin = 8;
    return {
      x: Math.min(Math.max(margin, pos.x), Math.max(margin, window.innerWidth - size - margin)),
      y: Math.min(Math.max(margin, pos.y), Math.max(margin, window.innerHeight - size - margin)),
    };
  }

  function applyPos(pos) {
    if (!fab) {
      return;
    }
    fab.style.left = pos.x + "px";
    fab.style.top = pos.y + "px";
    fab.style.right = "auto";
    fab.style.bottom = "auto";
    placeDrawer(pos);
  }

  function placeDrawer(pos) {
    var drawer = root && root.querySelector(".ispf-op-agent-drawer");
    if (!drawer) {
      return;
    }
    var width = Math.min(420, window.innerWidth - 16);
    var height = drawer.offsetHeight || 360;
    var left = pos.x + 52 - width;
    if (left < 8) {
      left = 8;
    }
    if (left + width > window.innerWidth - 8) {
      left = Math.max(8, window.innerWidth - width - 8);
    }
    var top = pos.y - height - 12;
    if (top < 8) {
      top = pos.y + 64;
    }
    if (top + height > window.innerHeight - 8) {
      top = Math.max(8, window.innerHeight - height - 8);
    }
    drawer.style.left = left + "px";
    drawer.style.top = top + "px";
    drawer.style.right = "auto";
    drawer.style.bottom = "auto";
    drawer.style.width = width + "px";
  }

  function hookDrag() {
    var drag = null;
    fab.addEventListener("pointerdown", function (event) {
      if (event.button != null && event.button !== 0) {
        return;
      }
      var pos = readPos();
      drag = {
        id: event.pointerId,
        sx: event.clientX,
        sy: event.clientY,
        ox: pos.x,
        oy: pos.y,
        moved: false,
      };
      try {
        fab.setPointerCapture(event.pointerId);
      } catch (ignore) {}
    });
    fab.addEventListener("pointermove", function (event) {
      if (!drag || drag.id !== event.pointerId) {
        return;
      }
      var dx = event.clientX - drag.sx;
      var dy = event.clientY - drag.sy;
      if (!drag.moved && Math.abs(dx) + Math.abs(dy) < 6) {
        return;
      }
      drag.moved = true;
      fab.classList.add("dragging");
      applyPos(clampPos({ x: drag.ox + dx, y: drag.oy + dy }));
    });
    function endDrag(event) {
      if (!drag || drag.id !== event.pointerId) {
        return;
      }
      var moved = drag.moved;
      drag = null;
      fab.classList.remove("dragging");
      if (!moved) {
        return;
      }
      fab.dataset.dragged = "1";
      var left = parseFloat(fab.style.left);
      var top = parseFloat(fab.style.top);
      try {
        localStorage.setItem(POS_KEY, JSON.stringify(clampPos({ x: left, y: top })));
      } catch (ignore) {}
    }
    fab.addEventListener("pointerup", endDrag);
    fab.addEventListener("pointercancel", endDrag);
  }

  // A hosted application can offer a local preview. Only application code
  // supplies the review callback. Agent output is always rendered as text.
  function draftProvider() {
    var detail = { appId: appId, locale: lang };
    window.dispatchEvent(new CustomEvent("ispf:operator-draft", { detail: detail }));
    return detail.label && typeof detail.prepare === "function" ? detail : null;
  }

  function render() {
    if (!root) {
      return;
    }
    var existing = root.querySelector(".ispf-op-agent-drawer");
    if (!open) {
      if (existing) {
        existing.remove();
      }
      return;
    }
    var provider = draftProvider();
    var unsent = existing ? existing.querySelector("textarea").value : "";
    var drawer = existing || document.createElement("div");
    drawer.className = "ispf-op-agent-drawer";
    drawer.setAttribute("role", "dialog");
    drawer.setAttribute("aria-label", text.title);
    var docs =
      status && typeof status.documentCount === "number" && status.documentCount > 0
        ? " · " + status.documentCount + " " + text.docs
        : "";
    var title = (status && status.title) || appId;
    var log = messages
      .map(function (message, index) {
        return (
          '<div class="ispf-op-agent-bubble ' +
          message.role +
          '">' +
          escapeHtml(message.text) +
          (message.review && index === messages.length - 1
            ? '<button type="button" class="ispf-op-agent-review" data-review="' + index + '">' +
              escapeHtml(message.reviewLabel) + "</button>"
            : "") +
          "</div>"
        );
      })
      .join("");
    if (!messages.length && !pending) {
      log = text.suggestions
        .map(function (suggestion) {
          return (
            '<button type="button" class="ispf-op-agent-bubble agent" data-suggest="' +
            escapeAttr(suggestion) +
            '">' +
            escapeHtml(suggestion) +
            "</button>"
          );
        })
        .join("");
    }
    if (pending) {
      log += '<div class="ispf-op-agent-bubble agent">' + escapeHtml(text.thinking) + "</div>";
    }
    var unavailable =
      status && status.provider && status.provider.available === false
        ? '<div class="ispf-op-agent-alert">' + escapeHtml(text.unavailable) + "</div>"
        : "";
    drawer.innerHTML =
      '<div class="ispf-op-agent-head"><div><strong>' +
      escapeHtml(text.title) +
      '</strong><p class="ispf-op-agent-sub">' +
      escapeHtml(title) +
      " · " +
      escapeHtml(text.readOnly) +
      escapeHtml(docs) +
      '</p></div><div class="ispf-op-agent-actions"><div class="ispf-op-agent-lang" role="group" aria-label="' +
      escapeAttr(text.language) +
      '"><button type="button" data-lang="ru" aria-pressed="' +
      (lang === "ru" ? "true" : "false") +
      '">RU</button><button type="button" data-lang="en" aria-pressed="' +
      (lang === "en" ? "true" : "false") +
      '">EN</button></div><button type="button" data-action="new">' +
      escapeHtml(text.newChat) +
      '</button><button type="button" data-action="close" aria-label="' +
      escapeAttr(text.close) +
      '">×</button></div></div>' +
      unavailable +
      '<div class="ispf-op-agent-log">' +
      log +
      '</div><form class="ispf-op-agent-compose"><textarea name="message" placeholder="' +
      escapeAttr(text.placeholder) +
      '"></textarea><div class="ispf-op-agent-compose-row"><button type="submit"' +
      (pending ? " disabled" : "") +
      ">" +
      escapeHtml(text.send) +
      "</button>" +
      (provider
        ? '<button type="submit" data-draft' + (pending ? " disabled" : "") + ">" +
          escapeHtml(provider.label) + "</button>"
        : "") +
      "</div></form>";
    drawer.querySelector("textarea").value = unsent;
    var review = drawer.querySelector("[data-review]");
    if (review) {
      review.addEventListener("click", function () {
        var item = messages[Number(review.dataset.review)];
        if (!item || !item.review) return;
        try {
          item.review();
          item.review = null;
          open = false;
          fab.classList.remove("open");
          fab.textContent = "AI";
          fab.setAttribute("aria-expanded", "false");
        } catch (error) {
          item.text = error.message || text.failed;
          item.review = null;
        }
        render();
      });
    }
    if (!existing) {
      root.appendChild(drawer);
    }
    drawer.querySelectorAll(".ispf-op-agent-lang [data-lang]").forEach(function (button) {
      button.addEventListener("click", function () {
        setLang(button.getAttribute("data-lang"));
      });
    });
    drawer.querySelector('[data-action="close"]').addEventListener("click", function () {
      open = false;
      fab.classList.remove("open");
      fab.textContent = "AI";
      render();
    });
    drawer.querySelector('[data-action="new"]').addEventListener("click", function () {
      if (pending && sessionId) {
        agent("/sessions/" + encodeURIComponent(sessionId) + "/cancel", { method: "POST" }).catch(
          function () {}
        );
      }
      resetChat();
      render();
    });
    drawer.querySelectorAll("[data-suggest]").forEach(function (button) {
      button.addEventListener("click", function () {
        send(button.getAttribute("data-suggest") || "");
      });
    });
    drawer.querySelector("form").addEventListener("submit", function (event) {
      event.preventDefault();
      var field = drawer.querySelector("textarea");
      if (pending || !field.value.trim()) return;
      var raw = field.value;
      var draft = draftProvider();
      var explicit = event.submitter && event.submitter.hasAttribute("data-draft");
      if (explicit && !draft) return;
      field.value = "";
      send(raw, draft && (explicit || (draft.matches && draft.matches(raw))) ? draft : null);
    });
    var logEl = drawer.querySelector(".ispf-op-agent-log");
    logEl.scrollTop = logEl.scrollHeight;
    placeDrawer(readPos());
  }

  function loadStatus() {
    agent("/status", { method: "GET" })
      .then(function (body) {
        status = body;
        render();
      })
      .catch(function (error) {
        if (error && error.status === 401) {
          forgetToken();
        }
      });
  }

  function pageContext() {
    var host = document.getElementById("ispf-operator-agent");
    function outside(node) {
      return node && (!host || !host.contains(node));
    }
    var heading = "";
    var heads = document.querySelectorAll("h1, h2");
    for (var i = 0; i < heads.length; i++) {
      var label = (heads[i].innerText || "").replace(/\s+/g, " ").trim();
      if (outside(heads[i]) && label) {
        heading = label;
        break;
      }
    }
    var lines = [];
    var tables = document.querySelectorAll("table");
    for (var t = 0; t < tables.length && lines.length < 40; t++) {
      if (!outside(tables[t])) {
        continue;
      }
      var rows = tables[t].querySelectorAll("tr");
      for (var r = 0; r < rows.length && lines.length < 40; r++) {
        var cells = rows[r].querySelectorAll("th, td");
        var parts = [];
        for (var c = 0; c < cells.length && c < 12; c++) {
          var bit = (cells[c].innerText || "").replace(/\s+/g, " ").trim();
          if (bit) {
            parts.push(bit);
          }
        }
        if (parts.length) {
          lines.push(parts.join(" | "));
        }
      }
    }
    var table = lines.join("\n");
    if (table.length > 4000) {
      table = table.slice(0, 4000);
    }
    if (!heading && !table) {
      return "";
    }
    return (
      "\n\n[Контекст экрана. Это то, что пользователь видит сейчас. Если вопрос про открытый раздел, отвечай по этой таблице и не пиши, что данных нет, когда строки ниже есть.]\n" +
      "Страница: " +
      (location.pathname || "") +
      "\n" +
      (heading ? "Заголовок: " + heading + "\n" : "") +
      (table ? "Таблица:\n" + table : "")
    );
  }

  function send(raw, draft) {
    var message = String(raw || "").trim();
    var identity = currentIdentity();
    if (!message || pending || !identity) {
      return;
    }
    messages.push({ role: "user", text: message });
    pending = true;
    render();
    var locale = lang;
    var conversation = messages;
    ensureSession(identity)
      .then(function (id) {
        if (messages !== conversation) return;
        sessionId = id;
        function ask(prompt) {
          if (messages !== conversation || !pending) return Promise.reject(new Error(text.failed));
          return agent("/sessions/" + encodeURIComponent(id) + "/messages", {
            method: "POST",
            body: JSON.stringify({ message: prompt, uiLocale: locale }),
          }).then(function (body) {
            return (body && (body.summary || body.assistantSummary)) || "";
          });
        }
        if (draft) return draft.prepare(message, ask);
        return ask(message + pageContext()).then(function (answer) {
          return { text: answer };
        });
      })
      .then(function (result) {
        if (messages !== conversation) return;
        messages.push({
          role: "agent",
          text: String(result.text || ""),
          review: typeof result.review === "function" ? result.review : null,
          reviewLabel: String(result.reviewLabel || ""),
        });
      })
      .catch(function (error) {
        if (messages !== conversation) return;
        if (error && error.status === 401) {
          forgetToken();
          return;
        }
        messages.push({
          role: "agent",
          text: text.failed + ": " + ((error && error.message) || "error"),
        });
      })
      .then(function () {
        if (messages !== conversation) return;
        pending = false;
        render();
      });
  }

  function ensureSession() {
    if (sessionId) {
      return Promise.resolve(sessionId);
    }
    return agent("/sessions", { method: "POST" }).then(function (body) {
      return body.sessionId;
    });
  }

  function agent(path, options) {
    var identity = currentIdentity();
    if (!identity || !identity.token) {
      return Promise.reject(new Error("no session"));
    }
    var headers = {
      Authorization: "Bearer " + identity.token,
      Accept: "application/json",
    };
    if (options.body) {
      headers["Content-Type"] = "application/json";
    }
    return fetch(apiBase + "/operator-apps/" + encodeURIComponent(appId) + "/agent" + path, {
      method: options.method || "GET",
      headers: headers,
      body: options.body,
    }).then(function (response) {
      if (response.status === 401) {
        var error = new Error("unauthorized");
        error.status = 401;
        throw error;
      }
      if (!response.ok) {
        return response.text().then(function (body) {
          throw new Error(body || String(response.status));
        });
      }
      if (response.status === 204) {
        return {};
      }
      return response.json();
    });
  }

  function escapeHtml(value) {
    return String(value || "")
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/>/g, "&gt;");
  }

  function escapeAttr(value) {
    return escapeHtml(value).replace(/"/g, "&quot;");
  }
})();
