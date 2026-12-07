// report.js runtime smoke (sl-t0r9) — executes every generated report page in
// jsdom and fails on an empty #app or any console/window error. Adapted from
// the Warden pass-2 Q3 harness (fuzz/p1op-pass2/Q3/smoke.js), which found the
// shape; the load-await + settle below is Warden's hard-won lesson — report.js
// renders on DOMContentLoaded, so asserting before window load false-negatives.
//
// Usage: node smoke.js <dir-of-html-files>   (exit 0 = all pages render clean)
const fs = require("fs");
const path = require("path");
const { JSDOM, VirtualConsole } = require("jsdom");

const dir = process.argv[2];
const files = fs.readdirSync(dir).filter((f) => f.endsWith(".html")).sort();

function runOne(f) {
  return new Promise((resolve) => {
    const html = fs.readFileSync(path.join(dir, f), "utf8");
    const errors = [];
    const vc = new VirtualConsole();
    vc.on("jsdomError", (e) => errors.push("jsdomError: " + (e.detail && e.detail.stack ? e.detail.stack : e.message || String(e))));
    vc.on("error", (...a) => errors.push("console.error: " + a.join(" ")));
    vc.on("warn", (...a) => errors.push("console.warn: " + a.join(" ")));
    let dom;
    try {
      dom = new JSDOM(html, { runScripts: "dangerously", virtualConsole: vc, pretendToBeVisual: true });
    } catch (e) {
      errors.push("construct threw: " + e.message);
      return resolve({ f, errors, appLen: -1, headerText: "(construct failed)" });
    }
    const w = dom.window;
    w.addEventListener("error", (ev) => errors.push("window.error: " + (ev.error && ev.error.stack ? ev.error.stack : ev.message)));
    w.addEventListener("load", () => {
      setTimeout(() => {
        const doc = w.document;
        const app = doc.querySelector("#app");
        const appLen = app ? app.innerHTML.trim().length : -1;
        const header = doc.querySelector("header, .run-header, h1");
        const headerText = header ? header.textContent.replace(/\s+/g, " ").trim().slice(0, 200) : "(no header)";
        const badges = Array.from(doc.querySelectorAll("[class*='badge'], [class*='st-']")).slice(0, 6)
          .map((b) => `${b.className}:"${b.textContent.trim().slice(0, 30)}"`);
        // sl-ne6x: every scenario row's class + status word + its step
        // status words, so the Clojure side can pin the rendered verdict
        // vocabulary (FAILED vs ERROR) and not only "it rendered".
        const rows = Array.from(doc.querySelectorAll("details.scenario")).map((d) => {
          const word = d.querySelector(".status-word");
          const steps = Array.from(d.querySelectorAll("li.step .step-status")).map((s) => s.textContent.trim());
          return `${d.className}:"${word ? word.textContent.trim() : ""}"[${steps.join(",")}]`;
        });
        // sl-j2c3: the Warnings section's title and each line under its
        // kind heading, so the Clojure side can pin that lints are drawn.
        const warnings = Array.from(doc.querySelectorAll("section.warnings h2, section.warnings h3, section.warnings li"))
          .map((n) => `${n.tagName.toLowerCase()}:"${n.textContent.replace(/\s+/g, " ").trim()}"`);
        // sl-nh14: the matrix section's session types and grid column
        // heads, as rendered, so the Clojure side can pin namespaced names.
        const matrix = Array.from(doc.querySelectorAll(".matrix-session-type, table th"))
          .map((n) => n.textContent.replace(/\s+/g, " ").trim());
        // sl-pr19: each gap line under the matrix summary, as rendered.
        const gaps = Array.from(doc.querySelectorAll(".matrix-gap")).map((n) => n.textContent.trim());
        // sl-g58b: every grid row as drawn — its name, then each cell's
        // checks (class and rendered text), so the Clojure side pins what
        // the grid SHOWS, not that strings exist in report.js.
        const flat = (n) => n.textContent.replace(/\s+/g, " ").trim();
        const grid = Array.from(doc.querySelectorAll("table.matrix-grid tbody tr")).map((tr) => {
          const name = tr.querySelector(".matrix-name");
          const cells = Array.from(tr.querySelectorAll("td.matrix-cell")).map((td) =>
            Array.from(td.querySelectorAll(".matrix-check"))
              .map((c) => `${c.className.replace("matrix-check ", "")}{${flat(c)}}`)
              .join("+") || "-");
          return `${name ? flat(name) : "?"}=[${cells.join(" / ")}]`;
        });
        // sl-g58b: each session line, as drawn.
        const sessions = Array.from(doc.querySelectorAll(".matrix-sessions li")).map(flat);
        // sl-gv9l (a): the derived-denials heading and its note (a
        // skipped or not-run record's one line), as rendered.
        const matrixNote = Array.from(doc.querySelectorAll("section.matrix h2, section.matrix .matrix-note"))
          .map((n) => n.textContent.replace(/\s+/g, " ").trim());
        resolve({ f, errors, appLen, headerText, badges, rows, warnings, matrix, gaps, grid, sessions, matrixNote, childCount: app ? app.children.length : -1 });
      }, 50);
    });
  });
}

(async () => {
  let bad = 0;
  for (const f of files) {
    const r = await runOne(f);
    const ok = r.appLen > 0 && r.errors.length === 0;
    if (!ok) bad++;
    console.log(`${ok ? "OK  " : "FAIL"} ${r.f}: #app=${r.appLen} chars/${r.childCount} children, errors=${r.errors.length}`);
    console.log(`      header="${r.headerText}"`);
    if (r.badges && r.badges.length) console.log("      badges: " + r.badges.join(" | "));
    if (r.rows && r.rows.length) console.log("      rows: " + r.rows.join(" | "));
    if (r.warnings && r.warnings.length) console.log("      warnings: " + r.warnings.join(" | "));
    if (r.matrix && r.matrix.length) console.log("      matrix: " + r.matrix.join(" | "));
    if (r.gaps && r.gaps.length) console.log("      gaps: " + r.gaps.join(" | "));
    if (r.grid && r.grid.length) console.log("      grid: " + r.grid.join(" | "));
    if (r.sessions && r.sessions.length) console.log("      sessions: " + r.sessions.join(" | "));
    if (r.matrixNote && r.matrixNote.length) console.log("      matrix-note: " + r.matrixNote.join(" | "));
    for (const e of r.errors) console.log("      " + e.split("\n").slice(0, 3).join(" // ").slice(0, 400));
  }
  console.log(`\n${files.length} files, ${bad} bad`);
  process.exit(bad ? 1 : 0);
})();
