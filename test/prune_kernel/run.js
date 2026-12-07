// The pruning kernel and its Playwright selector engine, executed against a
// real DOM implementation with no browser (sl-x7rw). Driven by
// test/shiftlefter/browser/prune_kernel_test.clj, which writes the input:
//
//   { html, engine, countScript, countScriptForDocument, pruneScript,
//     steps: ["<javascript expression>", …] }
//
// Each step is evaluated in order against ONE document (so a step may change
// the page for the steps after it) and its value printed as JSON:
// [{value} | {threw: message}, …]. In scope for a step:
//
//   engine                  the registered engine object ({queryAll, query}),
//                           called the way Playwright calls it
//   count(scope, cand, bs)  the :current count script (scope null = the document)
//   found(scope, cand, bs)   the :found script's result, nodes as texts
//   all(scope, body)        texts of engine.queryAll(scope || document, body)
//   nth(scope, body, i)     text of the i-th survivor (what `.nth(i)` resolves
//                           to at that moment), or null
//   $(css)                  document.querySelector
//   body(cand, bs)          the engine's selector body for locators
//   css(v), xp(v)           locator maps
//
// jsdom rides the report smoke's pinned install (test/report_smoke).
// Usage: node run.js <input.json>
const fs = require("fs");
const path = require("path");
const { JSDOM } = require(path.join(__dirname, "..", "report_smoke", "node_modules", "jsdom"));

const input = JSON.parse(fs.readFileSync(process.argv[2], "utf8"));
const dom = new JSDOM(input.html);
const window = dom.window;
const document = window.document;
const XPathResult = window.XPathResult;

// The scripts name `document` and `XPathResult` as page globals.
const load = (src) => new Function("document", "XPathResult", "return (" + src + ");")(document, XPathResult);
const engine = load(input.engine);
const countIn = load(input.countScript);
const countDoc = load(input.countScriptForDocument);
const pruneScript = load(input.pruneScript);

const text = (n) => (n.getAttribute("data-t") !== null ? n.getAttribute("data-t") : n.textContent);
const css = (v) => ({ kind: "css", value: v });
const xp = (v) => ({ kind: "xpath", value: v });
const body = (cand, bs) => JSON.stringify({ c: cand, b: bs });
const $ = (sel) => document.querySelector(sel);
const count = (scope, cand, bs) => {
  const args = [JSON.stringify(cand), JSON.stringify(bs)];
  return scope ? countIn(scope, args) : countDoc(args);
};
const found = (scope, cand, bs) => {
  const r = pruneScript([scope, JSON.stringify(cand), JSON.stringify(bs)]);
  return r.error ? r : { nodes: r.nodes.map(text) };
};
const all = (scope, b) => engine.queryAll(scope || document, b).map(text);
const nth = (scope, b, i) => {
  const n = engine.queryAll(scope || document, b)[i];
  return n ? text(n) : null;
};
const first = (scope, b) => {
  const n = engine.query(scope || document, b);
  return n ? text(n) : null;
};

const out = input.steps.map((step) => {
  try {
    const f = new Function(
      "engine", "count", "found", "all", "nth", "first", "$", "body", "css", "xp", "document",
      "return (" + step + ");");
    const v = f(engine, count, found, all, nth, first, $, body, css, xp, document);
    return { value: v === undefined ? null : v };
  } catch (e) {
    return { threw: String((e && e.message) || e) };
  }
});
process.stdout.write(JSON.stringify(out));
