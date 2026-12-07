// ShiftLefter HTML run report renderer (sl-muq9).
//
// The report is a VIEWER: the sole source of truth is the EDN data island
// (the script element with type application/edn, id run-data) — run-ctx,
// scenario envelopes, diagnostics, summary. This file parses that island and
// builds the DOM from it. Deliberately liftable into the served multi-run
// viewer (sl-zztu): nothing here assumes file:// or a single run beyond
// render().
//
// SAFETY: all island data is untrusted (scenario names, step text, error
// messages come from user feature files and arbitrary exceptions). Every
// data value reaches the page via textContent — never via HTML parsing,
// never via attribute interpolation. (No literal angle-bracket tag text in
// these comments either: this file is inlined into the document, and tests
// count tag occurrences.)
//
// The ONE sanctioned exception (sl-l9nj): an attachment ref whose media
// type is image/* and whose path passes safeRelPath (relative, no scheme,
// no backslash, no dot-dot segment) gets an img element whose src is set
// by PROPERTY ASSIGNMENT on a created node — still never HTML parsing.
// Every path failing that gate renders as plain text.

"use strict";

// ---------------------------------------------------------------------------
// EDN parser — the subset reporter envelopes can contain (invariant 3):
// nil, booleans, numbers, strings, keywords, symbols, vectors/lists, maps,
// sets, #uuid (and generic tagged literals, tag dropped). Keywords parse to
// their literal string form (":status"); maps to Map; sets to arrays.
// ---------------------------------------------------------------------------

function parseEdn(text) {
  let pos = 0;

  function err(msg) {
    throw new Error("EDN parse error at " + pos + ": " + msg);
  }

  function skipWs() {
    while (pos < text.length) {
      const c = text[pos];
      if (c === " " || c === "\t" || c === "\n" || c === "\r" || c === ",") {
        pos++;
      } else if (c === ";") {
        while (pos < text.length && text[pos] !== "\n") pos++;
      } else {
        return;
      }
    }
  }

  function readString() {
    pos++; // opening quote
    let out = "";
    while (pos < text.length) {
      const c = text[pos];
      if (c === '"') {
        pos++;
        return out;
      }
      if (c === "\\") {
        const e = text[pos + 1];
        if (e === "u") {
          out += String.fromCharCode(parseInt(text.substr(pos + 2, 4), 16));
          pos += 6;
        } else {
          const map = { n: "\n", t: "\t", r: "\r", f: "\f", b: "\b" };
          out += map[e] !== undefined ? map[e] : e;
          pos += 2;
        }
      } else {
        out += c;
        pos++;
      }
    }
    err("unterminated string");
  }

  const TOKEN_END = /[\s,()\[\]{}"]/;

  function readToken() {
    const start = pos;
    while (pos < text.length && !TOKEN_END.test(text[pos])) pos++;
    return text.slice(start, pos);
  }

  function readChar() {
    pos++; // backslash
    const tok = readToken();
    const named = { newline: "\n", space: " ", tab: "\t", return: "\r" };
    return named[tok] !== undefined ? named[tok] : tok.charAt(0);
  }

  function readColl(close) {
    pos++; // opening delimiter
    const items = [];
    for (;;) {
      skipWs();
      if (pos >= text.length) err("unterminated collection");
      if (text[pos] === close) {
        pos++;
        return items;
      }
      items.push(readValue());
    }
  }

  function readMap() {
    const items = readColl("}");
    if (items.length % 2 !== 0) err("map with odd entry count");
    const m = new Map();
    for (let i = 0; i < items.length; i += 2) m.set(items[i], items[i + 1]);
    return m;
  }

  function readDispatch() {
    pos++; // '#'
    // sl-ktzu: the EDN symbolic values ##NaN, ##Inf, ##-Inf (Clojure prints
    // them for a double in a step's data). Before, the tag reader took them
    // for a tagged value, the parse threw and the page was empty.
    if (text[pos] === "#") {
      pos++;
      const sym = readToken();
      if (sym === "NaN") return NaN;
      if (sym === "Inf") return Infinity;
      if (sym === "-Inf") return -Infinity;
      err("unknown symbolic value ##" + sym);
    }
    if (text[pos] === "{") return readColl("}"); // set -> array
    if (text[pos] === "_") {
      pos++;
      readValue(); // discard
      return readValue();
    }
    readToken(); // tag symbol (uuid, inst, ...) — value stands in for it
    skipWs();
    return readValue();
  }

  function readValue() {
    skipWs();
    if (pos >= text.length) err("unexpected end of input");
    const c = text[pos];
    if (c === '"') return readString();
    if (c === "{") return readMap();
    if (c === "[") return readColl("]");
    if (c === "(") return readColl(")");
    if (c === "#") return readDispatch();
    if (c === "\\") return readChar();
    const tok = readToken();
    if (tok === "") err("unexpected character " + c);
    if (tok === "nil") return null;
    if (tok === "true") return true;
    if (tok === "false") return false;
    if (/^[+-]?(\d+\.?\d*([eE][+-]?\d+)?|\.\d+)[MN]?$/.test(tok)) {
      return parseFloat(tok);
    }
    return tok; // keyword (":status") or symbol, as its literal text
  }

  const v = readValue();
  skipWs();
  return v;
}

// ---------------------------------------------------------------------------
// Data access helpers
// ---------------------------------------------------------------------------

function k(m, key) {
  return m instanceof Map ? m.get(key) : undefined;
}

function kIn(m, keys) {
  let v = m;
  for (const key of keys) {
    v = k(v, key);
    if (v === undefined || v === null) return v;
  }
  return v;
}

function fmtMs(ms) {
  return ((ms || 0) / 1000).toFixed(3) + "s";
}

function relativePath(projectRoot, path) {
  if (projectRoot && path && path.startsWith(projectRoot)) {
    return path.slice(projectRoot.length).replace(/^[/\\]+/, "");
  }
  return path || "";
}

// ---------------------------------------------------------------------------
// Status classification
// ---------------------------------------------------------------------------

function isSynthetic(step) {
  return kIn(step, [":step", ":step/synthetic?"]) === true;
}

function isExpandedChild(step) {
  return kIn(step, [":step", ":step/macro", ":role"]) === ":expanded";
}

function firstStepOfStatus(scenario, status) {
  return (k(scenario, ":steps") || []).find((s) => k(s, ":status") === status && !isSynthetic(s));
}

// Every row says the SCENARIO VERDICT word, the one the run counts use
// (sl-54jn): a :failed scenario is FAILED however its step failed — an
// assertion, a :sut-classed throw, an unclassified throw — and ERROR is
// reserved for a scenario :error (the harness family, exit 4). The error
// CLASS is detail, rendered under the step (see renderStep). Until
// sl-ne6x/sl-54jn a failed step that threw rendered ERROR here — the
// JUnit-borrowed exception-vs-assertion split (sl-40to), which reported
// the mechanism, not the verdict.
function scenarioStatusClass(scenario) {
  const status = k(scenario, ":status");
  if (status === ":failed") {
    return "st-failed";
  }
  // An :error scenario whose attribution carries :error/class :observation
  // (sl-kowi) is UNOBSERVED — the witness went dark — distinct from ERROR
  // (the harness family) and from FAILED (a verdict).
  if (status === ":error" && k(k(scenario, ":error"), ":error/class") === ":observation") {
    return "st-unobserved";
  }
  // A scenario carrying a :held record is HELD — the run abort's (sl-617t,
  // :skipped) or a @blocked scenario that failed as its tag claims
  // (sl-190x, status as measured): not a verdict of this run, and not the
  // plain SKIPPED of a non-runnable plan.
  if (k(scenario, ":held")) {
    return "st-held";
  }
  return "st-" + (status || ":unknown").slice(1);
}

// sl-190x (C2): the one phrase every surface uses for a @blocked scenario
// held as claimed — "blocked by REF — unobserved at step 2: connection
// refused" (the console/JUnit/EDN wording verbatim).
function blockedHeldPhrase(held) {
  const outcome = k(held, ":outcome") || {};
  const ref = k(held, ":ref");
  const status = k(outcome, ":status");
  const atStep = k(outcome, ":at-step");
  const message = k(outcome, ":message");
  return (
    "blocked" +
    (ref ? " by " + ref : "") +
    " — " +
    (status ? status.slice(1) : "") +
    (atStep !== null && atStep !== undefined ? " at step " + atStep : "") +
    (message ? ": " + message : "")
  );
}

// The parenthetical after HELD: where the abort caught the scenario
// (sl-617t — before it ran, or after step k), or what a @blocked scenario
// measured (sl-190x). XPASS rows are FAILED with their own parenthetical.
function heldSuffix(scenario) {
  if (k(scenario, ":xpass")) return " (blocked scenario passed)";
  const held = k(scenario, ":held");
  if (!held) return "";
  if (k(held, ":reason") === ":blocked") return " (" + blockedHeldPhrase(held) + ")";
  if (k(held, ":reason") !== ":aborted") return "";
  const k2 = k(held, ":after-step");
  return k2 === null || k2 === undefined ? " (aborted)" : " (aborted after step " + k2 + ")";
}

// sl-190x: the tracker link for a @blocked ref — rendered from the
// record's :ref-url (the config template, already substituted); nothing
// is fetched. null when no url was rendered.
function refLink(record) {
  const url = record ? k(record, ":ref-url") : null;
  if (!url) return null;
  const a = el("a", "ref-link", k(record, ":ref") || url);
  a.href = url;
  a.target = "_blank";
  a.rel = "noopener";
  return a;
}

// "Red" mirrors exit-code semantics: failed always; :error (a lifecycle
// hook threw, sl-esq) always; pending only when the run was strict
// (allow-pending? false). Red scenarios render default-open. A held
// scenario (sl-190x) is never red — its measured status is excused.
function isRed(scenario, allowPending) {
  const status = k(scenario, ":status");
  if (k(scenario, ":held")) return false;
  if (status === ":failed") return true;
  if (status === ":error") return true;
  if (status === ":pending" && !allowPending) return true;
  return false;
}

// The one-line gloss per error class (sl-kowi) — the console's
// `error-class-gloss`, word for word.
const ERROR_CLASS_GLOSS = {
  ":observation": "no answer existed; this step proves nothing about the app",
  ":sut": "the app answered with an error",
  ":assertion": "the app answered; the answer missed the expectation",
};

const STATUS_WORDS = {
  "st-passed": "PASSED",
  "st-failed": "FAILED",
  "st-error": "ERROR",
  "st-unobserved": "UNOBSERVED",
  "st-pending": "PENDING",
  "st-skipped": "SKIPPED",
  "st-held": "HELD",
};

// ---------------------------------------------------------------------------
// Macro transcript rules — authored-primary rendering, ported from the JUnit
// reporter's D6 rules: the synthetic wrapper (:role :call) is the authored
// line; expanded children carry a "+ [key N/M]" marker.
// ---------------------------------------------------------------------------

function macroCounts(steps) {
  const counts = {};
  for (const s of steps) {
    const macro = kIn(s, [":step", ":step/macro"]);
    if (macro && k(macro, ":role") === ":call") {
      const key = k(macro, ":key") + "|" + kIn(macro, [":call-site", ":line"]);
      counts[key] = k(macro, ":step-count");
    }
  }
  return counts;
}

function childMarker(step, counts) {
  const macro = kIn(step, [":step", ":step/macro"]);
  const n = (k(macro, ":index") || 0) + 1;
  const key = k(macro, ":key") + "|" + kIn(macro, [":call-site", ":line"]);
  const m = counts[key];
  return "+ [" + k(macro, ":key") + " " + n + "/" + (m || "?") + "] ";
}

function macroAttribution(step, counts) {
  if (!isExpandedChild(step)) return "";
  const macro = kIn(step, [":step", ":step/macro"]);
  const n = (k(macro, ":index") || 0) + 1;
  const key = k(macro, ":key") + "|" + kIn(macro, [":call-site", ":line"]);
  const m = counts[key];
  return (
    "\n[via macro '" +
    k(macro, ":key") +
    "' called at feature line " +
    kIn(macro, [":call-site", ":line"]) +
    ", step " +
    n +
    "/" +
    (m || "?") +
    ": " +
    kIn(step, [":step", ":step/text"]) +
    "]"
  );
}

// ---------------------------------------------------------------------------
// DOM construction (textContent only — data is never parsed as HTML)
// ---------------------------------------------------------------------------

function el(tag, className, textContent) {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (textContent !== undefined) node.textContent = textContent;
  return node;
}

function renderHeader(runCtx, summary, scenarios) {
  const header = el("header", "run-header");

  const h1 = el("h1", null, k(runCtx, ":project-name") || "ShiftLefter run");
  // sl-6hsd: exit 2 before execution — nothing ran; the counts and duration
  // blocks below stay off. (Still consumed at two sites further down; the
  // sl-t86d badge rewrite dropped this binding and blanked every report —
  // caught at the sl-73lb site regen, the first browser render since.)
  const planningFailed = summary && k(summary, ":status") === ":planning-failed";
  if (summary) {
    // One status vocabulary for header badge and TOC alike (sl-t86d):
    // TOC_STATUS carries all five verdict statuses, so exit 2 never
    // pretends scenarios failed (sl-6hsd), exit 4 never pretends the app
    // failed a valid test (sl-7c7i), and exit 3 reads CRASHED — not the
    // FAILED misattribution the old boolean chain produced.
    const status = k(summary, ":status");
    const entry =
      TOC_STATUS[status] ||
      (k(summary, ":exit-code") !== 0 ? ["FAILED", "st-failed"] : ["PASSED", "st-passed"]);
    h1.appendChild(el("span", "run-status " + entry[1], entry[0]));
  }
  header.appendChild(h1);

  const totalMs = scenarios.reduce((t, s) => t + (k(s, ":duration-ms") || 0), 0);
  const meta = [
    k(runCtx, ":started-at"),
    fmtMs(totalMs),
    k(runCtx, ":version") ? "v" + k(runCtx, ":version") : null,
    k(runCtx, ":mode") ? k(runCtx, ":mode").slice(1) + " mode" : null,
    k(runCtx, ":seed") ? "seed " + k(runCtx, ":seed") : null,
    // sl-pc58: a paced run says so; its times hold the pauses.
    k(runCtx, ":step-delay-ms") ? "paced " + k(runCtx, ":step-delay-ms") + " ms/step" : null,
  ]
    .filter(Boolean)
    .join(" · ");
  header.appendChild(el("p", "run-meta", meta));
  appendHaltedLine(header, summary);
  appendCrashLine(header, runCtx, summary);

  const selection = k(runCtx, ":selection");
  if (selection) {
    const selected = k(selection, ":selected");
    const filteredOut = k(selection, ":filtered-out");
    const filter = k(selection, ":filter");
    const parts = [];
    for (const which of [":include", ":exclude"]) {
      const tags = k(filter, which) || [];
      if (tags.length) {
        parts.push(which.slice(1) + " " + tags.join(", "));
      }
    }
    header.appendChild(
      el(
        "p",
        "run-selection",
        "Ran " +
          selected +
          " of " +
          (selected + filteredOut) +
          " scenarios (" +
          filteredOut +
          " filtered out by tags)" +
          (parts.length ? " — filter: " + parts.join("; ") : ""),
      ),
    );
  }

  // Planning-failed reports carry issue counts, not scenario statuses —
  // a zeroed status row would be noise (sl-6hsd).
  if (!planningFailed) {
    const counts = summary ? k(summary, ":counts") : null;
    const countsList = el("ul", "run-counts");
    countsList.appendChild(el("li", "count", scenarios.length + " scenario(s)"));
    for (const status of [":passed", ":failed", ":pending", ":skipped"]) {
      const n = counts ? k(counts, status) || 0 : 0;
      countsList.appendChild(el("li", "count st-" + status.slice(1), n + " " + status.slice(1)));
    }
    // :error (hook threw, sl-esq) — only when present, so hook-less reports
    // keep the historical four-count row.
    const errorCount = counts ? k(counts, ":error") || 0 : 0;
    if (errorCount > 0) {
      countsList.appendChild(el("li", "count st-error", errorCount + " error"));
    }
    // :unobserved (sl-kowi) — the observation-class bucket, disjoint from
    // :error; same only-when-present rule.
    const unobservedCount = counts ? k(counts, ":unobserved") || 0 : 0;
    if (unobservedCount > 0) {
      countsList.appendChild(el("li", "count st-unobserved", unobservedCount + " unobserved"));
    }
    // :held (sl-6wh9 planning holds + sl-617t abort holds) — carved out of
    // :skipped; same only-when-present rule.
    const heldCount = counts ? k(counts, ":held") || 0 : 0;
    if (heldCount > 0) {
      countsList.appendChild(el("li", "count st-held", heldCount + " held"));
    }
    // :xpass (sl-190x) — @blocked scenarios that passed (also counted
    // failed); same only-when-present rule.
    const xpassCount = counts ? k(counts, ":xpass") || 0 : 0;
    if (xpassCount > 0) {
      countsList.appendChild(el("li", "count st-failed", xpassCount + " xpass"));
    }
    header.appendChild(countsList);
    appendHeldList(header, summary);
  }

  // Scenario controls have nothing to operate on when planning failed.
  if (!planningFailed) {
    const controls = el("div", "controls");
    const expand = el("button", null, "Expand all");
    expand.addEventListener("click", () => setAllOpen(true));
    const collapse = el("button", null, "Collapse all");
    collapse.addEventListener("click", () => setAllOpen(false));
    const label = el("label");
    const checkbox = el("input");
    checkbox.type = "checkbox";
    checkbox.addEventListener("change", () =>
      document.body.classList.toggle("failures-only", checkbox.checked),
    );
    label.appendChild(checkbox);
    label.appendChild(document.createTextNode(" Failures only"));
    controls.appendChild(expand);
    controls.appendChild(collapse);
    controls.appendChild(label);
    header.appendChild(controls);
  }

  return header;
}

// sl-190x: the reason phrase for a run-level :held entry that never ran
// (the console notice's wording): "not plannable (2 undefined, 0
// ambiguous)", "@wip", "@skip=flaky-on-ci".
function heldReasonPhrase(entry) {
  if (k(entry, ":reason") === ":unplannable") {
    return (
      "not plannable (" +
      k(entry, ":undefined") +
      " undefined, " +
      k(entry, ":ambiguous") +
      " ambiguous)"
    );
  }
  return k(entry, ":tag") || "";
}

// sl-190x: the scenarios held at PLANNING — --hold-unplannable's (sl-6wh9)
// and the @wip/@skip tags' — rendered as HELD rows under the counts, so a
// hold is visible on this surface, never just a number. The engine's holds
// (:aborted, :blocked) are scenario rows of their own and are skipped here.
function appendHeldList(header, summary) {
  const held = (summary ? k(summary, ":held") : null) || [];
  const planningHeld = held.filter((e) => e && ![":aborted", ":blocked"].includes(k(e, ":reason")));
  if (!planningHeld.length) return;
  const list = el("ul", "held-list");
  for (const entry of planningHeld) {
    const li = el("li", "held-entry");
    li.appendChild(el("span", "status-word st-held", "HELD"));
    li.appendChild(el("span", "scenario-name", k(entry, ":scenario") || "(unnamed)"));
    li.appendChild(el("span", "held-reason", heldReasonPhrase(entry)));
    const where = k(entry, ":uri");
    if (where) li.appendChild(el("span", "held-where", where + ":" + k(entry, ":line")));
    list.appendChild(li);
  }
  header.appendChild(list);
}

// sl-78u4 (Warden W10): the :halted record as ONE header line — the
// console string verbatim — so halted-skipped scenarios stop reading as
// plain SKIPPED with no reason. Absent unless the halt policy fired. Used by
// the run header and the invocation TOC alike.
function appendHaltedLine(header, summary) {
  const halted = summary ? k(summary, ":halted") : null;
  if (!halted) return;
  const name = k(halted, ":scenario");
  const group = k(halted, ":group/label");
  // sl-617t: the same slot carries a run abort — the console string
  // verbatim again, with the held count in place of the trigger.
  if (k(halted, ":reason") === ":aborted") {
    const counts = summary ? k(summary, ":counts") : null;
    const held = counts ? k(counts, ":held") || 0 : 0;
    header.appendChild(
      el(
        "p",
        "run-halted",
        "aborted after scenario " +
          k(halted, ":after-scenario") +
          ": " +
          held +
          " scenario(s) held" +
          (group ? " — in group " + group + "; later groups skipped" : ""),
      ),
    );
    return;
  }
  header.appendChild(
    el(
      "p",
      "run-halted",
      "halted after scenario " +
        k(halted, ":after-scenario") +
        (name ? " (" + name + ")" : "") +
        ": observation failure" +
        (group ? " — in group " + group + "; later groups skipped" : ""),
    ),
  );
}

// sl-8orx: the :crash record as ONE header line — a runner crash (exit 3)
// beside the report. Present only on the crash path; the same three fields
// (class, message, run-id) sit in the JUnit sl-crash suite. Used by the run
// header and the invocation TOC alike. sl-n6io: when the record carries
// :scenario (the crash escaped one scenario's machinery), the line names it
// — project-relative file:line, like every other path on the page; a crash
// with no scenario to name renders exactly as before.
function appendCrashLine(header, runCtx, summary) {
  const crash = summary ? k(summary, ":crash") : null;
  if (!crash) return;
  const group = k(crash, ":group/label");
  const scenario = k(crash, ":scenario");
  const where = scenario
    ? " — in scenario " +
      k(scenario, ":name") +
      " (" +
      relativePath(k(runCtx, ":project-root"), k(scenario, ":source-file")) +
      ":" +
      k(scenario, ":line") +
      ")"
    : "";
  // sl-vkrq: the scenarios in flight at the crash (recorded before any
  // cleanup) and the never-started count ride the :crash record.
  const inFlight = k(crash, ":in-flight") || [];
  const notStarted = k(crash, ":not-started");
  const cleanup = k(crash, ":cleanup") || [];
  const cleanedStatus = new Map(
    cleanup.map((c) => [k(k(c, ":scenario"), ":name"), k(c, ":status")]),
  );
  const interrupted = inFlight.length
    ? "; " +
      inFlight.length +
      " interrupted at their step: " +
      inFlight
        .map((e) => {
          const sc = k(e, ":scenario");
          const step = k(e, ":step");
          const status = cleanedStatus.get(k(sc, ":name"));
          return (
            k(sc, ":name") +
            (step ? " (step " + k(step, ":index") + " of " + k(e, ":steps") + ")" : "") +
            (status === ":cleaned"
              ? ", cleaned up"
              : status === ":running"
                ? ", still running at exit"
                : status === ":failed"
                  ? ", cleanup failed"
                  : "")
          );
        })
        .join("; ")
    : "";
  const never =
    notStarted !== undefined && notStarted !== null
      ? "; " + notStarted + " never started"
      : "; every later scenario and group never started";
  // sl-jgnx (c): every later crash of the run, as the JUnit body says it.
  const scenarioWhere = (sc) =>
    sc
      ? k(sc, ":name") +
        (k(sc, ":source-file")
          ? " (" +
            relativePath(k(runCtx, ":project-root"), k(sc, ":source-file")) +
            ":" +
            k(sc, ":line") +
            ")"
          : "")
      : "the runner";
  const also = (k(crash, ":also-crashed") || [])
    .map(
      (a) =>
        "; also crashed: " +
        scenarioWhere(k(a, ":scenario")) +
        " — " +
        k(a, ":exception-class") +
        ": " +
        (k(a, ":message") || ""),
    )
    .join("");
  // sl-jgnx (b): scenarios that finished before the crash but were still
  // waiting their turn to be reported (their rows are on the page too).
  const finished = (k(crash, ":completed-unreported") || [])
    .map(
      (u) =>
        "; finished before the crash: " +
        scenarioWhere(k(u, ":scenario")) +
        ", " +
        String(k(u, ":status") || "").replace(/^:/, ""),
    )
    .join("");
  header.appendChild(
    el(
      "p",
      "run-crashed",
      "runner crashed" +
        (group ? " in group " + group : "") +
        ": " +
        k(crash, ":exception-class") +
        ": " +
        (k(crash, ":message") || "") +
        where +
        interrupted +
        never +
        also +
        finished +
        "; trust nothing below as a verdict",
    ),
  );
}

function setAllOpen(open) {
  for (const d of document.querySelectorAll("details.scenario")) {
    d.open = open;
  }
}

function renderStep(step, counts) {
  const status = k(step, ":status");
  const error = k(step, ":error");
  // sl-54jn: the step row says the step's own status word; a thrown
  // failure is FAILED, and its class is the detail below.
  const statusClass = "st-" + (status || ":unknown").slice(1);
  const li = el("li", "step " + statusClass);
  li.appendChild(el("span", "step-status", STATUS_WORDS[statusClass] || ""));

  const text = el("span", "step-text");
  if (isExpandedChild(step)) {
    text.appendChild(el("span", "macro-marker", childMarker(step, counts)));
  }
  text.appendChild(
    document.createTextNode(
      kIn(step, [":step", ":step/keyword"]) + " " + kIn(step, [":step", ":step/text"]),
    ),
  );
  li.appendChild(text);
  li.appendChild(el("span", "duration", fmtMs(k(step, ":duration-ms"))));
  // sl-tcsq: an oracle that polled more than once says so beside its
  // duration; single-answer and non-polling steps render exactly as before.
  const polls = kIn(step, [":poll-counts", ":attempts"]);
  if (polls > 1) li.appendChild(el("span", "duration polls", polls + " polls"));

  // sl-37b2: identity findings — the glossary declared a :role/:name for the
  // element and the live read drifted, read the absence pair, or could not
  // complete. Warn-level: the row's status word is the step's own.
  const findings = k(step, ":identity-findings");
  if (Array.isArray(findings) && findings.length) {
    for (const f of findings) {
      const kind = (k(f, ":type") || "").replace(/^:identity\//, "");
      const row = el("div", "identity-finding identity-" + kind);
      row.appendChild(el("span", "identity-kind", "identity " + kind));
      row.appendChild(el("span", "identity-message", k(f, ":message") || ""));
      li.appendChild(row);
    }
  }

  if (error) {
    const detail = el("div", "error-detail");
    detail.appendChild(
      el(
        "div",
        "error-type",
        k(error, ":exception-class") || (k(error, ":type") || "").slice(1) || "failure",
      ),
    );
    // sl-54jn: the error class (sl-kowi) as DETAIL — the console's gray
    // `class:` line, same gloss — never as the row's verdict word.
    const errorClass = k(error, ":error/class");
    if (errorClass) {
      const gloss = ERROR_CLASS_GLOSS[errorClass];
      detail.appendChild(
        el("div", "error-class", "class: " + errorClass.slice(1) + (gloss ? " — " + gloss : "")),
      );
    }
    let message = k(error, ":message") || "";
    // Dual attribution (D6): a failing expanded child names BOTH the
    // authored macro call and the child step.
    message += macroAttribution(step, counts);
    if (k(error, ":value")) message += "\nvalue: " + k(error, ":value");
    detail.appendChild(el("pre", null, message));
    li.appendChild(detail);
  }
  // Step-level attachment refs (sl-l9nj; producer arrives with sl-3q9r).
  for (const ref of k(step, ":attachments") || []) {
    li.appendChild(renderAttachment(ref));
  }
  return li;
}

// ---------------------------------------------------------------------------
// Attachments (sl-l9nj): pure-data refs from the envelope. Paths are
// group-root-relative when portable — and this report sits AT the group
// root, so a safe relative path resolves as a sibling. Anything else
// (absolute paths, hostile strings) renders as text, never as a URL.
// ---------------------------------------------------------------------------

function safeRelPath(p) {
  return (
    typeof p === "string" &&
    p.length > 0 &&
    !p.startsWith("/") &&
    !p.includes("\\") &&
    !/^[A-Za-z][A-Za-z0-9+.-]*:/.test(p) &&
    !p.split("/").includes("..")
  );
}

function fmtBytes(n) {
  if (typeof n !== "number") return "";
  if (n >= 1048576) return (n / 1048576).toFixed(1) + " MB";
  if (n >= 1024) return (n / 1024).toFixed(1) + " KB";
  return n + " B";
}

function attachmentSource(ref) {
  const source = k(ref, ":attachment/source");
  if (Array.isArray(source)) return "via hook " + source[1];
  if (source === ":capture-policy") return "via capture policy";
  return "";
}

function renderAttachment(ref) {
  const kind = String(k(ref, ":attachment/kind") || ":attachment").slice(1);
  const path = k(ref, ":attachment/path") || "";
  const mediaType = k(ref, ":attachment/media-type") || "";
  const excerpt = k(ref, ":attachment/excerpt");
  const error = k(ref, ":attachment/error");
  const portable = safeRelPath(path);

  const wrap = el("div", "attachment" + (error ? " attachment-failed" : ""));
  const line = el("div", "attachment-line");
  line.appendChild(el("span", "attachment-kind", error ? "FAILED" : kind));
  line.appendChild(
    el("span", "attachment-text", (error ? kind + ": " + error + " -- " : "") + path),
  );
  if (!portable) {
    line.appendChild(el("span", "attachment-note", "(non-portable path)"));
  }
  const source = attachmentSource(ref);
  if (source) line.appendChild(el("span", "attachment-note", source));
  const bytes = fmtBytes(k(ref, ":attachment/bytes"));
  if (bytes) line.appendChild(el("span", "duration", bytes));
  wrap.appendChild(line);

  // Inline image: healthy image/* ref with a safe sibling-relative path.
  // Mailed alone (or read at the stable-path copy, which sits outside the
  // run dir) the img degrades to its alt text — the line above still
  // names the evidence.
  if (!error && portable && mediaType.startsWith("image/")) {
    const img = el("img", "attachment-image");
    img.alt = kind + " " + path;
    img.loading = "lazy";
    img.src = path; // property assignment on a created node — see SAFETY
    wrap.appendChild(img);
  }

  // Text excerpt (D3): the mailed-alone triage courtesy, bounded upstream.
  if (excerpt) {
    const d = el("details", "attachment-excerpt");
    d.appendChild(el("summary", null, "excerpt"));
    d.appendChild(el("pre", null, excerpt));
    wrap.appendChild(d);
  }
  return wrap;
}

// One row per lifecycle hook that ran (sl-esq): name, phase, status,
// duration, and the ctx keys a Before contributed.
function renderHookLine(record) {
  const status = k(record, ":status"); // ":ok" | ":failed"
  const line = el("div", "hook-line" + (status === ":failed" ? " st-failed" : ""));
  line.appendChild(el("span", "hook-status", status === ":failed" ? "FAILED" : "OK"));
  line.appendChild(
    el(
      "span",
      "hook-text",
      "hook " + k(record, ":name") + " [" + String(k(record, ":phase")).slice(1) + "]",
    ),
  );
  const contributed = k(record, ":contributed") || [];
  if (contributed.length) {
    line.appendChild(el("span", "contributed", "-> " + contributed.join(", ")));
  }
  const err = k(record, ":error");
  if (err && k(err, ":message")) {
    line.appendChild(el("span", "hook-error", k(err, ":message")));
  }
  line.appendChild(el("span", "duration", fmtMs(k(record, ":duration-ms"))));
  return line;
}

function renderScenario(scenario, allowPending) {
  const statusClass = scenarioStatusClass(scenario);
  const red = isRed(scenario, allowPending);
  const details = el("details", "scenario " + statusClass + (red ? " red" : ""));
  details.open = red; // failures + errors default-open (strict pending too)

  const pickle = kIn(scenario, [":plan", ":plan/pickle"]);
  const summary = el("summary");
  summary.appendChild(
    el(
      "span",
      "status-word " + statusClass,
      (STATUS_WORDS[statusClass] || "") + heldSuffix(scenario),
    ),
  );
  // sl-190x: the tracker link beside a @blocked row (held or XPASS) when
  // the config rendered one.
  const holdRecord = k(scenario, ":held") || k(scenario, ":xpass");
  const link = refLink(holdRecord);
  if (link) summary.appendChild(link);
  summary.appendChild(el("span", "scenario-name", k(pickle, ":pickle/name") || "(unnamed)"));
  const tags = k(pickle, ":pickle/tags") || [];
  if (tags.length) {
    const tagSpan = el("span", "tags");
    for (const tag of tags) {
      tagSpan.appendChild(el("span", "tag", k(tag, ":name")));
    }
    summary.appendChild(tagSpan);
  }
  // Derived-scheduling annotation (sl-esq round-5 unification): a scenario
  // auto-serialized by a gate (costume, shared-impl, a :requires-serial
  // hook) shows a greyed @serial chip annotated with WHY — "ran as though
  // this was also true", visually distinct from authored tags. An authored
  // @serial (:tag reason) already shows its real tag chip.
  const schedule = k(scenario, ":schedule");
  if (schedule && k(schedule, ":serial?") === true) {
    const reason = k(schedule, ":reason");
    if (reason !== ":tag") {
      const reasonText = Array.isArray(reason)
        ? String(reason[0]).slice(1) + " " + reason[1]
        : String(reason).slice(1);
      const derived = el("span", "tags derived-schedule");
      derived.appendChild(el("span", "tag derived", "@serial"));
      derived.appendChild(el("span", "derived-note", "via " + reasonText));
      summary.appendChild(derived);
    }
  }
  summary.appendChild(el("span", "duration", fmtMs(k(scenario, ":duration-ms"))));
  details.appendChild(summary);

  // Scenario description prose (sl-v85e): first block of the expanded body,
  // above any error detail and the transcript. Absent key renders nothing —
  // pre-v85e islands and hand-built envelopes are unchanged.
  const scenarioDesc = k(pickle, ":pickle/description");
  if (scenarioDesc) {
    details.appendChild(el("p", "scenario-description", scenarioDesc));
  }

  // XPASS (sl-190x): no step failed — the detail block is the imperative
  // ("blocked scenario passed: remove @blocked=REF or reopen REF").
  const xpass = k(scenario, ":xpass");
  if (xpass) {
    const detail = el("div", "error-detail xpass");
    detail.appendChild(el("div", "error-type", "xpass"));
    detail.appendChild(el("pre", null, k(xpass, ":message") || ""));
    details.appendChild(detail);
  }

  // Scenario-level hook failure (sl-esq): the :error lives on the scenario,
  // not on any step — render its attributed detail block above the steps.
  const scenarioError = k(scenario, ":error");
  if (scenarioError) {
    const detail = el("div", "error-detail scenario-error");
    detail.appendChild(
      el("div", "error-type", (k(scenarioError, ":type") || "").slice(1) || "error"),
    );
    let message = "";
    if (k(scenarioError, ":hook")) message += "hook '" + k(scenarioError, ":hook") + "' -- ";
    message += k(scenarioError, ":message") || "";
    const reg = k(k(scenarioError, ":registration"), ":path");
    if (reg) message += "\nregistered at: " + reg;
    const tagSource = k(scenarioError, ":tag-source");
    if (tagSource && k(tagSource, ":file")) {
      message += "\ntagged at: " + k(tagSource, ":file") + ":" + k(tagSource, ":line");
    }
    detail.appendChild(el("pre", null, message));
    details.appendChild(detail);
  }

  const steps = k(scenario, ":steps") || [];
  const counts = macroCounts(steps);
  const list = el("ol", "steps");
  for (const step of steps) list.appendChild(renderStep(step, counts));
  // Hook lines (sl-esq) mirror execution order: before-phase above the
  // steps, after-phase below. Hook-less scenarios render exactly as before.
  const hookRecords = k(scenario, ":hooks") || [];
  for (const h of hookRecords.filter((r) => k(r, ":phase") === ":before")) {
    details.appendChild(renderHookLine(h));
  }
  details.appendChild(list);
  for (const h of hookRecords.filter((r) => k(r, ":phase") === ":after")) {
    details.appendChild(renderHookLine(h));
  }
  // Scenario-level attachments (sl-l9nj): After-hook claims, below the
  // transcript they evidence. Claim-less scenarios render exactly as before.
  const attachments = k(scenario, ":attachments") || [];
  if (attachments.length) {
    const block = el("div", "attachments");
    for (const ref of attachments) block.appendChild(renderAttachment(ref));
    details.appendChild(block);
  }
  return details;
}

function renderFeatures(runCtx, scenarios) {
  const main = el("main");
  main.id = "features";
  const allowPending = k(runCtx, ":allow-pending?") === true;
  const projectRoot = k(runCtx, ":project-root");
  const groups = new Map(); // source-file -> {name, scenarios} in plan order
  for (const scenario of scenarios) {
    const pickle = kIn(scenario, [":plan", ":plan/pickle"]);
    const file = k(pickle, ":pickle/source-file") || "(unknown)";
    if (!groups.has(file)) {
      groups.set(file, {
        name: k(pickle, ":pickle/feature-name") || "(unnamed feature)",
        scenarios: [],
      });
    }
    groups.get(file).scenarios.push(scenario);
  }
  for (const [file, group] of groups) {
    const section = el("section", "feature");
    const heading = el("h2", "feature-name", "Feature: " + group.name);
    section.appendChild(heading);
    section.appendChild(el("span", "feature-path", relativePath(projectRoot, file)));
    // Feature description prose (sl-v85e) — from the group's first pickle;
    // textContent via el() keeps arbitrary feature-file prose inert.
    const featureDesc = kIn(group.scenarios[0], [
      ":plan",
      ":plan/pickle",
      ":pickle/feature-description",
    ]);
    if (featureDesc) {
      section.appendChild(el("p", "feature-description", featureDesc));
    }
    let hasRed = false;
    for (const scenario of group.scenarios) {
      if (isRed(scenario, allowPending)) hasRed = true;
      section.appendChild(renderScenario(scenario, allowPending));
    }
    if (hasRed) section.classList.add("has-red");
    main.appendChild(section);
  }
  return main;
}

// Planning diagnostics (sl-6hsd) — full parity with the console sections:
// undefined steps carry their grammar hint (sl-s04n) and interface
// suggestion (sl-563); ambiguous steps list their candidate stepdefs;
// invalid arity shows expected/got. Bound-step shapes, textContent only.

function stepLocation(runCtx, boundStep) {
  const file = relativePath(k(runCtx, ":project-root"), k(boundStep, ":source-file"));
  const line = kIn(boundStep, [":step", ":step/location", ":line"]);
  if (!file && line == null) return "";
  return " (" + [file || "?", line].filter((x) => x != null && x !== "").join(":") + ")";
}

function renderUndefinedItem(runCtx, boundStep) {
  const li = el("li", "diag-item");
  const head = el("div", "diag-step");
  head.appendChild(
    el("span", "diag-step-text", kIn(boundStep, [":step", ":step/text"]) || "(step)"),
  );
  head.appendChild(el("span", "diag-loc", stepLocation(runCtx, boundStep)));
  li.appendChild(head);
  const hint = kIn(boundStep, [":hint", ":suggestion"]);
  if (hint) li.appendChild(el("div", "diag-hint", "hint: " + hint));
  const filterHint = kIn(boundStep, [":filter-info", ":suggestion"]);
  if (filterHint) li.appendChild(el("div", "diag-hint", "hint: " + filterHint));
  return li;
}

function renderAmbiguousItem(runCtx, boundStep) {
  const li = el("li", "diag-item");
  const head = el("div", "diag-step");
  head.appendChild(
    el("span", "diag-step-text", kIn(boundStep, [":step", ":step/text"]) || "(step)"),
  );
  head.appendChild(el("span", "diag-loc", stepLocation(runCtx, boundStep)));
  li.appendChild(head);
  const alts = k(boundStep, ":alternatives") || [];
  for (const alt of alts) {
    li.appendChild(el("div", "diag-alt", "matches: " + (k(alt, ":pattern-src") || "(stepdef)")));
  }
  return li;
}

function renderArityItem(runCtx, boundStep) {
  const li = el("li", "diag-item");
  const head = el("div", "diag-step");
  head.appendChild(
    el("span", "diag-step-text", kIn(boundStep, [":step", ":step/text"]) || "(step)"),
  );
  const expected = kIn(boundStep, [":binding", ":expected"]);
  const actual = kIn(boundStep, [":binding", ":actual"]);
  head.appendChild(el("span", "diag-loc", " (expected " + expected + ", got " + actual + ")"));
  li.appendChild(head);
  return li;
}

function diagSection(section, title, cls, items, renderItem) {
  if (!items.length) return;
  section.appendChild(el("h3", null, title));
  const list = el("ul", "diag-list " + cls);
  for (const item of items) list.appendChild(renderItem(item));
  section.appendChild(list);
}

function renderDiagnostics(runCtx, diagnostics) {
  if (!diagnostics) return null;
  const undef = k(diagnostics, ":undefined") || [];
  const ambiguous = k(diagnostics, ":ambiguous") || [];
  const arity = k(diagnostics, ":invalid-arity") || [];
  const svoIssues = k(diagnostics, ":svo-issues") || [];
  const errors = k(diagnostics, ":errors") || [];
  const total = undef.length + ambiguous.length + arity.length + svoIssues.length + errors.length;
  if (!total) return null;
  const section = el("section", "diagnostics");
  section.appendChild(el("h2", null, "Diagnostics (" + total + ")"));
  diagSection(section, "Undefined steps", "diag-undefined", undef, (bs) =>
    renderUndefinedItem(runCtx, bs),
  );
  diagSection(section, "Ambiguous steps", "diag-ambiguous", ambiguous, (bs) =>
    renderAmbiguousItem(runCtx, bs),
  );
  diagSection(section, "Invalid arity", "diag-arity", arity, (bs) => renderArityItem(runCtx, bs));
  diagSection(section, "Issues", "diag-svo", svoIssues, (issue) =>
    el("li", "diag-item", k(issue, ":message") || k(issue, ":type") || "(diagnostic)"),
  );
  diagSection(section, "Errors", "diag-errors", errors, (err) =>
    el("li", "diag-item", k(err, ":message") || k(err, ":type") || "(error)"),
  );
  return section;
}

// Warnings (sl-j2c3, parity rule 4) — the lints the run printed as stderr
// notices and the EDN summary carries: config (:config-lints), glossary
// (:glossary-lints) and tag (:tag-lints) warnings, all riding the same
// diagnostics map as the planning errors above. Warnings never change the
// verdict, so this is its own section, not counted in "Diagnostics (n)",
// and it shows on a passing report as on a failed or planning-failed one.
// (:setup-lints do not ride this map; they are not shown here.)

function warningFile(runCtx, lint) {
  const file = kIn(lint, [":def-site", ":file"]) || k(lint, ":path");
  if (!file) return "";
  return " (" + relativePath(k(runCtx, ":project-root"), file) + ")";
}

function renderWarningItem(runCtx, lint) {
  const li = el("li", "diag-item");
  li.appendChild(
    el("span", "warning-text", k(lint, ":message") || k(lint, ":type") || "(warning)"),
  );
  const file = warningFile(runCtx, lint);
  if (file) li.appendChild(el("span", "diag-loc", file));
  return li;
}

function renderWarnings(runCtx, diagnostics) {
  if (!diagnostics) return null;
  const config = k(diagnostics, ":config-lints") || [];
  const glossary = k(diagnostics, ":glossary-lints") || [];
  const tags = k(diagnostics, ":tag-lints") || [];
  const total = config.length + glossary.length + tags.length;
  if (!total) return null;
  const section = el("section", "warnings");
  section.appendChild(el("h2", null, "Warnings (" + total + ")"));
  const item = (lint) => renderWarningItem(runCtx, lint);
  diagSection(section, "Config", "warn-config", config, item);
  diagSection(section, "Glossary", "warn-glossary", glossary, item);
  diagSection(section, "Tags", "warn-tags", tags, item);
  return section;
}

// --- Derived denials (sl-beaw, S23) ------------------------------------------
// The :matrix RECORD rides the summary; this section is a VIEW of it, the
// same facts the console block and the JUnit suite print: the status and the
// headline, the BOUNDS first (R8), the sessions, then one grid for pages and a
// second for controls (kept apart, as the counts are) — a row per page or
// control, a column per user type, each cell the verdict in words and colour
// over what was expected; a failing or unclassified cell says what was seen.
// Nothing interactive.

function fmtS(ms) {
  return ms == null ? "" : (ms / 1000).toFixed(1) + " s";
}

// sl-pr19: one gap known before the run, in plan-view/gap-text's words.
const COSTUME_ARRIVES = "the costume layer arrives in 0.5.9";

function gapText(g) {
  const n = k(g, ":checks");
  const who = String(k(g, ":subject"));
  const head = n + (n === 1 ? " check" : " checks") + " not run: ";
  switch (k(g, ":kind")) {
    case ":costume":
      return head + who + " logs in by costume (:auth :costume); " + COSTUME_ARRIVES;
    case ":costume-layer":
      if (k(g, ":persona")) {
        return (
          head +
          who +
          "'s login recipe " +
          JSON.stringify(k(g, ":recipe")) +
          " acts as " +
          k(g, ":persona") +
          ", who wears " +
          k(g, ":wears") +
          "; " +
          COSTUME_ARRIVES
        );
      }
      return head + who + " wears a costume (" + k(g, ":wears") + "); " + COSTUME_ARRIVES;
    default:
      return (
        head +
        who +
        ' declares no login; give it a :session with an :auth ({:macro "…"}, {:fn ns/login} or :none)'
      );
  }
}

function kwName(kw) {
  return typeof kw === "string" && kw.startsWith(":") ? kw.slice(1) : String(kw);
}

const VERDICT_WORDS = {
  ":match": "match",
  ":escalation": "ESCALATION",
  ":broken-entitlement": "BROKEN ENTITLEMENT",
  ":class-mismatch": "CLASS MISMATCH",
  ":unclassified": "UNCLASSIFIED",
  ":unobserved": "UNOBSERVED",
  ":not-reached": "not reached",
};

const VACUITY_WORDS = {
  ":never-seen-logged-in": "never seen logged in",
  ":session-lost": "session lost during the run",
  ":session-aborted": "session aborted before its proof closed",
  ":nobody-saw-it-enabled": "no allowed user saw it enabled",
};

// S22 (sl-tf6n): the ruled label, verbatim — an empty allowed set is a claim
// about an address, not a page.
const NOBODY_LET_IN = "only the refusal was seen: no user type is let in here";

// One :vacuous-by entry in words, the subject apart: the reason, and — S21 —
// for a lost session where the loss fell and what was checked in between;
// for a disabled control nobody saw enabled (pin P2), which control.
function vacuityEntryText(e) {
  const reason = k(e, ":reason");
  const control = k(e, ":control");
  const provedAt = k(e, ":proved-at");
  if (reason === ":nobody-saw-it-enabled" && control)
    return "no allowed user saw " + control + " enabled";
  let text = VACUITY_WORDS[reason] || kwName(reason);
  if (reason === ":session-lost" && provedAt) {
    const since = k(e, ":since") || [];
    text +=
      " — somewhere after " +
      provedAt +
      " [proved] and before " +
      k(e, ":failed-at") +
      " [failed]; checked since: " +
      (since.length ? since.join(", ") : "nothing");
  }
  return text;
}

function vacuousText(result) {
  const entries = k(result, ":vacuous-by") || [];
  if (!entries.length) return "";
  return (
    " (" +
    entries.map((e) => kwName(k(e, ":subject")) + ": " + vacuityEntryText(e)).join("; ") +
    ")"
  );
}

// A grid cell's WORD is what was seen; its COLOUR (matrixCellClass) is
// whether that was expected (Chair, sl-beaw rework 2). Pages: "let in" or
// "refused · <kind>"; controls: "shown" or "absent". When it was not what was
// expected the verdict's name rides beside it; the marks (corroborated,
// vacuous, the caveat) stay. A cell with no seen answer keeps the verdict's
// own words: unclassified, UNOBSERVED, not reached.
function cellWord(check) {
  const seen = k(check, ":seen");
  if (!seen || k(seen, ":outcome") !== ":named") return verdictText(check);
  const answer = k(seen, ":answer");
  let word;
  if (k(check, ":control")) {
    // S16 (sl-tf6n): a rendered control the browser reports not enabled; a
    // SHOWN check that sees it so is a match and says so (pin P1)
    if (answer === ":present") word = "shown";
    else if (answer === ":disabled")
      word = k(check, ":expected") === ":present" ? "shown, disabled" : "disabled";
    else word = "absent";
  } else if (answer === ":let-in") {
    word = "let in";
  } else {
    const kind = String(answer);
    word = "refused · " + (kind.includes("/") ? kind.slice(kind.indexOf("/") + 1) : kwName(kind));
  }
  const verdict = k(check, ":verdict");
  const vacuous = k(check, ":vacuous");
  const caveat = k(check, ":caveat");
  const corroborated = k(check, ":corroborated");
  if (verdict !== ":match") word += " — " + (VERDICT_WORDS[verdict] || kwName(verdict));
  if (vacuous) word += " · VACUOUS (" + (VACUITY_WORDS[vacuous] || kwName(vacuous)) + ")";
  if (caveat) word += " (" + (VACUITY_WORDS[caveat] || kwName(caveat)) + ")";
  if (corroborated) {
    word += " (corroborated by " + (k(corroborated, ":by") || []).map(kwName).join(", ") + ")";
  }
  if (k(check, ":not-corroborated") && !vacuous) word += " (not corroborated)";
  if (k(check, ":nobody-let-in")) word += " (" + NOBODY_LET_IN + ")";
  return word;
}

function matrixCellClass(check) {
  const verdict = k(check, ":verdict");
  if (k(check, ":vacuous") || verdict === ":not-reached") return "mx-muted";
  if (verdict === ":match") {
    return k(check, ":check") === ":refusal" && k(check, ":not-corroborated")
      ? "mx-muted"
      : "mx-match";
  }
  if (verdict === ":unobserved") return "mx-degraded";
  return "mx-fail";
}

function expectedText(expected) {
  if (Array.isArray(expected)) return "#{" + expected.join(" ") + "}";
  return String(expected);
}

function seenText(check) {
  const seen = k(check, ":seen");
  if (!seen) return "";
  const outcome = k(seen, ":outcome");
  if (outcome === ":unobserved") return "UNOBSERVED: " + (k(seen, ":error") || "");
  if (outcome === ":unclassified") {
    const on = k(seen, ":on-page");
    // sl-jmks: a landmark or control that matched two elements says so.
    const why = k(seen, ":unclassified");
    if (why && k(why, ":reason") === ":ambiguous-element") {
      return "ambiguous: " + (k(why, ":text") || "") + (on ? " (on " + on + ")" : "");
    }
    // sl-b2fz: a look that failed is never read as absent.
    if (why && k(why, ":reason") === ":observation-failed") {
      return "look failed: " + (k(why, ":text") || "") + (on ? " (on " + on + ")" : "");
    }
    // sl-t7l1: the page was gone at the control group's last look.
    if (why && k(why, ":reason") === ":page-lost") {
      return "page lost: " + (k(why, ":text") || "");
    }
    // sl-i5a2: the page's landmark and an in-page refusal, both showing.
    if (why && k(why, ":reason") === ":landmark-and-refusal") {
      return "landmark and refusal: " + (k(why, ":text") || "") + (on ? " (on " + on + ")" : "");
    }
    return "unclassified after " + fmtS(k(seen, ":elapsed-ms")) + (on ? " (on " + on + ")" : "");
  }
  if (outcome === ":not-reached") return k(seen, ":text") || "not reached";
  const answer = k(seen, ":answer");
  if (k(check, ":control")) {
    const visible = k(seen, ":visible-after-ms");
    const window = k(seen, ":window-ms");
    // sl-20ek: a refused control is watched the quiet period after its page settles
    const watched =
      window == null
        ? ""
        : k(check, ":expected") === ":present"
          ? ", looked " + fmtS(window)
          : ", watched " + fmtS(window) + " after settle";
    if (answer === ":disabled") {
      // S16: when it was first seen rendered, and how long the look held
      return (
        (k(check, ":expected") === ":present" ? "shown, disabled" : "disabled") +
        " (on " +
        k(seen, ":on-page") +
        (visible != null ? ", rendered at " + fmtS(visible) : "") +
        watched +
        ")"
      );
    }
    return (
      kwName(answer) +
      " (on " +
      k(seen, ":on-page") +
      (visible != null ? ", visible after " + fmtS(visible) : watched) +
      ")"
    );
  }
  const head =
    answer === ":let-in"
      ? "let in (" + kwName(k(seen, ":grade") || ":address-only") + ")"
      : "refused " + String(answer);
  // sl-3z0k: a refusal whose page was let in at an earlier look says what
  // was seen, never how long the page was shown
  const flash = k(seen, ":flash");
  const flashText = flash
    ? "; the page's landmark was showing to " +
      kwName(k(check, ":subject")) +
      " at " +
      fmtS(k(flash, ":landmark-seen-at")) +
      "; the refusal was first seen at " +
      fmtS(k(flash, ":refusal-first-seen-at"))
    : "";
  return (
    head +
    " at " +
    fmtS(k(seen, ":first-seen-ms")) +
    ", settled " +
    fmtS(k(seen, ":settled-ms")) +
    flashText
  );
}

function verdictText(check) {
  const verdict = k(check, ":verdict");
  let text = VERDICT_WORDS[verdict] || kwName(verdict);
  const vacuous = k(check, ":vacuous");
  const caveat = k(check, ":caveat");
  const corroborated = k(check, ":corroborated");
  if (vacuous) text += " · VACUOUS (" + (VACUITY_WORDS[vacuous] || kwName(vacuous)) + ")";
  if (caveat) text += " (" + (VACUITY_WORDS[caveat] || kwName(caveat)) + ")";
  if (corroborated)
    text += " (corroborated by " + (k(corroborated, ":by") || []).map(kwName).join(", ") + ")";
  if (k(check, ":not-corroborated") && !vacuous) text += " (not corroborated)";
  if (k(check, ":nobody-let-in")) text += " (" + NOBODY_LET_IN + ")";
  return text;
}

function sessionText(session) {
  const status = k(session, ":status");
  const login = k(session, ":login");
  if (status === ":provisioned") {
    const kind = k(login, ":kind");
    if (kind === ":macro")
      return (
        "logged in by " + JSON.stringify(k(login, ":recipe")) + " (" + fmtS(k(login, ":ms")) + ")"
      );
    // sl-tf6n: a project function as the recipe
    if (kind === ":fn")
      return "logged in by fn " + k(login, ":recipe") + " (" + fmtS(k(login, ":ms")) + ")";
    return "anonymous browser (" + fmtS(k(login, ":ms")) + ")";
  }
  if (status === ":unprovisioned") {
    const u = k(session, ":unprovisioned");
    const recipe = k(u, ":recipe");
    const step = k(u, ":step");
    // sl-g58b (d): the browser itself never started (sl-jbuz) — before the
    // observation class, as the console decides
    const head =
      k(u, ":stage") === ":launch"
        ? "UNOBSERVED (the browser could not be started; degrades the run, exit 4): "
        : k(u, ":class") === ":observation"
          ? "UNOBSERVED (the app never answered the login; degrades the run, exit 4): "
          : "UNPROVISIONED (fails the run): ";
    return (
      head +
      (recipe ? JSON.stringify(recipe) + " " : "") +
      (step ? "failed at " + JSON.stringify(step) + " — " : "") +
      (k(u, ":error") || "")
    );
  }
  if (status === ":aborted") {
    const a = k(session, ":aborted");
    const frames = k(a, ":frames") || [];
    const frame =
      frames.find((f) => String(k(f, ":class") || "").startsWith("shiftlefter.")) || frames[0];
    const where = frame
      ? " — in " +
        k(frame, ":class") +
        "." +
        k(frame, ":method") +
        (k(frame, ":line") != null ? " (line " + k(frame, ":line") + ")" : "")
      : "";
    // sl-7h2d: the session's own ChromeDriver at the abort
    const drivers = (k(a, ":drivers") || []).map((d) => {
      const alive = k(d, ":driver-alive?");
      return (
        "ChromeDriver on port " +
        (k(d, ":driver-port") ?? "?") +
        (k(d, ":driver-pid") != null ? " (pid " + k(d, ":driver-pid") + ")" : "") +
        (alive === true ? " still running" : alive === false ? " not running" : "")
      );
    });
    return (
      "ABORTED (degrades the run, exit 4): " +
      k(a, ":class") +
      ": " +
      k(a, ":error") +
      where +
      (drivers.length ? " — " + drivers.join("; ") : "")
    );
  }
  if (status === ":unprovisionable") {
    return "unprovisionable (" + kwName(kIn(session, [":unprovisionable", ":kind"])) + ")";
  }
  return kwName(status);
}

function headlineText(result) {
  const pd = k(result, ":page-denials");
  const cd = k(result, ":control-denials");
  const allowed = k(result, ":allowed");
  const shown = k(result, ":controls-shown");
  let text =
    "page denials demonstrated: " +
    k(pd, ":demonstrated") +
    " of " +
    k(pd, ":of") +
    "; " +
    k(pd, ":vacuous") +
    " vacuous" +
    vacuousText(result);
  if (k(pd, ":unobserved")) text += "; " + k(pd, ":unobserved") + " unobserved";
  // sl-tf6n (C9): the denominator is the plan's; what never ran is named
  if (k(pd, ":not-run")) text += "; " + k(pd, ":not-run") + " not run";
  text += " · control denials demonstrated: " + k(cd, ":demonstrated") + " of " + k(cd, ":of");
  if (k(cd, ":not-corroborated"))
    text += "; " + k(cd, ":not-corroborated") + " absent, not corroborated";
  if (k(cd, ":present")) text += "; " + k(cd, ":present") + " PRESENT";
  if (k(cd, ":not-reached")) text += "; " + k(cd, ":not-reached") + " not reached";
  if (k(cd, ":vacuous")) text += "; " + k(cd, ":vacuous") + " vacuous";
  if (k(cd, ":unobserved")) text += "; " + k(cd, ":unobserved") + " unobserved";
  if (k(cd, ":not-run")) text += "; " + k(cd, ":not-run") + " not run";
  text += " · allowed: " + k(allowed, ":let-in") + " of " + k(allowed, ":of") + " let in";
  // sl-p2ou: the plan's denominator here too; what never ran is named
  if (k(allowed, ":not-run")) text += "; " + k(allowed, ":not-run") + " not run";
  if (k(shown, ":of")) {
    text += "; controls shown: " + k(shown, ":shown") + " of " + k(shown, ":of");
    if (k(shown, ":not-run")) text += "; " + k(shown, ":not-run") + " not run";
  }
  return text;
}

function matrixGrid(title, lines, nameKey, checks, types) {
  if (!lines.length) return null;
  const wrap = el("div", "matrix-grid-wrap");
  wrap.appendChild(el("h3", null, title));
  const table = el("table", "matrix-grid");
  const thead = el("thead");
  const hr = el("tr");
  hr.appendChild(el("th", null, nameKey === ":page" ? "page" : "control"));
  for (const t of types) hr.appendChild(el("th", null, kwName(t)));
  thead.appendChild(hr);
  table.appendChild(thead);
  const tbody = el("tbody");
  for (const line of lines) {
    const name = k(line, nameKey);
    const tr = el("tr");
    const nameCell = el("th", "matrix-name", name);
    const recognition = k(line, ":recognition");
    if (recognition) nameCell.appendChild(el("span", "matrix-recognition", kwName(recognition)));
    tr.appendChild(nameCell);
    for (const t of types) {
      const td = el("td", "matrix-cell");
      // sl-g58b (b): the closing revisit is a check of its own — a session
      // lost at its last proving page fails there
      const mine = checks.filter((c) => k(c, nameKey) === name && k(c, ":subject") === t);
      if (!mine.length) td.appendChild(el("span", "matrix-none", "—"));
      for (const c of mine) {
        const cell = el("div", "matrix-check " + matrixCellClass(c));
        cell.appendChild(el("div", "matrix-verdict", cellWord(c)));
        cell.appendChild(
          el("div", "matrix-expected", "expected " + expectedText(k(c, ":expected"))),
        );
        if (
          types.length &&
          k(c, ":interface") &&
          k(line, ":denied") &&
          checksSpanInstances(checks)
        ) {
          cell.appendChild(el("div", "matrix-instance", kwName(k(c, ":interface"))));
        }
        if (k(c, ":revisit")) cell.appendChild(el("div", "matrix-revisit", "proves last, again"));
        const verdict = k(c, ":verdict");
        // sl-g58b (c): a matching refusal still says what was seen before it
        if ((verdict !== ":match" && verdict !== ":not-reached") || kIn(c, [":seen", ":flash"])) {
          cell.appendChild(el("div", "matrix-seen", seenText(c)));
        }
        td.appendChild(cell);
      }
      tr.appendChild(td);
    }
    tbody.appendChild(tr);
  }
  table.appendChild(tbody);
  wrap.appendChild(table);
  return wrap;
}

function checksSpanInstances(checks) {
  return new Set(checks.map((c) => k(c, ":interface"))).size > 1;
}

const MATRIX_STATUS_WORDS = {
  ":ran": "ran",
  ":planned": "planned",
  ":skipped": "skipped",
  ":not-run": "not run",
  ":aborted": "ABORTED",
};

function renderMatrix(summary) {
  const matrix = k(summary, ":matrix");
  if (!matrix) return null;
  const status = k(matrix, ":status");
  const section = el("section", "matrix");
  const h2 = el("h2", null, "Derived denials");
  h2.appendChild(
    el("span", "matrix-status mx-" + kwName(status), MATRIX_STATUS_WORDS[status] || kwName(status)),
  );
  const group = k(matrix, ":group");
  if (group)
    h2.appendChild(el("span", "matrix-group", "inside setup group " + JSON.stringify(group)));
  section.appendChild(h2);
  if (status !== ":ran") {
    section.appendChild(el("p", "matrix-note", k(matrix, ":text") || "nothing ran"));
    if (status !== ":aborted") return section;
  }
  const result = k(matrix, ":result");
  if (result) section.appendChild(el("p", "matrix-headline", headlineText(result)));
  // the bounds FIRST (R8): what the matrix does not measure, before any count
  const bounds = k(matrix, ":bounds");
  if (bounds) {
    const list = el("ul", "matrix-bounds");
    const row = (label, value) => {
      const li = el("li");
      li.appendChild(el("span", "matrix-bound-label", label + ": "));
      li.appendChild(el("span", null, value));
      list.appendChild(li);
    };
    const names = (v) => (v && v.length ? v.map(kwName).join(", ") : "none");
    row("regions with no door", names(k(bounds, ":regions-no-door")));
    if ((k(bounds, ":components-no-door") || []).length) {
      row("components (no door by design)", names(k(bounds, ":components-no-door")));
    }
    row(
      "pages with a door that :allowed never mentions (UNMEASURED)",
      names(k(bounds, ":unmeasured")),
    );
    // S20 (sl-tf6n): declared not checked, the reason in source
    const notChecked = k(bounds, ":not-checked") || [];
    row(
      "pages declared not checked (reason in source)",
      notChecked.length
        ? notChecked.map((e) => k(e, ":page") + " (" + k(e, ":reason") + ")").join(", ")
        : "none",
    );
    if ((k(bounds, ":no-allowed-type") || []).length) {
      row(
        "pages with no allowed type declared (every type denied)",
        names(k(bounds, ":no-allowed-type")),
      );
    }
    row(
      "pages recognized by address only (cannot prove)",
      names((k(bounds, ":address-only") || []).map((a) => k(a, ":page"))),
    );
    row(
      "regions whose only door is parametric (no instance, no checks)",
      names(k(bounds, ":underivable-no-instance")),
    );
    row("subjects unprovisionable", names(k(bounds, ":unprovisionable")));
    row("interface", k(bounds, ":interface-sentence") || "");
    row("object", k(bounds, ":object-sentence") || "");
    if (k(bounds, ":flash-sentence")) row("flashes", k(bounds, ":flash-sentence"));
    // sl-c809 (S25): the scope line, verbatim, the last bounds line
    if (k(bounds, ":scope")) row("scope", k(bounds, ":scope"));
    section.appendChild(list);
  }
  const sessions = k(matrix, ":sessions") || [];
  if (sessions.length) {
    const list = el("ul", "matrix-sessions");
    for (const s of sessions) {
      // a login the app never answered is degraded (purple), like its cells —
      // not a failed login's red (sl-tf6n, fell out of the label fix)
      const degraded =
        k(s, ":status") === ":unprovisioned" &&
        kIn(s, [":unprovisioned", ":class"]) === ":observation";
      const li = el("li", degraded ? "mx-degraded" : "mx-" + kwName(k(s, ":status")));
      li.appendChild(el("span", "matrix-session-type", kwName(k(s, ":subject"))));
      li.appendChild(el("span", null, " " + sessionText(s)));
      list.appendChild(li);
    }
    section.appendChild(list);
  }
  if (status === ":ran") {
    const checks = k(matrix, ":checks") || [];
    const types = [];
    for (const s of sessions) {
      const t = k(s, ":subject");
      if (!types.includes(t)) types.push(t);
    }
    const pages = matrixGrid("Pages", k(matrix, ":pages") || [], ":page", checks, types);
    if (pages) section.appendChild(pages);
    // sl-g58b (a): a hand-written control row has no :allowed line; it gets
    // a grid row of its own, in check order, so its verdict has a cell
    const controlLines = (k(matrix, ":controls") || []).slice();
    for (const c of checks) {
      const name = k(c, ":control");
      if (name && !controlLines.some((l) => k(l, ":control") === name)) {
        controlLines.push(new Map([[":control", name]]));
      }
    }
    const controls = matrixGrid("Controls", controlLines, ":control", checks, types);
    if (controls) section.appendChild(controls);
    const failures = k(result, ":failures");
    if (failures) {
      // sl-tf6n: each line labelled for what it lists — what FAILED (exit 1)
      // apart from what was NOT MEASURED (exit 4), the settle time apart
      const loginsUnobserved = k(result, ":logins-unobserved") || 0;
      section.appendChild(
        el(
          "p",
          "matrix-failures",
          "failed: escalation " +
            k(failures, ":escalation") +
            " · broken entitlement " +
            k(failures, ":broken-entitlement") +
            " · class mismatch " +
            k(failures, ":class-mismatch") +
            " · unclassified " +
            k(failures, ":unclassified") +
            " · logins failed " +
            ((k(result, ":unprovisioned") || 0) - loginsUnobserved),
        ),
      );
      section.appendChild(
        el(
          "p",
          "matrix-failures",
          "not measured: unobserved " +
            k(failures, ":unobserved") +
            " · logins unobserved " +
            loginsUnobserved +
            " · aborted " +
            (k(result, ":aborted") || 0) +
            " · unprovisionable " +
            k(result, ":unprovisionable"),
        ),
      );
      // sl-pr19: what each gap known before the run cost, in checks — the
      // words of plan-view/gap-text, so the console and the report agree
      for (const g of k(matrix, ":gaps") || []) {
        section.appendChild(el("p", "matrix-gap", gapText(g)));
      }
      const timing = k(matrix, ":timing");
      if (timing) {
        const settles = [...new Set([...timing.values()].map((t) => k(t, ":settle-ms")))];
        // sl-20ek: the quiet period, stated once
        const quiet = [...timing.values()].map((t) => k(t, ":quiet-ms")).find((q) => q != null);
        section.appendChild(
          el(
            "p",
            "matrix-failures",
            "settle: " +
              settles.join("/") +
              " ms" +
              (quiet != null
                ? " · a refused control is watched " + fmtS(quiet) + " after its page settles"
                : ""),
          ),
        );
      }
    }
  }
  return section;
}

// --- Invocation TOC (sl-n9c6) -----------------------------------------------
// Multi-group runs embed {:toc {:groups [...]}} instead of :scenarios; the
// stable-path copy is byte-identical to the run-root primary, so links are
// RELATIVE and resolve only inside the run dir — the anchor text IS the
// path, so at the stable location the label still names the target (the
// renderAttachment degradation pattern).

const TOC_STATUS = {
  ":passed": ["PASSED", "st-passed"],
  ":failed": ["FAILED", "st-failed"],
  ":planning-failed": ["PLANNING FAILED", "st-error"],
  ":degraded": ["DEGRADED", "st-error"],
  ":crashed": ["CRASHED", "st-error"],
  // sl-78u4: a setup group the :run-scope halt never started.
  ":skipped": ["SKIPPED", "st-skipped"],
};

function tocCountsLine(counts) {
  if (!counts) return "—";
  const parts = [];
  for (const status of [":passed", ":failed", ":error", ":pending", ":skipped"]) {
    const n = k(counts, status) || 0;
    if (n > 0) parts.push(n + " " + status.slice(1));
  }
  return parts.length ? parts.join(", ") : "0 scenarios";
}

function renderTocPage(runCtx, summary, toc) {
  const app = document.getElementById("app");
  const header = el("header", "run-header");
  const h1 = el("h1", null, (k(runCtx, ":project-name") || "ShiftLefter") + " — invocation");
  const [statusWord, statusCls] = TOC_STATUS[k(summary, ":status")] || ["", "st-error"];
  if (statusWord) h1.appendChild(el("span", "run-status " + statusCls, statusWord));
  header.appendChild(h1);
  const meta = [
    k(runCtx, ":started-at"),
    k(runCtx, ":version") ? "v" + k(runCtx, ":version") : null,
    k(runCtx, ":seed") ? "seed " + k(runCtx, ":seed") : null,
    // sl-pc58: a paced run says so; its times hold the pauses.
    k(runCtx, ":step-delay-ms") ? "paced " + k(runCtx, ":step-delay-ms") + " ms/step" : null,
    k(summary, ":run-id") ? "run " + k(summary, ":run-id") : null,
  ]
    .filter(Boolean)
    .join(" · ");
  header.appendChild(el("p", "run-meta", meta));
  appendHaltedLine(header, summary);
  appendCrashLine(header, runCtx, summary);
  app.appendChild(header);

  const table = el("table", "toc-table");
  const thead = el("thead");
  const headRow = el("tr");
  for (const label of ["Group", "Status", "Scenarios", "Report"]) {
    headRow.appendChild(el("th", null, label));
  }
  thead.appendChild(headRow);
  table.appendChild(thead);
  const tbody = el("tbody");
  for (const g of k(toc, ":groups") || []) {
    const row = el("tr");
    row.appendChild(el("td", "toc-group", k(g, ":label") || "(unlabeled)"));
    const [word, cls] = TOC_STATUS[k(g, ":status")] || [String(k(g, ":status") || ""), "st-error"];
    const statusCell = el("td");
    statusCell.appendChild(el("span", "run-status " + cls, word));
    // A group the :run-scope halt skipped never started: no exit code to
    // print (sl-78u4).
    const exitCode = k(g, ":exit-code");
    if (exitCode !== null && exitCode !== undefined) {
      statusCell.appendChild(el("span", "toc-exit", " exit " + exitCode));
    }
    row.appendChild(statusCell);
    row.appendChild(el("td", "toc-counts", tocCountsLine(k(g, ":counts"))));
    const pageCell = el("td", "toc-page");
    const path = k(g, ":path");
    if (safeRelPath(path)) {
      const a = el("a", "toc-link", path);
      a.href = path; // property assignment on a created node — see SAFETY
      pageCell.appendChild(a);
    } else {
      pageCell.appendChild(el("span", "toc-no-page", "(no page — see console/EDN output)"));
    }
    row.appendChild(pageCell);
    tbody.appendChild(row);
  }
  table.appendChild(tbody);
  app.appendChild(table);
}

// sl-ktzu: a page that cannot be drawn says so — never a blank page. The
// run's data stays in the page source (the run-data island), and the
// verdict in the console, the EDN and the JUnit file.
function render() {
  try {
    renderPage();
  } catch (e) {
    const app = document.getElementById("app");
    app.replaceChildren(
      el(
        "p",
        "render-error",
        "This report could not be drawn: " +
          (e && e.message ? e.message : String(e)) +
          ". The run's data is in this page's source (the run-data island); " +
          "the verdict is in the console output, the EDN summary and the JUnit file.",
      ),
    );
  }
}

function renderPage() {
  const island = document.getElementById("run-data");
  const data = parseEdn(island.textContent);
  const runCtx = k(data, ":run-ctx") || new Map();
  const scenarios = k(data, ":scenarios") || [];
  const summary = k(data, ":summary");

  const app = document.getElementById("app");
  const toc = k(data, ":toc");
  if (toc) {
    renderTocPage(runCtx, summary, toc);
    // sl-gv9l (a): a contents page carries the matrix record only when the
    // matrix's group never reached its scenarios (the :not-run line); a
    // matrix that ran is on its group's own page.
    const tocMatrix = renderMatrix(summary);
    if (tocMatrix) app.appendChild(tocMatrix);
    app.appendChild(
      el(
        "footer",
        "run-footer",
        "Generated by ShiftLefter" +
          (k(runCtx, ":version") ? " v" + k(runCtx, ":version") : "") +
          (k(runCtx, ":run-id") ? " · run " + k(runCtx, ":run-id") : ""),
      ),
    );
    return;
  }
  app.appendChild(renderHeader(runCtx, summary, scenarios));
  if (k(summary, ":status") === ":planning-failed") {
    app.appendChild(
      el(
        "p",
        "planning-failed-note",
        "Planning failed — no scenarios ran. The diagnostics below say why.",
      ),
    );
  } else {
    app.appendChild(renderFeatures(runCtx, scenarios));
  }
  // sl-beaw: the derived-denials section, a view of the record on the summary
  const matrix = renderMatrix(summary);
  if (matrix) app.appendChild(matrix);
  const diagnostics = renderDiagnostics(runCtx, k(data, ":diagnostics"));
  if (diagnostics) app.appendChild(diagnostics);
  const warnings = renderWarnings(runCtx, k(data, ":diagnostics"));
  if (warnings) app.appendChild(warnings);
  app.appendChild(
    el(
      "footer",
      "run-footer",
      "Generated by ShiftLefter" +
        (k(runCtx, ":version") ? " v" + k(runCtx, ":version") : "") +
        (k(runCtx, ":run-id") ? " · run " + k(runCtx, ":run-id") : ""),
    ),
  );
}

document.addEventListener("DOMContentLoaded", render);
